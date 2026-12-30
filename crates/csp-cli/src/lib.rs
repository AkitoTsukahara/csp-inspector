//! Filesystem and reporting adapters for the IDE-independent scanner.

#![forbid(unsafe_code)]

mod config;
mod scope;

pub use config::{ConfigLookup, ConfigReadFailure, LocatedConfig};
pub use scope::{collect_scope, is_default_excluded, ScopeEntry, ScopeError, ScopeScan};
