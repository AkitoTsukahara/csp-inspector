use csp_cli::{
    collect_scope, is_default_excluded, ConfigLookup, ConfigReadFailure, ScopeEntry, ScopeError,
};
use std::{
    fs,
    path::{Path, PathBuf},
    sync::atomic::{AtomicU64, Ordering},
    time::{SystemTime, UNIX_EPOCH},
};

static NEXT_PROJECT: AtomicU64 = AtomicU64::new(0);

struct Project(PathBuf);

impl Project {
    fn new() -> Self {
        let timestamp = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let number = NEXT_PROJECT.fetch_add(1, Ordering::Relaxed);
        let root = std::env::temp_dir().join(format!(
            "csp-scope-{}-{timestamp}-{number}",
            std::process::id()
        ));
        fs::create_dir(&root).unwrap();
        Self(root)
    }

    fn file(&self, name: &str) {
        let path = self.0.join(name);
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        fs::write(path, "").unwrap();
    }
}

impl Drop for Project {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

#[test]
fn selects_project_directory_or_file_with_stable_relative_paths() {
    let project = Project::new();
    for name in [
        "module/src/b.HTML",
        "module/src/a.blade.php",
        "module/src/plain.php",
        "other/page.html",
    ] {
        project.file(name);
    }
    let scope = |selection: &str| {
        collect_scope(&project.0, Path::new(selection), &["HTML", "blade.php"])
            .unwrap()
            .entries
    };
    let file = |name: &str| ScopeEntry::File(PathBuf::from(name));
    assert_eq!(
        scope("."),
        [
            file("module/src/a.blade.php"),
            file("module/src/b.HTML"),
            file("other/page.html"),
        ]
    );
    assert_eq!(
        scope("module"),
        [file("module/src/a.blade.php"), file("module/src/b.HTML")]
    );
    assert_eq!(scope("module/src/b.HTML"), [file("module/src/b.HTML")]);
    assert!(scope("module/src/plain.php").is_empty());
    let invalid = collect_scope(&project.0, Path::new("../outside"), &["html"]);
    assert_eq!(invalid.err(), Some(ScopeError::InvalidSelection));
}

#[test]
fn recognizes_default_directory_exclusions_without_pruning_restorable_files() {
    let project = Project::new();
    for name in [
        "vendor/index.html",
        "module/dist/page.html",
        "node_modules/index.html",
        "vendor-api/docs.html",
        "dist.html",
    ] {
        project.file(name);
    }
    let files = collect_scope(&project.0, Path::new(""), &["html"])
        .unwrap()
        .entries;
    let excluded: Vec<_> = files
        .into_iter()
        .filter(|entry| match entry {
            ScopeEntry::File(path) => is_default_excluded(path),
            ScopeEntry::Unreadable { .. } => false,
        })
        .collect();
    assert_eq!(
        excluded,
        [
            ScopeEntry::File(PathBuf::from("module/dist/page.html")),
            ScopeEntry::File(PathBuf::from("node_modules/index.html")),
            ScopeEntry::File(PathBuf::from("vendor/index.html")),
        ]
    );
}

#[cfg(unix)]
#[test]
fn does_not_collect_or_select_symlinks_to_other_paths() {
    use std::os::unix::fs::symlink;

    let project = Project::new();
    project.file("local.html");
    let external = Project::new();
    external.file("hidden.html");
    symlink(&external.0, project.0.join("external")).unwrap();
    symlink(project.0.join("local.html"), project.0.join("alias.html")).unwrap();

    let scan = collect_scope(&project.0, Path::new("."), &["html"]).unwrap();
    assert_eq!(scan.entries, [ScopeEntry::File("local.html".into())]);
    for selection in ["external/hidden.html", "alias.html"] {
        let result = collect_scope(&project.0, Path::new(selection), &["html"]);
        assert_eq!(result.err(), Some(ScopeError::InvalidSelection));
    }
}

#[test]
fn nearest_configuration_includes_ancestors_outside_the_selected_directory() {
    let project = Project::new();
    project.file("module/src/index.html");
    project.file("module/src/other.html");
    project.file("module/csp-inspector.json");
    project.file("csp-inspector.json");
    fs::write(
        project.0.join("module/csp-inspector.json"),
        b"\xef\xbb\xbf{\"policy\":\"default-src 'none'\"}",
    )
    .unwrap();
    fs::write(
        project.0.join("csp-inspector.json"),
        "{\"includeDefaultExcluded\":[]}",
    )
    .unwrap();

    let scan = collect_scope(&project.0, Path::new("module/src"), &["html"]).unwrap();
    let mut configs = ConfigLookup::new(&scan);
    assert_eq!(
        configs.root_config().unwrap().path,
        Path::new("csp-inspector.json")
    );
    let config = configs
        .nearest(Path::new("module/src/index.html"))
        .unwrap()
        .unwrap();
    assert_eq!(config.path, Path::new("module/csp-inspector.json"));
    assert_eq!(config.contents(), Ok("{\"policy\":\"default-src 'none'\"}"));

    fs::remove_file(project.0.join("module/csp-inspector.json")).unwrap();
    let cached = configs
        .nearest(Path::new("module/src/other.html"))
        .unwrap()
        .unwrap();
    assert_eq!(cached.contents(), config.contents());
    let fresh = ConfigLookup::new(&scan)
        .nearest(Path::new("module/src/other.html"))
        .unwrap()
        .unwrap();
    assert_eq!(fresh.path, Path::new("csp-inspector.json"));
}

#[test]
fn invalid_nearest_configuration_does_not_inherit_a_farther_file() {
    let project = Project::new();
    project.file("module/index.html");
    project.file("csp-inspector.json");
    let config_path = project.0.join("module/csp-inspector.json");
    fs::write(&config_path, vec![b' '; 128 * 1024 + 1]).unwrap();

    let scan = collect_scope(&project.0, Path::new("."), &["html"]).unwrap();
    let find = || {
        ConfigLookup::new(&scan)
            .nearest(Path::new("module/index.html"))
            .unwrap()
            .unwrap()
    };
    let config = find();
    assert_eq!(config.path, Path::new("module/csp-inspector.json"));
    assert_eq!(config.contents(), Err(ConfigReadFailure::TooLarge));
    fs::write(config_path, [0xff]).unwrap();
    assert_eq!(
        find().contents(),
        Err(ConfigReadFailure::UnsupportedEncoding)
    );
}

#[test]
fn missing_configuration_and_scope_outside_root_are_distinct() {
    let project = Project::new();
    project.file("module/index.html");
    let scan = collect_scope(&project.0, Path::new("."), &["html"]).unwrap();
    let mut configs = ConfigLookup::new(&scan);
    assert!(configs
        .nearest(Path::new("module/index.html"))
        .unwrap()
        .is_none());
    assert!(matches!(
        configs.nearest(Path::new("../elsewhere.html")),
        Err(ScopeError::InvalidSelection)
    ));
}

#[test]
fn writes_one_complete_report_and_refuses_to_replace_it() {
    use csp_cli::save_new_report;
    use std::io::ErrorKind;

    let project = Project::new();
    let output = project.0.join("result.sarif");
    let outcomes = std::thread::scope(|scope| {
        let first = scope.spawn(|| save_new_report(&output, b"first"));
        let second = scope.spawn(|| save_new_report(&output, b"second"));
        [first.join().unwrap(), second.join().unwrap()]
    });
    assert_eq!(outcomes.iter().filter(|result| result.is_ok()).count(), 1);
    assert_eq!(
        outcomes.into_iter().find_map(Result::err).unwrap().kind(),
        ErrorKind::AlreadyExists
    );
    let initial = fs::read(&output).unwrap();
    assert!(initial == b"first" || initial == b"second");
    assert_eq!(
        save_new_report(&output, b"replacement").unwrap_err().kind(),
        ErrorKind::AlreadyExists
    );
    assert_eq!(fs::read(output).unwrap(), initial);
    assert_eq!(fs::read_dir(project.0.as_path()).unwrap().count(), 1);
}

#[cfg(unix)]
#[test]
fn refuses_to_replace_a_symlink_destination() {
    use csp_cli::save_new_report;
    use std::io::ErrorKind;
    use std::os::unix::fs::symlink;

    let project = Project::new();
    let missing = project.0.join("missing.sarif");
    let output = project.0.join("result.sarif");
    symlink(&missing, &output).unwrap();
    assert_eq!(
        save_new_report(&output, b"report").unwrap_err().kind(),
        ErrorKind::AlreadyExists
    );
    assert!(output.symlink_metadata().unwrap().is_symlink());
    assert!(!missing.exists());
}

#[test]
fn html_cli_scans_and_saves_a_private_relative_sarif() {
    use serde_json::Value;
    use std::process::Command;

    let project = Project::new();
    for name in [
        "page one.html",
        "nested/allowed.html",
        "nested/ignored/example.htm",
        "restored/vendor/examined.html",
        "vendor/excluded.html",
        "other.md",
    ] {
        project.file(name);
    }
    fs::write(
        project.0.join("csp-inspector.json"),
        r#"{
        "policy":"default-src 'self'; script-src-attr 'none'",
        "origin":"https://local.example",
        "includeDefaultExcluded":["restored/vendor/**"],
        "reportUnknown":true
    }"#,
    )
    .unwrap();
    fs::write(
        project.0.join("nested/csp-inspector.json"),
        r#"{"policy":"script-src-attr 'unsafe-inline'","exclude":["ignored/**"]}"#,
    )
    .unwrap();
    let content = "<!doctype html>\r\n😀<button onclick=\"privateHandler()\">Example</button>\r\n";
    for file in [
        "page one.html",
        "nested/allowed.html",
        "nested/ignored/example.htm",
        "restored/vendor/examined.html",
        "vendor/excluded.html",
    ] {
        fs::write(project.0.join(file), content).unwrap();
    }
    fs::write(project.0.join("page one.html"), format!(
        "{content}<script src=\"/good.js\"></script><script src=\"https://private.example/js\"></script>"
    )).unwrap();
    let output = project.0.join("result.sarif");
    let result = Command::new(env!("CARGO_BIN_EXE_csp-cli"))
        .args([&project.0, &output])
        .arg("--fail-on-blocked")
        .output()
        .unwrap();
    assert_eq!(result.status.code(), Some(1), "{:?}", result);
    let saved = fs::read_to_string(&output).unwrap();
    assert!(
        !saved.contains("privateHandler")
            && !saved.contains("private.example")
            && !saved.contains("local.example")
            && !saved.contains(project.0.to_str().unwrap())
    );
    let report: Value = serde_json::from_str(&saved).unwrap();
    let run = &report["runs"][0];
    assert_eq!(run["invocations"][0]["executionSuccessful"], true);
    assert_eq!(
        run["properties"]["scanSummary"],
        serde_json::json!({
            "inspected": 3, "excluded": 2, "failed": 0, "findings": 3, "blocked": 3, "unknown": 0,
        })
    );
    let event = run["results"]
        .as_array()
        .unwrap()
        .iter()
        .find(|result| {
            result["ruleId"] == "CSP002"
                && result["locations"][0]["physicalLocation"]["artifactLocation"]["uri"]
                    == "page%20one.html"
        })
        .unwrap();
    assert_eq!(
        event["locations"][0]["physicalLocation"]["region"],
        serde_json::json!({"startLine":2,"startColumn":11,"endLine":2,"endColumn":12})
    );
    assert_eq!(event["properties"]["directive"], "script-src-attr");
    assert_eq!(event["properties"]["reason"], "INLINE_BLOCKED");
    assert_eq!(
        run["results"]
            .as_array()
            .unwrap()
            .iter()
            .filter(|value| value["ruleId"] == "CSP009")
            .count(),
        1
    );
    assert_eq!(
        Command::new(env!("CARGO_BIN_EXE_csp-cli"))
            .args([&project.0, &output])
            .output()
            .unwrap()
            .status
            .code(),
        Some(2)
    );
    assert_eq!(fs::read_to_string(output).unwrap(), saved);
}

