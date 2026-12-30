use csp_cli::{collect_scope, is_default_excluded, ScopeEntry, ScopeError};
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
