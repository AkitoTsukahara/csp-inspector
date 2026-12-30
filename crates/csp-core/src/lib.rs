//! CSP Inspector policy logic without IDE APIs or I/O.

#![forbid(unsafe_code)]

mod external;
mod finding;
mod inline;
mod policy;
mod review;
mod source;
mod source_match;
mod string_compilation;

pub use external::{evaluate_external, ExternalKind, ExternalObservation};
pub use finding::{classify_finding, FindingDisposition, Rule};
pub use inline::{evaluate_inline, InlineKind, InlineObservation};
pub use policy::{Directive, DirectiveLocation, Policy, PolicyParseError};
pub use review::{inspect_policy, PolicyFinding, PolicyFindingKind, PolicyRule};
pub use source::HashAlgorithm;
pub use source_match::UrlParts;
pub use string_compilation::{evaluate_string_compilation, Decision, Reason, Verdict};
