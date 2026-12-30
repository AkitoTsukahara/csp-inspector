use crate::{
    collect_scope,
    html::inspect_html,
    is_default_excluded,
    profile::{parse_unique_object, path_text, profile, Glob},
    save_new_report, ConfigLookup, ScopeEntry, SourcePosition, SourcePositions,
};
use csp_core::{classify_finding, Decision, FindingDisposition, Policy, Rule, UrlParts};
use serde_json::{json, Value};
use std::{collections::BTreeMap, fs::File, io::Read, path::Path};

const SOURCE_LIMIT: u64 = 16 * 1024 * 1024;
const ADOPTION_POLICY: &str = "script-src 'self'; style-src 'self'";
const SARIF_SCHEMA: &str =
    "https://docs.oasis-open.org/sarif/sarif/v2.1.0/errata01/os/schemas/sarif-schema-2.1.0.json";

pub struct Options<'args> {
    pub root: &'args Path,
    pub selection: &'args Path,
    pub output: &'args Path,
    pub exclude: Vec<&'args str>,
    pub fail_on_blocked: bool,
}

#[derive(Default)]
pub struct Summary {
    pub examined: usize,
    pub excluded: usize,
    pub failed: usize,
    pub blocked: usize,
    pub unknown: usize,
    pub findings: usize,
}

impl Summary {
    pub fn exit_code(&self, fail_on_blocked: bool) -> u8 {
        if self.failed > 0 {
            2
        } else if self.blocked > 0 && fail_on_blocked {
            1
        } else {
            0
        }
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum ScanError {
    InvalidScope,
    InvalidExclude,
    InvalidOutput,
    InvalidPathEncoding,
    SaveFailed,
}

impl ScanError {
    pub fn message(self) -> &'static str {
        match self {
            Self::InvalidScope => {
                "Choose an existing project directory and a project-relative scope."
            }
            Self::InvalidExclude => "An exclusion uses an invalid or unsupported glob.",
            Self::InvalidOutput => "Choose a .sarif output file.",
            Self::InvalidPathEncoding => {
                "A project-relative path cannot be represented in the report."
            }
            Self::SaveFailed => {
                "The SARIF could not be saved. Check the directory, filesystem and output filename."
            }
        }
    }
}

struct FileReport {
    uri: String,
    status: &'static str,
    config: Option<String>,
    error: Option<&'static str>,
    findings: Vec<Finding>,
    hidden_unknown: BTreeMap<&'static str, usize>,
}

struct Finding {
    rule: Rule,
    position: SourcePosition,
    disposition: FindingDisposition,
    decision: Decision,
}

impl FileReport {
    fn new(uri: String) -> Self {
        Self {
            uri,
            status: "baseline",
            config: None,
            error: None,
            findings: Vec::new(),
            hidden_unknown: BTreeMap::new(),
        }
    }

