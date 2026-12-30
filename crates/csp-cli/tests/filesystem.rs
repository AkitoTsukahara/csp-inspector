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
        "other.ts",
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
        serde_json::json!({"startLine":2,"startColumn":11})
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
fn html_cli_distinguishes_missing_invalid_and_unsupported_configuration() {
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
        "UNSUPPORTED_ACCEPTED_FINDINGS"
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
    assert_eq!(*region, serde_json::json!({"startLine":1,"startColumn":11}));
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
            (line >= 31).then(|| (line, region["startColumn"].as_u64().unwrap()))
        })
        .collect();
    assert_eq!(locations, [(31, 4), (32, 4), (36, 4), (37, 4)]);
}