#[test]
fn html_cli_distinguishes_missing_policy_and_invalid_configuration() {
    use serde_json::Value;
    use std::process::Command;

    let project = Project::new();
    for file in [
        "baseline.html",
        "nested/invalid.html",
        "accepted/not_checked.html",
    ] {
        project.file(file);
        fs::write(
            project.0.join(file),
            "<a href='javascript:someAction()'>example</a>",
        )
        .unwrap();
    }
    fs::write(
        project.0.join("nested/csp-inspector.json"),
        r#"{"policy":"script-src 'none'","policy":"script-src 'unsafe-inline'"}"#,
    )
    .unwrap();
    fs::write(
        project.0.join("accepted/csp-inspector.json"),
        r#"{"policy":"script-src 'none'","acceptedFindings":[{}]}"#,
    )
    .unwrap();

    let output = project.0.join("result.sarif");
    let result = Command::new(env!("CARGO_BIN_EXE_csp-cli"))
        .args([&project.0, &output])
        .output()
        .unwrap();
    assert_eq!(result.status.code(), Some(2));
    let report: Value = serde_json::from_slice(&fs::read(output).unwrap()).unwrap();
    let run = &report["runs"][0];
    assert_eq!(run["invocations"][0]["executionSuccessful"], false);
    assert_eq!(run["properties"]["scanSummary"]["failed"], 2);
    assert_eq!(run["results"][0]["ruleId"], "CSP003");
    assert_eq!(run["results"][0]["kind"], "review");
    assert_eq!(
        run["artifacts"][0]["properties"]["failureReason"],
        "INVALID_ACCEPTANCE"
    );
    assert_eq!(
        run["artifacts"][2]["properties"]["failureReason"],
        "UNREADABLE_OR_INVALID_CONFIG_OBJECT"
    );
}

