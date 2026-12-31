use crate::{
    collect_scope,
    html::inspect_html,
    is_default_excluded,
    javascript::inspect_script,
    profile::{parse_config, path_text, profile, Acceptance, Glob},
    save_new_report, ConfigLookup, ScopeEntry, SourcePosition, SourcePositions,
};
use csp_core::{classify_finding, Decision, FindingDisposition, Policy, Rule, UrlParts};
use oxc::span::SourceType;
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::{
    collections::{BTreeMap, HashMap},
    fs::File,
    io::Read,
    path::Path,
};

const EXTENSIONS: &[&str] = &["cjs", "htm", "html", "js", "jsx", "mjs", "ts", "tsx"];
const HTML_EXTENSIONS: &[&str] = &["htm", "html"];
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
    /// Blocked findings that are not covered by an acceptance.
    pub blocked: usize,
    pub accepted: usize,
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

pub(crate) struct LocatedDecision {
    pub rule: Rule,
    pub offset: usize,
    pub decision: Decision,
}

struct FilePolicy<'policy> {
    policy: &'policy Policy<'policy>,
    origin: Option<&'policy UrlParts<'policy>>,
    adoption: bool,
    report_unknown: bool,
    acceptances: &'policy [Acceptance],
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
    end_column: usize,
    disposition: FindingDisposition,
    decision: Decision,
    accepted: bool,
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

/// Scans the HTML and JavaScript/TypeScript files supported by the command line.
pub fn scan(options: Options<'_>) -> Result<Summary, ScanError> {
    scan_files(options, EXTENSIONS)
}

/// Scans only HTML files, retaining the original library entry point.
pub fn scan_html(options: Options<'_>) -> Result<Summary, ScanError> {
    scan_files(options, HTML_EXTENSIONS)
}

fn scan_files(options: Options<'_>, extensions: &[&str]) -> Result<Summary, ScanError> {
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
    let scope = collect_scope(options.root, options.selection, extensions)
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
        .and_then(|text| parse_config(text).ok());
    let root_profile = root_json
        .as_ref()
        .and_then(|value| profile(value, true).ok())
        .filter(|value| Policy::parse(value.policy).is_ok());
    let root_exceptions = root_profile
        .as_ref()
        .map_or(&[][..], |value| value.include_default_excluded.as_slice());
    let mut configurations = HashMap::new();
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
                    let configuration =
                        configurations
                            .entry(located.path.clone())
                            .or_insert_with(|| {
                                located
                                    .contents()
                                    .ok()
                                    .and_then(|text| parse_config(text).ok())
                            });
                    if let Some(object) = configuration {
                        let is_root = located
                            .path
                            .parent()
                            .is_some_and(|path| path.as_os_str().is_empty());
                        match profile(object, is_root) {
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
                                        FilePolicy {
                                            policy: &policy,
                                            origin: profile.origin.as_ref(),
                                            adoption: false,
                                            report_unknown: profile.report_unknown,
                                            acceptances: path_text(relative)
                                                .and_then(|path| {
                                                    profile.accepted_findings.get(&path)
                                                })
                                                .map_or(&[], Vec::as_slice),
                                        },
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
                    evaluate_file(
                        &scope.root,
                        file,
                        FilePolicy {
                            policy: &policy,
                            origin: None,
                            adoption: true,
                            report_unknown: false,
                            acceptances: &[],
                        },
                        &mut report,
                    );
                }
            }
        }
        files.push(report);
    }

    let summary = summarize(&files);
    let result = sarif(&files, &summary, options.selection, extensions);
    let document = serde_json::to_vec_pretty(&result).map_err(|_| ScanError::SaveFailed)?;
    save_new_report(options.output, &document).map_err(|_| ScanError::SaveFailed)?;
    Ok(summary)
}

fn evaluate_file(root: &Path, file: &Path, settings: FilePolicy<'_>, report: &mut FileReport) {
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
    let Some(name) = file.file_name().and_then(|name| name.to_str()) else {
        report.failure("failed", "UNSUPPORTED_SOURCE_TYPE");
        return;
    };
    let lower_name = name.to_ascii_lowercase();
    let extension = lower_name.rsplit_once('.').map_or("", |(_, suffix)| suffix);
    let observations = if HTML_EXTENSIONS.contains(&extension) {
        inspect_html(source, settings.policy, settings.origin, settings.adoption)
    } else {
        let Ok(source_type) = SourceType::from_path(&lower_name) else {
            report.failure("failed", "UNSUPPORTED_SOURCE_TYPE");
            return;
        };
        match inspect_script(
            source,
            source_type,
            settings.policy,
            settings.origin,
            settings.adoption,
            false,
        ) {
            Ok(observations) => observations,
            Err(()) => {
                report.failure("failed", "INVALID_SCRIPT_SYNTAX");
                return;
            }
        }
    };
    let positions = SourcePositions::new(source);
    let mut digest = None;
    for observation in observations {
        let Some(disposition) = classify_finding(
            observation.decision.verdict,
            settings.adoption,
            settings.report_unknown,
        ) else {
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
        let Some(anchor) = source[observation.offset..].chars().next() else {
            report.failure("failed", "INVALID_SOURCE_POSITION");
            continue;
        };
        report.findings.push(Finding {
            rule: observation.rule,
            end_column: position.column + anchor.len_utf16(),
            position,
            disposition,
            decision: observation.decision,
            accepted: disposition == FindingDisposition::Blocked
                && settings.acceptances.iter().any(|acceptance| {
                    acceptance.rule == observation.rule
                        && acceptance.position == position
                        && acceptance.digest == *digest.get_or_insert_with(|| source_digest(source))
                }),
        });
    }
}

fn source_digest(source: &str) -> String {
    // The IDE document used for acceptance matching has LF line separators.
    use std::fmt::Write;
    let digest = if source.contains('\r') {
        Sha256::digest(source.replace("\r\n", "\n").replace('\r', "\n").as_bytes())
    } else {
        Sha256::digest(source.as_bytes())
    };
    let mut encoded = String::with_capacity(64);
    for byte in digest {
        write!(encoded, "{byte:02x}").expect("writing to a String succeeds");
    }
    encoded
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
                FindingDisposition::Blocked if finding.accepted => summary.accepted += 1,
                FindingDisposition::Blocked => summary.blocked += 1,
                FindingDisposition::Unknown { .. } => summary.unknown += 1,
                FindingDisposition::Adoption => {}
            }
        }
    }
    summary
}

fn sarif(files: &[FileReport], summary: &Summary, scope: &Path, extensions: &[&str]) -> Value {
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
    let mut totals = json!({
        "inspected": summary.examined, "excluded": summary.excluded,
        "failed": summary.failed, "findings": summary.findings,
        "blocked": summary.blocked, "unknown": summary.unknown,
    });
    if summary.accepted > 0 {
        totals["accepted"] = json!(summary.accepted);
    }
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
                "extensions": extensions,
                "scanSummary": totals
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
    let mut result = json!({
        "ruleId": finding.rule.id(),
        "ruleIndex": Rule::ALL.iter().position(|rule| *rule == finding.rule),
        "kind": kind, "level": level,
        "message": {"text": message},
        "locations": [{"physicalLocation": {"artifactLocation": artifact, "region": {
            "startLine": finding.position.line, "startColumn": finding.position.column,
            "endLine": finding.position.line, "endColumn": finding.end_column,
        }}}],
        "properties": {
            "verdict": verdict, "directive": finding.decision.directive,
            "reason": finding.decision.reason.code(),
        }
    });
    if finding.accepted {
        result["suppressions"] = json!([{"kind": "external", "status": "accepted"}]);
    }
    result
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
