use std::{
    fs, io,
    path::{Component, Path, PathBuf},
};

#[derive(Debug, Eq, PartialEq)]
pub enum ScopeError {
    InvalidRoot,
    InvalidSelection,
}

#[derive(Debug, Eq, PartialEq)]
pub enum ScopeEntry {
    File(PathBuf),
    Unreadable { path: PathBuf, kind: io::ErrorKind },
}

impl ScopeEntry {
    fn path(&self) -> &Path {
        match self {
            Self::File(path) | Self::Unreadable { path, .. } => path,
        }
    }
}

pub struct ScopeScan {
    pub root: PathBuf,
    pub entries: Vec<ScopeEntry>,
}

/// Enumerates supported files under a root-relative selection. Symlink entries are skipped.
/// Callers apply configuration and scan-level exclusions before opening a returned file.
pub fn collect_scope(
    project_root: &Path,
    selection: &Path,
    extensions: &[&str],
) -> Result<ScopeScan, ScopeError> {
    let root = project_root
        .canonicalize()
        .map_err(|_| ScopeError::InvalidRoot)?;
    if !root.is_dir() {
        return Err(ScopeError::InvalidRoot);
    }
    let selection = relative_selection(selection).ok_or(ScopeError::InvalidSelection)?;
    let selected = root.join(&selection);
    if selected.canonicalize().ok().as_ref() != Some(&selected) {
        return Err(ScopeError::InvalidSelection);
    }

    let mut entries = Vec::new();
    let mut pending = vec![selection];
    while let Some(path) = pending.pop() {
        let absolute = root.join(&path);
        let entry = match absolute.symlink_metadata() {
            Ok(entry) => entry,
            Err(error) => {
                entries.push(ScopeEntry::Unreadable {
                    path,
                    kind: error.kind(),
                });
                continue;
            }
        };
        if entry.is_symlink() {
            continue;
        }
        match absolute.canonicalize() {
            Ok(resolved) if resolved == absolute => {}
            Ok(_) => continue,
            Err(error) => {
                entries.push(ScopeEntry::Unreadable {
                    path,
                    kind: error.kind(),
                });
                continue;
            }
        }
        if entry.is_file() && has_extension(&path, extensions) {
            entries.push(ScopeEntry::File(path));
        } else if entry.is_dir() {
            visit_directory(&absolute, path, &mut pending, &mut entries);
        }
    }
    entries.sort_by(|left, right| left.path().cmp(right.path()));
    Ok(ScopeScan { root, entries })
}

pub(crate) fn relative_selection(selection: &Path) -> Option<PathBuf> {
    let mut path = PathBuf::new();
    for component in selection.components() {
        match component {
            Component::Normal(name) => path.push(name),
            Component::CurDir => {}
            _ => return None,
        }
    }
    Some(path)
}

fn visit_directory(
    absolute: &Path,
    relative: PathBuf,
    pending: &mut Vec<PathBuf>,
    entries: &mut Vec<ScopeEntry>,
) {
    let mut failed = None;
    match fs::read_dir(absolute) {
        Ok(children) => {
            for child in children {
                match child {
                    Ok(child) => pending.push(relative.join(child.file_name())),
                    Err(error) => failed = Some(error.kind()),
                }
            }
        }
        Err(error) => failed = Some(error.kind()),
    }
    if let Some(kind) = failed {
        entries.push(ScopeEntry::Unreadable {
            path: relative,
            kind,
        });
    }
}

fn has_extension(path: &Path, extensions: &[&str]) -> bool {
    path.file_name()
        .and_then(|name| name.to_str())
        .is_some_and(|name| {
            extensions
                .iter()
                .filter(|extension| !extension.is_empty())
                .any(|extension| {
                    let Some(prefix_length) = name.len().checked_sub(extension.len() + 1) else {
                        return false;
                    };
                    name.as_bytes()[prefix_length] == b'.'
                        && name[prefix_length + 1..].eq_ignore_ascii_case(extension)
                })
        })
}

/// Default exclusions are exact directory components at any depth. A caller can restore individual
/// files under these directories according to the project's includeDefaultExcluded configuration.
pub fn is_default_excluded(relative_file: &Path) -> bool {
    relative_file.parent().is_some_and(|parent| {
        parent.components().any(|component| {
            matches!(
                component.as_os_str().to_str(),
                Some("node_modules" | "vendor" | "dist")
            )
        })
    })
}