#[test]
fn html_cli_ignores_non_html_tokens_and_carries_hidden_unknown_reasons() {
    use serde_json::Value;
    use std::process::Command;

    let project = Project::new();
    project.file("page.html");
    fs::write(
        project.0.join("csp-inspector.json"),
        r#"{"policy":"default-src 'none'; script-src 'sha256-YWJjZA=='"}"#,
    )
    .unwrap();
    fs::write(
        project.0.join("page.html"),
        "<!-- <button onclick='fake()'> --><script>const a = '<img onload=ignored()>';</script>",
    )
    .unwrap();
    let output = project.0.join("result.sarif");
    let result = Command::new(env!("CARGO_BIN_EXE_csp-cli"))
        .args([&project.0, &output])
        .args(["--scope", "page.html", "--fail-on-blocked"])
        .output()
        .unwrap();
    assert_eq!(result.status.code(), Some(0));
    let report: Value = serde_json::from_slice(&fs::read(output).unwrap()).unwrap();
    assert_eq!(report["runs"][0]["results"].as_array().unwrap().len(), 0);
    assert_eq!(
        report["runs"][0]["artifacts"][0]["properties"]["hiddenUnknownByReason"]["HASH"],
        1
    );
}

#[test]
fn html_cli_uses_ide_columns_when_a_utf8_bom_is_present() {
    use csp_cli::{scan_html, Options};

    let project = Project::new();
    fs::write(
        project.0.join("csp-inspector.json"),
        r#"{"policy":"script-src-attr 'none'"}"#,
    )
    .unwrap();
    fs::write(
        project.0.join("page.html"),
        "\u{feff}😀<button onclick='sample()'>Example</button>\r\n",
    )
    .unwrap();
    let output = project.0.join("bom.sarif");
    let summary = scan_html(Options {
        root: &project.0,
        selection: Path::new("page.html"),
        output: &output,
        exclude: Vec::new(),
        fail_on_blocked: true,
    })
    .unwrap();
    assert_eq!(summary.blocked, 1);
    let report: serde_json::Value = serde_json::from_slice(&fs::read(output).unwrap()).unwrap();
    let region = &report["runs"][0]["results"][0]["locations"][0]["physicalLocation"]["region"];
    assert_eq!(
        *region,
        serde_json::json!({"startLine":1,"startColumn":11,"endLine":1,"endColumn":12})
    );
}

