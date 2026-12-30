//! Filesystem and reporting adapters for the IDE-independent scanner.

#![forbid(unsafe_code)]

mod config;
mod position;
mod report_file;
mod scope;

pub use config::{ConfigLookup, ConfigReadFailure, LocatedConfig};
pub use position::{SourcePosition, SourcePositions};
pub use report_file::save_new_report;
pub use scope::{collect_scope, is_default_excluded, ScopeEntry, ScopeError, ScopeScan};
