//! Filesystem and reporting adapters for the IDE-independent scanner.

#![forbid(unsafe_code)]

mod config;
mod html;
mod javascript;
mod position;
mod profile;
mod report_file;
mod scan;
mod scope;
mod web_url;

pub use config::{ConfigLookup, ConfigReadFailure, LocatedConfig};
pub use position::{SourcePosition, SourcePositions};
pub use report_file::save_new_report;
pub use scan::{scan, scan_html, Options, ScanError, Summary};
pub use scope::{collect_scope, is_default_excluded, ScopeEntry, ScopeError, ScopeScan};
