use crate::{scope::relative_selection, ScopeError, ScopeScan};
use std::{
    collections::HashMap,
    fs::File,
    io::{self, Read},
    path::{Path, PathBuf},
    sync::Arc,
};

const CONFIG_FILE: &str = "csp-inspector.json";
const MAX_CONFIG_BYTES: usize = 128 * 1024;

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum ConfigReadFailure {
    TooLarge,
    Unreadable,
    UnsupportedEncoding,
}

#[derive(Clone)]
pub struct LocatedConfig {
    pub path: PathBuf,
    content: Result<Arc<str>, ConfigReadFailure>,
}

impl LocatedConfig {
    pub fn contents(&self) -> Result<&str, ConfigReadFailure> {
        self.content.as_deref().map_err(|error| *error)
    }
}

/// Caches nearest configurations for one scan. A failed nearest file shadows farther settings.
pub struct ConfigLookup<'scope> {
    root: &'scope Path,
    directories: HashMap<PathBuf, Option<LocatedConfig>>,
}

impl<'scope> ConfigLookup<'scope> {
    pub fn new(scope: &'scope ScopeScan) -> Self {
        Self {
            root: &scope.root,
            directories: HashMap::new(),
        }
    }

    /// The root configuration is also the source of exceptions to the default file exclusions.
    pub fn root_config(&mut self) -> Option<LocatedConfig> {
        self.lookup_directory(Path::new(""))
    }

    pub fn nearest(&mut self, file: &Path) -> Result<Option<LocatedConfig>, ScopeError> {
        let path = relative_selection(file).ok_or(ScopeError::InvalidSelection)?;
        let parent = path.parent().ok_or(ScopeError::InvalidSelection)?;
        Ok(self.lookup_directory(parent))
    }

    fn lookup_directory(&mut self, directory: &Path) -> Option<LocatedConfig> {
        let mut visited = Vec::new();
        let mut ancestor = Some(directory);
        let mut result = None;
        while let Some(current) = ancestor {
            if let Some(cached) = self.directories.get(current) {
                result = cached.clone();
                break;
            }
            visited.push(current);
            result = read_candidate(self.root, current.join(CONFIG_FILE));
            if result.is_some() {
                break;
            }
            ancestor = current.parent();
        }
        for directory in visited {
            self.directories
                .insert(directory.to_owned(), result.clone());
        }
        result
    }
}

fn read_candidate(root: &Path, path: PathBuf) -> Option<LocatedConfig> {
    let absolute = root.join(&path);
    let content = match absolute.symlink_metadata() {
        Ok(metadata) if metadata.is_dir() || metadata.len() > MAX_CONFIG_BYTES as u64 => {
            Err(ConfigReadFailure::TooLarge)
        }
        Ok(metadata)
            if metadata.is_file() && absolute.canonicalize().ok().as_ref() == Some(&absolute) =>
        {
            read_config(&absolute)
        }
        Err(error) if error.kind() == io::ErrorKind::NotFound => return None,
        _ => Err(ConfigReadFailure::Unreadable),
    };
    Some(LocatedConfig { path, content })
}

fn read_config(file: &Path) -> Result<Arc<str>, ConfigReadFailure> {
    let mut bytes = Vec::new();
    File::open(file)
        .and_then(|file| {
            file.take(MAX_CONFIG_BYTES as u64 + 1)
                .read_to_end(&mut bytes)
        })
        .map_err(|_| ConfigReadFailure::Unreadable)?;
    if bytes.len() > MAX_CONFIG_BYTES {
        return Err(ConfigReadFailure::TooLarge);
    }
    let bytes = bytes.strip_prefix(b"\xef\xbb\xbf").unwrap_or(&bytes);
    std::str::from_utf8(bytes)
        .map(Arc::from)
        .map_err(|_| ConfigReadFailure::UnsupportedEncoding)
}
