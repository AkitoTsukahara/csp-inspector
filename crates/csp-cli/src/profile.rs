use crate::web_url::parse_origin;
use csp_core::UrlParts;
use serde_core::de::{self, Deserializer, MapAccess, Visitor};
use serde_json::{Map, Value};
use std::{collections::HashSet, fmt, path::Path};

pub(crate) struct Profile<'text> {
    pub policy: &'text str,
    pub origin: Option<UrlParts<'text>>,
    pub report_unknown: bool,
    pub exclude: Vec<Glob>,
    pub include_default_excluded: Vec<Glob>,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub(crate) enum InvalidConfig {
    InvalidObject,
    UnknownField,
    MissingOrInvalidPolicy,
    InvalidOrigin,
    InvalidReportUnknown,
    InvalidGlob,
    RootOnly,
    UnsupportedAcceptedFindings,
}

impl InvalidConfig {
    pub fn code(self) -> &'static str {
        match self {
            Self::InvalidObject => "INVALID_CONFIG_OBJECT",
            Self::UnknownField => "INVALID_CONFIG_FIELD",
            Self::MissingOrInvalidPolicy => "INVALID_POLICY",
            Self::InvalidOrigin => "INVALID_ORIGIN",
            Self::InvalidReportUnknown => "INVALID_REPORT_UNKNOWN",
            Self::InvalidGlob => "INVALID_OR_UNSUPPORTED_GLOB",
            Self::RootOnly => "ROOT_ONLY_FIELD",
            Self::UnsupportedAcceptedFindings => "UNSUPPORTED_ACCEPTED_FINDINGS",
        }
    }
}

pub(crate) fn parse_unique_object(text: &str) -> Result<Map<String, Value>, InvalidConfig> {
    struct UniqueObject;

    impl<'de> Visitor<'de> for UniqueObject {
        type Value = Map<String, Value>;

        fn expecting(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
            f.write_str("a JSON object with unique fields")
        }

        fn visit_map<A: MapAccess<'de>>(self, mut input: A) -> Result<Self::Value, A::Error> {
            let mut fields = Map::new();
            while let Some((key, value)) = input.next_entry::<String, Value>()? {
                if fields.insert(key, value).is_some() {
                    return Err(de::Error::custom("duplicate field"));
                }
            }
            Ok(fields)
        }
    }

    let mut decoder = serde_json::Deserializer::from_str(text);
    let object = decoder
        .deserialize_map(UniqueObject)
        .map_err(|_| InvalidConfig::InvalidObject)?;
    decoder.end().map_err(|_| InvalidConfig::InvalidObject)?;
    Ok(object)
}

pub(crate) fn profile(
    object: &Map<String, Value>,
    is_root: bool,
) -> Result<Profile<'_>, InvalidConfig> {
    if object.keys().any(|key| {
        !matches!(
            key.as_str(),
            "policy"
                | "origin"
                | "reportUnknown"
                | "exclude"
                | "includeDefaultExcluded"
                | "acceptedFindings"
        )
    }) {
        return Err(InvalidConfig::UnknownField);
    }
    if !is_root && object.contains_key("includeDefaultExcluded") {
        return Err(InvalidConfig::RootOnly);
    }
    if object
        .get("acceptedFindings")
        .is_some_and(|value| !value.as_array().is_some_and(Vec::is_empty))
    {
        return Err(InvalidConfig::UnsupportedAcceptedFindings);
    }
    let policy = object
        .get("policy")
        .and_then(Value::as_str)
        .ok_or(InvalidConfig::MissingOrInvalidPolicy)?;
    let origin = object
        .get("origin")
        .map(|value| {
            value
                .as_str()
                .and_then(parse_origin)
                .ok_or(InvalidConfig::InvalidOrigin)
        })
        .transpose()?;
    let report_unknown = object
        .get("reportUnknown")
        .map(|value| value.as_bool().ok_or(InvalidConfig::InvalidReportUnknown))
        .transpose()?
        .unwrap_or(false);
    let globs = |name| -> Result<Vec<Glob>, InvalidConfig> {
        let Some(value) = object.get(name) else {
            return Ok(Vec::new());
        };
        value
            .as_array()
            .ok_or(InvalidConfig::InvalidGlob)?
            .iter()
            .map(|item| {
                item.as_str()
                    .and_then(Glob::parse)
                    .ok_or(InvalidConfig::InvalidGlob)
            })
            .collect()
    };
    Ok(Profile {
        policy,
        origin,
        report_unknown,
        exclude: globs("exclude")?,
        include_default_excluded: globs("includeDefaultExcluded")?,
    })
}

#[derive(Clone, Copy)]
enum Part {
    Literal(char),
    Single,
    Segment,
    Recursive,
}

pub(crate) struct Glob(Vec<Part>);

impl Glob {
    pub fn parse(pattern: &str) -> Option<Self> {
        if pattern.is_empty()
            || pattern.starts_with('/')
            || pattern.len() > 1024
            || pattern
                .chars()
                .any(|c| c.is_control() || matches!(c, '[' | ']' | '{' | '}' | '\\'))
        {
            return None;
        }
        let mut tokens = Vec::new();
        let mut chars = pattern.chars().peekable();
        while let Some(ch) = chars.next() {
            tokens.push(match ch {
                '?' => Part::Single,
                '*' if chars.next_if_eq(&'*').is_some() => Part::Recursive,
                '*' => Part::Segment,
                ch => Part::Literal(ch),
            });
        }
        Some(Self(tokens))
    }

    pub fn matches(&self, path: &Path) -> bool {
        let Some(name) = path_text(path) else {
            return false;
        };
        let chars: Vec<_> = name.chars().collect();
        let mut pending = vec![(0, 0)];
        let mut visited = HashSet::new();
        while let Some((token, offset)) = pending.pop() {
            if !visited.insert((token, offset)) {
                continue;
            }
            let current = chars.get(offset);
            match self.0.get(token) {
                None if current.is_none() => return true,
                Some(Part::Literal(ch)) if current == Some(ch) => {
                    pending.push((token + 1, offset + 1))
                }
                Some(Part::Single) if current.is_some_and(|ch| *ch != '/') => {
                    pending.push((token + 1, offset + 1))
                }
                Some(Part::Segment | Part::Recursive) => {
                    pending.push((token + 1, offset));
                    if current
                        .is_some_and(|ch| *ch != '/' || matches!(self.0[token], Part::Recursive))
                    {
                        pending.push((token, offset + 1));
                    }
                }
                _ => {}
            }
        }
        false
    }
}

pub(crate) fn path_text(path: &Path) -> Option<String> {
    let parts: Option<Vec<_>> = path.iter().map(|segment| segment.to_str()).collect();
    Some(parts?.join("/"))
}
