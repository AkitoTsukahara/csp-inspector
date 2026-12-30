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