#[test]
fn html_cli_detects_javascript_navigation_with_character_references() {
    use csp_cli::{scan_html, Options};

    let project = Project::new();
    let source = include_str!("../../../src/test/testData/html-attributes/attributes.html");
    fs::write(
        project.0.join("csp-inspector.json"),
        r#"{"policy":"script-src-elem 'none'"}"#,
    )
    .unwrap();
    fs::write(project.0.join("page.html"), source).unwrap();
    let output = project.0.join("navigation.sarif");
    scan_html(Options {
        root: &project.0,
        selection: Path::new("page.html"),
        output: &output,
        exclude: Vec::new(),
        fail_on_blocked: true,
    })
    .unwrap();
    let report: serde_json::Value = serde_json::from_slice(&fs::read(output).unwrap()).unwrap();
    let locations: Vec<_> = report["runs"][0]["results"]
        .as_array()
        .unwrap()
        .iter()
        .filter(|result| result["ruleId"] == "CSP003")
        .map(|result| &result["locations"][0]["physicalLocation"]["region"])
        .filter_map(|region| {
            let line = region["startLine"].as_u64()?;
            Some((line, region["startColumn"].as_u64()?))
        })
        .collect();
    assert_eq!(
        locations,
        [
            (13, 4),
            (14, 25),
            (15, 9),
            (17, 7),
            (18, 11),
            (21, 23),
            (31, 4),
            (32, 4),
            (36, 4),
            (37, 4)
        ]
    );
}