    fn failure(&mut self, status: &'static str, reason: &'static str) {
        self.status = status;
        self.error = Some(reason);
    }
}

pub fn scan_html(options: Options<'_>) -> Result<Summary, ScanError> {
    if options
        .output
        .extension()
        .and_then(|extension| extension.to_str())
        != Some("sarif")
    {
        return Err(ScanError::InvalidOutput);
    }
    let exclusions = options
        .exclude
        .into_iter()
        .map(Glob::parse)
        .collect::<Option<Vec<_>>>()
        .ok_or(ScanError::InvalidExclude)?;
    let scope = collect_scope(options.root, options.selection, &["html", "htm"])
        .map_err(|_| ScanError::InvalidScope)?;
    let selected = scope.root.join(options.selection);
    if selected.is_file() && scope.entries.is_empty() {
        return Err(ScanError::InvalidScope);
    }

    let mut config = ConfigLookup::new(&scope);
    let root_file = config.root_config();
    let root_json = root_file
        .as_ref()
        .and_then(|file| file.contents().ok())
        .and_then(|text| parse_unique_object(text).ok());
    let root_profile = root_json
        .as_ref()
        .and_then(|value| profile(value, true).ok())
        .filter(|value| Policy::parse(value.policy).is_ok());
    let root_exceptions = root_profile
        .as_ref()
        .map_or(&[][..], |value| value.include_default_excluded.as_slice());
    let mut files = Vec::with_capacity(scope.entries.len());
    for entry in &scope.entries {
        let file = match entry {
            ScopeEntry::File(path) | ScopeEntry::Unreadable { path, .. } => path,
        };
        let path = path_text(file).ok_or(ScanError::InvalidPathEncoding)?;
        let mut report = FileReport::new(if path.is_empty() {
            ".".into()
        } else {
            encode_uri_path(&path)
        });
        if exclusions.iter().any(|glob| glob.matches(file))
            || is_default_excluded(file) && !root_exceptions.iter().any(|glob| glob.matches(file))
        {
            report.status = "excluded";
        } else if matches!(entry, ScopeEntry::Unreadable { .. }) {
            report.failure("failed", "UNREADABLE_SOURCE");
        } else {
            let nearest = config.nearest(file).map_err(|_| ScanError::InvalidScope)?;
            match nearest {
                Some(located) => {
                    report.config = path_text(&located.path);
                    let configuration = located
                        .contents()
                        .ok()
                        .and_then(|text| parse_unique_object(text).ok());
                    if let Some(object) = configuration {
                        let is_root = located
                            .path
                            .parent()
                            .is_some_and(|path| path.as_os_str().is_empty());
                        match profile(&object, is_root) {
                            Ok(profile) => {
                                let relative = file
                                    .strip_prefix(located.path.parent().unwrap_or(Path::new("")))
                                    .unwrap_or(file);
                                if profile.exclude.iter().any(|glob| glob.matches(relative)) {
                                    report.status = "excluded";
                                } else if let Ok(policy) = Policy::parse(profile.policy) {
                                    report.status = "policy";
                                    evaluate_file(
                                        &scope.root,
                                        file,
                                        &policy,
                                        profile.origin.as_ref(),
                                        false,
                                        profile.report_unknown,
                                        &mut report,
                                    );
                                } else {
                                    report.failure("invalid_config", "INVALID_POLICY");
                                }
                            }
                            Err(problem) => report.failure("invalid_config", problem.code()),
                        }
                    } else {
                        report.failure("invalid_config", "UNREADABLE_OR_INVALID_CONFIG_OBJECT");
                    }
                }
                None => {
                    let policy = Policy::parse(ADOPTION_POLICY).expect("built-in adoption policy");
                    evaluate_file(&scope.root, file, &policy, None, true, false, &mut report);
                }
            }
        }
        files.push(report);
    }

    let summary = summarize(&files);
    let result = sarif(&files, &summary, options.selection);
    let document = serde_json::to_vec_pretty(&result).map_err(|_| ScanError::SaveFailed)?;
    save_new_report(options.output, &document).map_err(|_| ScanError::SaveFailed)?;
    Ok(summary)
}

fn evaluate_file(
    root: &Path,
    file: &Path,
    policy: &Policy<'_>,
    origin: Option<&UrlParts<'_>>,
    adoption: bool,
    report_unknown: bool,
    report: &mut FileReport,
) {
    let absolute = root.join(file);
    let safe_target = absolute
        .canonicalize()
        .ok()
        .is_some_and(|resolved| resolved == absolute);
    if !safe_target || !absolute.is_file() {
        report.failure("failed", "UNREADABLE_SOURCE");
        return;
    }
    let mut source = String::new();
    if File::open(absolute)
        .and_then(|file| file.take(SOURCE_LIMIT + 1).read_to_string(&mut source))
        .is_err()
    {
        report.failure("failed", "UNREADABLE_OR_NON_UTF8_SOURCE");
        return;
    }
    if source.len() as u64 > SOURCE_LIMIT {
        report.failure("failed", "SOURCE_TOO_LARGE");
        return;
    }
    let source = source.strip_prefix('\u{feff}').unwrap_or(&source);
    let positions = SourcePositions::new(source);
    for observation in inspect_html(source, policy, origin, adoption) {
        let Some(disposition) =
            classify_finding(observation.decision.verdict, adoption, report_unknown)
        else {
            continue;
        };
        if disposition == (FindingDisposition::Unknown { hidden: true }) {
            *report
                .hidden_unknown
                .entry(observation.decision.reason.code())
                .or_insert(0) += 1;
            continue;
        }
        let Some(position) = positions.position(observation.offset) else {
            report.failure("failed", "INVALID_SOURCE_POSITION");
            continue;
        };
        report.findings.push(Finding {
            rule: observation.rule,
            position,
            disposition,
            decision: observation.decision,
        });
    }
}

fn summarize(files: &[FileReport]) -> Summary {
    let mut summary = Summary::default();
    for file in files {
        match file.status {
            "excluded" => summary.excluded += 1,
            "failed" | "invalid_config" => summary.failed += 1,
            _ => summary.examined += 1,
        }
        summary.findings += file.findings.len();
        summary.unknown += file.hidden_unknown.values().sum::<usize>();
        for finding in &file.findings {
            match finding.disposition {
                FindingDisposition::Blocked => summary.blocked += 1,
                FindingDisposition::Unknown { .. } => summary.unknown += 1,
                FindingDisposition::Adoption => {}
            }
        }
    }
    summary
}

fn sarif(files: &[FileReport], summary: &Summary, scope: &Path) -> Value {
    let rules: Vec<_> = Rule::ALL
        .iter()
        .map(|rule| json!({"id": rule.id(), "shortDescription": {"text": description(*rule)}}))
        .collect();
    let artifacts: Vec<_> = files
        .iter()
        .map(|file| {
            json!({
                "location": location(&file.uri),
                "properties": {
                    "status": file.status,
                    "configuration": file.config,
                    "failureReason": file.error,
                    "hiddenUnknownByReason": file.hidden_unknown,
                }
            })
        })
        .collect();
    let results: Vec<_> = files
        .iter()
        .enumerate()
        .flat_map(|(index, file)| {
            file.findings
                .iter()
                .map(move |finding| result(index, &file.uri, finding))
        })
        .collect();
    json!({
        "$schema": SARIF_SCHEMA,
        "version": "2.1.0",
        "runs": [{
            "tool": {"driver": {
                "name": "CSP Inspector CLI",
                "version": env!("CARGO_PKG_VERSION"),
                "language": "en",
                "rules": rules,
            }},
            "columnKind": "utf16CodeUnits",
            "language": "en",
            "invocations": [{"executionSuccessful": summary.failed == 0}],
            "artifacts": artifacts,
            "results": results,
            "properties": {
                "scanScope": path_text(scope),
                "extensions": ["html", "htm"],
                "scanSummary": {
                    "inspected": summary.examined, "excluded": summary.excluded,
                    "failed": summary.failed, "findings": summary.findings,
                    "blocked": summary.blocked, "unknown": summary.unknown,
                }
            }
        }]
    })
}

fn result(index: usize, uri: &str, finding: &Finding) -> Value {
    let (kind, level, verdict) = match finding.disposition {
        FindingDisposition::Blocked => ("fail", "warning", "blocked"),
        FindingDisposition::Adoption => ("review", "none", "adoption"),
        FindingDisposition::Unknown { .. } => ("open", "none", "unknown"),
    };
    let mut artifact = location(uri);
    artifact["index"] = json!(index);
    let description = description(finding.rule);
    let message = match (finding.decision.directive, finding.disposition) {
        (Some(directive), FindingDisposition::Blocked) => {
            format!("{description} is not allowed by {directive}.")
        }
        (Some(directive), FindingDisposition::Unknown { .. }) => {
            format!("{description} could not be evaluated for {directive}.")
        }
        _ => format!("{description} may require a change when adopting CSP."),
    };
    json!({
        "ruleId": finding.rule.id(),
        "ruleIndex": Rule::ALL.iter().position(|rule| *rule == finding.rule),
        "kind": kind, "level": level,
        "message": {"text": message},
        "locations": [{"physicalLocation": {"artifactLocation": artifact, "region": {
            "startLine": finding.position.line, "startColumn": finding.position.column,
        }}}],
        "properties": {
            "verdict": verdict, "directive": finding.decision.directive,
            "reason": finding.decision.reason.code(),
        }
    })
}

fn description(rule: Rule) -> &'static str {
    match rule {
        Rule::InlineScript => "Inline script",
        Rule::InlineEventHandler => "Inline event handler",
        Rule::JavaScriptUrl => "JavaScript URL",
        Rule::EvalCall => "String passed to eval",
        Rule::FunctionConstructor => "Function constructor",
        Rule::StringTimer => "String timer",
        Rule::InlineStyle => "Inline style",
        Rule::StyleAttribute => "Style attribute",
        Rule::ExternalScript => "External script",
        Rule::ExternalStylesheet => "External stylesheet",
        Rule::ImageUrl => "Image resource",
        Rule::FrameUrl => "Frame resource",
        Rule::FetchUrl => "Fetch destination",
    }
}

fn location(uri: &str) -> Value {
    json!({"uri": uri, "uriBaseId": "SRCROOT"})
}

fn encode_uri_path(path: &str) -> String {
    let mut encoded = String::with_capacity(path.len());
    const HEX: &[u8] = b"0123456789ABCDEF";
    for byte in path.bytes() {
        if byte.is_ascii_alphanumeric() || b"/-._~".contains(&byte) {
            encoded.push(char::from(byte));
        } else {
            encoded.push('%');
            encoded.push(char::from(HEX[(byte >> 4) as usize]));
            encoded.push(char::from(HEX[(byte & 15) as usize]));
        }
    }
    encoded
}
