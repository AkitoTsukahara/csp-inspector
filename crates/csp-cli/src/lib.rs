//! Filesystem and reporting adapters for the IDE-independent scanner.

#![forbid(unsafe_code)]

mod scope;

pub use scope::{collect_scope, is_default_excluded, ScopeEntry, ScopeError, ScopeScan};