#[test]
fn accepted_js_finding_requires_matching_location_and_source() {
    use csp_cli::{scan, Options};
    use serde_json::{json, Value};

    const DIGEST: &str = "9177da95b41b72f1dbe0af2ab7705ab76ef173ebdf86b7d333db9098e17d83c1";
    const REVIEW: &str = "synthetic private acceptance rationale";
    let project = Project::new();
    project.file("nested/panel.js");
    let source = project.0.join("nested/panel.js");
    let configuration = project.0.join("nested/csp-inspector.json");
    let mut entries = json!([{
        "path": "panel.js",
        "rule": "CSP004",
        "line": 1,
        "column": 21,
        "sourceSha256": DIGEST,
        "reason": REVIEW,
    }]);
    fs::write(&source, "\u{feff}const badge = '🧪'; eval('sample');\r\n").unwrap();

    for (case, accepted, expected_exit) in [
        ("current", true, 0),
        ("wrong-column", false, 1),
        ("stale-source", false, 1),
    ] {
        if case == "wrong-column" {
            entries[0]["column"] = json!(20);
        }
        if case == "stale-source" {
            entries[0]["column"] = json!(21);
            fs::write(&source, "const badge = '🧪'; eval('changed');\n").unwrap();
        }
        fs::write(
            &configuration,
            json!({"policy":"script-src 'none'","acceptedFindings":entries}).to_string(),
        )
        .unwrap();
        let output = project.0.join(format!("{case}.sarif"));
        let summary = scan(Options {
            root: &project.0,
            selection: Path::new("nested/panel.js"),
            output: &output,
            exclude: Vec::new(),
            fail_on_blocked: true,
        })
        .unwrap();
        assert_eq!(summary.accepted, usize::from(accepted));
        assert_eq!(summary.exit_code(true), expected_exit);
        let saved = fs::read_to_string(output).unwrap();
        assert!(!saved.contains(DIGEST) && !saved.contains(REVIEW));
        let report: Value = serde_json::from_str(&saved).unwrap();
        let finding = &report["runs"][0]["results"][0];
        assert_eq!(finding["kind"], "fail");
        assert_eq!(
            finding["locations"][0]["physicalLocation"]["region"],
            json!({
                "startLine":1,"startColumn":21,"endLine":1,"endColumn":22
            })
        );
        if accepted {
            assert_eq!(
                finding["suppressions"],
                json!([{"kind":"external","status":"accepted"}])
            );
        } else {
            assert!(finding.get("suppressions").is_none());
        }
    }
}

