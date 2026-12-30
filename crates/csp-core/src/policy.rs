use crate::source::SourceEntry;
use std::{collections::BTreeMap, error::Error, fmt, ops::Range};

#[derive(Debug, Eq, PartialEq)]
pub struct Directive<'policy> {
    sources: Vec<&'policy str>,
    pub(crate) entries: Vec<SourceEntry<'policy>>,
}

impl<'policy> Directive<'policy> {
    pub fn sources(&self) -> &[&'policy str] {
        &self.sources
    }

    pub(crate) fn has(&self, keyword: &str) -> bool {
        self.sources
            .iter()
            .any(|source| source.eq_ignore_ascii_case(keyword))
    }
}

/// Positions are half-open UTF-16 ranges, matching the offsets used by the editor.
#[derive(Debug, Eq, PartialEq)]
pub struct DirectiveLocation {
    pub name: String,
    pub name_range: Range<usize>,
    pub source_ranges: Vec<Range<usize>>,
}

#[derive(Debug, Eq, PartialEq)]
pub struct Policy<'policy> {
    directives: BTreeMap<String, Directive<'policy>>,
    locations: Vec<DirectiveLocation>,
}

#[derive(Debug, Eq, PartialEq)]
pub enum PolicyParseError {
    Empty,
    PolicyList,
    NullCharacter,
    InvalidDirectiveName,
}

impl fmt::Display for PolicyParseError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(match self {
            Self::Empty => "expected at least one CSP directive",
            Self::PolicyList => "expected a single CSP policy without commas",
            Self::NullCharacter => "unexpected NUL in CSP policy",
            Self::InvalidDirectiveName => "invalid CSP directive name",
        })
    }
}

impl Error for PolicyParseError {}

impl<'policy> Policy<'policy> {
    /// Parses a single policy. The first directive with each name supplies its sources.
    pub fn parse(input: &'policy str) -> Result<Self, PolicyParseError> {
        if input.chars().all(policy_whitespace) {
            return Err(PolicyParseError::Empty);
        }
        if input.contains(',') {
            return Err(PolicyParseError::PolicyList);
        }
        if input.contains('\0') {
            return Err(PolicyParseError::NullCharacter);
        }
        let mut policy = Self {
            directives: BTreeMap::new(),
            locations: Vec::new(),
        };
        let mut offset = 0;
        for part in input.split(';') {
            policy.parse_directive(part, offset)?;
            offset += part.encode_utf16().count() + 1;
        }
        if policy.locations.is_empty() {
            return Err(PolicyParseError::Empty);
        }
        Ok(policy)
    }

    /// Looks up a directive by its canonical lowercase name.
    pub fn directive(&self, name: &str) -> Option<&Directive<'policy>> {
        self.directives.get(name)
    }

    pub(crate) fn effective(
        &self,
        fallbacks: &[&'static str],
    ) -> Option<(&'static str, &Directive<'policy>)> {
        fallbacks
            .iter()
            .copied()
            .find_map(|name| self.directive(name).map(|directive| (name, directive)))
    }

    /// Includes repeated directives so callers can report ignored duplicates.
    pub fn locations(&self) -> &[DirectiveLocation] {
        &self.locations
    }

    fn parse_directive(
        &mut self,
        part: &'policy str,
        offset: usize,
    ) -> Result<(), PolicyParseError> {
        let content = part.trim_matches(policy_whitespace);
        if content.is_empty() {
            return Ok(());
        }
        let mut next_position = offset
            + part[..part.len() - part.trim_start_matches(policy_whitespace).len()]
                .encode_utf16()
                .count();
        let mut tokens = content.split(source_separator).filter_map(|token| {
            let begin = next_position;
            let end = begin + token.encode_utf16().count();
            next_position = end + 1;
            (!token.is_empty()).then_some((token, begin..end))
        });
        let (original_name, name_range) = tokens
            .next()
            .ok_or(PolicyParseError::InvalidDirectiveName)?;
        if !valid_name(original_name) {
            return Err(PolicyParseError::InvalidDirectiveName);
        }
        let name = original_name.to_ascii_lowercase();
        let (sources, source_ranges): (Vec<&str>, _) = tokens.unzip();
        self.directives.entry(name.clone()).or_insert_with(|| {
            let entries = sources
                .iter()
                .map(|source| SourceEntry::parse(source))
                .collect();
            Directive { sources, entries }
        });
        self.locations.push(DirectiveLocation {
            name,
            name_range,
            source_ranges,
        });
        Ok(())
    }
}

fn valid_name(name: &str) -> bool {
    let mut bytes = name.bytes();
    matches!(bytes.next(), Some(first) if first.is_ascii_alphabetic())
        && bytes.all(|byte| byte.is_ascii_alphanumeric() || byte == b'-')
}

// The existing JVM parser trims Kotlin Char whitespace and splits on CSP source separators.
fn policy_whitespace(character: char) -> bool {
    (character.is_whitespace() && character != '\u{85}') || matches!(character, '\u{1c}'..='\u{1f}')
}

fn source_separator(character: char) -> bool {
    matches!(character, ' ' | '\t' | '\n' | '\r' | '\u{c}')
}