#[test]
fn cli_reports_invalid_script_separately_from_unknown_and_ignores_duplicate_acceptances() {
    use csp_cli::{scan, Options};
    use serde_json::Value;
    use std::fmt::Write;

    let project = Project::new();
    project.file("nested/panel.ts");
    fs::write(project.0.join("nested/panel.ts"), "eval('sample');\n").unwrap();
    fs::write(project.0.join("malformed.js"), "const incomplete = ;\n").unwrap();
    fs::write(
        project.0.join("csp-inspector.json"),
        r#"{"policy":"script-src 'none'"}"#,
    )
    .unwrap();
    let mut root = String::from(
        r#"{"policy":"script-src 'none'","acceptedFindings":[{"path":"panel.ts","rule":"CSP004","line":1,"column":1,"column":1,"sourceSha256":""#,
    );
    write!(root, r#"{}","reason":"example"}}]}}"#, "0".repeat(64)).unwrap();
    fs::write(project.0.join("nested/csp-inspector.json"), root).unwrap();

    let output = project.0.join("result.sarif");
    let summary = scan(Options {
        root: &project.0,
        selection: Path::new("."),
        output: &output,
        exclude: Vec::new(),
        fail_on_blocked: true,
    })
    .unwrap();
    assert_eq!(summary.failed, 2);
    assert_eq!(summary.unknown, 0);
    assert_eq!(summary.findings, 0);
    assert_eq!(summary.exit_code(true), 2);
    let report: Value = serde_json::from_slice(&fs::read(output).unwrap()).unwrap();
    let artifacts = &report["runs"][0]["artifacts"];
    assert_eq!(
        artifacts[0]["properties"]["failureReason"],
        "INVALID_SCRIPT_SYNTAX"
    );
    assert_eq!(
        artifacts[1]["properties"]["failureReason"],
        "INVALID_ACCEPTANCE"
    );
}

fn check_html_results(policy: &str, html: &str, exit: u8) -> Vec<(String, String, u64)> {
    check_page(
        serde_json::json!({"policy":policy,"reportUnknown":true}),
        html,
        exit,
    )
}

fn check_page(config: serde_json::Value, html: &str, exit: u8) -> Vec<(String, String, u64)> {
    use csp_cli::{scan, Options};
    use serde_json::Value;

    let project = Project::new();
    fs::write(project.0.join("csp-inspector.json"), config.to_string()).unwrap();
    fs::write(project.0.join("page.html"), html).unwrap();
    let output = project.0.join("results.sarif");
    let summary = scan(Options {
        root: &project.0,
        selection: Path::new("page.html"),
        output: &output,
        exclude: Vec::new(),
        fail_on_blocked: true,
    })
    .unwrap();
    assert_eq!(summary.exit_code(true), exit);
    let report: Value = serde_json::from_slice(&fs::read(output).unwrap()).unwrap();
    report["runs"][0]["results"]
        .as_array()
        .unwrap()
        .iter()
        .map(|finding| {
            let region = &finding["locations"][0]["physicalLocation"]["region"];
            (
                finding["ruleId"].as_str().unwrap().to_owned(),
                finding["properties"]["verdict"]
                    .as_str()
                    .unwrap()
                    .to_owned(),
                region["startLine"].as_u64().unwrap(),
            )
        })
        .collect()
}

#[test]
fn relative_paths_preserve_origin_and_only_defer_path_dependent_decisions() {
    let config: serde_json::Value = serde_json::from_str(include_str!(
        "../../../fixtures/cli-parity/relative/csp-inspector.json"
    ))
    .unwrap();
    let page = include_str!("../../../fixtures/cli-parity/relative/index.html");
    assert_eq!(
        check_page(config.clone(), page, 1),
        [
            ("CSP009".into(), "blocked".into(), 1),
            ("CSP011".into(), "unknown".into(), 3),
            ("CSP011".into(), "unknown".into(), 4),
            ("CSP009".into(), "blocked".into(), 5),
        ]
    );
    for path in ["./site.js", "../app.js", "%2e%2E/site.js", "js//site.js"] {
        let html = format!(r#"<script src="{path}"></script>"#);
        assert_eq!(
            check_page(config.clone(), &html, 1),
            [("CSP009".into(), "blocked".into(), 1)],
            "{path}"
        );
    }
    let script = r#"<script src="./site.js"></script>"#;
    let unknown = [("CSP009".into(), "unknown".into(), 1)];
    assert_eq!(check_html_results("default-src 'none'", script, 0), unknown);
    for html in [
        r#"<base href="/other/"><script src="./site.js"></script>"#,
        r#"<script src="../bad%xx.js"></script>"#,
    ] {
        assert_eq!(check_page(config.clone(), html, 0), unknown);
    }
}

#[test]
fn template_literals_do_not_hide_other_javascript_calls() {
    let findings = check_html_results(
        "script-src 'unsafe-inline' https:",
        r#"<script>
const greeting = `Hello ${name}`;
eval('1');
</script>
<script type="application/json">{"text":"eval('1')"}</script>
<script src="https://example.test/script.js">eval('1')</script>
<script>const example = `eval('1')`;</script>"#,
        1,
    );
    assert_eq!(findings, [("CSP004".into(), "blocked".into(), 3)]);
}

#[test]
fn strict_dynamic_uses_the_scripts_own_context() {
    let policy = "script-src 'strict-dynamic' 'nonce-abc'";
    let script = r#"<script src="https://example.test/app.js"></script>"#;
    for sibling in [
        "<svg></svg>",
        "<svg/>",
        "<iframe></iframe>",
        "<template></template>",
        "<div id=a id=b></div>",
        "<noscript></noscript>",
        "<math></math>",
    ] {
        for page in [format!("{script}{sibling}"), format!("{sibling}{script}")] {
            assert_eq!(
                check_html_results(policy, &page, 1),
                [("CSP009".into(), "blocked".into(), 1)],
                "{page}"
            );
        }
    }
    for uncertain in [
        format!("<template><template></template>{script}</template>"),
        r#"<script src="a.js" src="b.js"></script>"#.to_owned(),
    ] {
        assert_eq!(
            check_html_results(policy, &uncertain, 0),
            [("CSP009".into(), "unknown".into(), 1)]
        );
    }
}

#[test]
fn stylesheet_nonce_matches_before_url_checks() {
    let findings = check_html_results(
        "style-src 'nonce-abc'",
        r#"<link rel="stylesheet" nonce="abc" href="https://example.test/a.css">
<link rel="stylesheet" nonce="{{ token }}" href="https://example.test/b.css">
<link rel="stylesheet" nonce="Abc" href="https://example.test/c.css">
<link rel="stylesheet" href="https://example.test/d.css">"#,
        1,
    );
    assert_eq!(
        findings,
        [
            ("CSP010".into(), "unknown".into(), 2),
            ("CSP010".into(), "blocked".into(), 3),
            ("CSP010".into(), "blocked".into(), 4)
        ]
    );
}

#[test]
fn navigation_requires_a_submitting_control_or_frameset_parent() {
    let results = check_html_results(
        "script-src 'none'",
        r#"<frameset><frame src="javascript:void(0)"></frameset>
<frame src="javascript:void(0)">
<form method="dialog">
<button formmethod="get" formaction="javascript:void(0)">Send</button>
<input type="submit" formaction="javascript:void(0)">
</form>
<input form="order" type="submit" formaction="javascript:void(0)">
<button type="reset" form="order" formaction="javascript:void(0)">Reset</button>"#,
        1,
    );
    assert_eq!(
        results,
        [1, 4, 7].map(|line| ("CSP003".into(), "blocked".into(), line))
    );
}
