use crate::web_url::parse_origin;
use csp_core::{Rule, UrlParts};
use serde_core::de::{self, Deserializer, MapAccess, Visitor};
use serde_json::{value::RawValue, Map, Value};
use std::{
    collections::{HashMap, HashSet},
    fmt,
    path::Path,
};

pub(crate) struct Profile<'text> {
    pub policy: &'text str,
    pub origin: Option<UrlParts<'text>>,
    pub report_unknown: bool,
    pub exclude: Vec<Glob>,
    pub include_default_excluded: Vec<Glob>,
    pub accepted_findings: &'text HashMap<String, Vec<Acceptance>>,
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
    InvalidAcceptance,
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
            Self::InvalidAcceptance => "INVALID_ACCEPTANCE",
        }
    }
}

fn parse_unique_fields(text: &str) -> Result<Map<String, Value>, InvalidConfig> {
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

pub(crate) struct ConfigObject {
    fields: Map<String, Value>,
    accepted_findings: Result<HashMap<String, Vec<Acceptance>>, InvalidConfig>,
}

pub(crate) fn parse_config(text: &str) -> Result<ConfigObject, InvalidConfig> {
    struct ConfigFields;

    impl<'de> Visitor<'de> for ConfigFields {
        type Value = (Map<String, Value>, Option<Box<RawValue>>);

        fn expecting(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
            f.write_str("a configuration object with unique fields")
        }

        fn visit_map<A: MapAccess<'de>>(self, mut input: A) -> Result<Self::Value, A::Error> {
            let mut fields = Map::new();
            let mut accepted_findings = None;
            while let Some(key) = input.next_key::<String>()? {
                if key == "acceptedFindings" {
                    if accepted_findings.is_some() {
                        return Err(de::Error::custom("duplicate field"));
                    }
                    accepted_findings = Some(input.next_value()?);
                } else if fields.insert(key, input.next_value()?).is_some() {
                    return Err(de::Error::custom("duplicate field"));
                }
            }
            Ok((fields, accepted_findings))
        }
    }

    let mut decoder = serde_json::Deserializer::from_str(text);
    let (fields, accepted_findings) = decoder
        .deserialize_map(ConfigFields)
        .map_err(|_| InvalidConfig::InvalidObject)?;
    decoder.end().map_err(|_| InvalidConfig::InvalidObject)?;
    Ok(ConfigObject {
        fields,
        accepted_findings: parse_acceptances(accepted_findings.as_deref()),
    })
}

pub(crate) struct Acceptance {
    pub rule: Rule,
    pub position: crate::SourcePosition,
    pub digest: String,
}

fn parse_acceptances(
    raw: Option<&RawValue>,
) -> Result<HashMap<String, Vec<Acceptance>>, InvalidConfig> {
    let Some(raw) = raw else {
        return Ok(HashMap::new());
    };
    let bad = InvalidConfig::InvalidAcceptance;
    let entries: Vec<&RawValue> = serde_json::from_str(raw.get()).map_err(|_| bad)?;
    let mut files: HashMap<String, Vec<Acceptance>> = HashMap::new();
    for record in entries {
        let fields = parse_unique_fields(record.get()).map_err(|_| bad)?;
        if fields.len() != 6 {
            return Err(bad);
        }
        let text = |key| fields.get(key).and_then(Value::as_str).ok_or(bad);
        let positive_integer = |key| {
            fields
                .get(key)
                .and_then(Value::as_u64)
                .filter(|value| (1..=i32::MAX as u64).contains(value))
                .map(|value| value as usize)
                .ok_or(bad)
        };
        let path = text("path")?;
        let rule_id = text("rule")?;
        let rule = Rule::ALL
            .into_iter()
            .find(|rule| rule.id() == rule_id)
            .ok_or(bad)?;
        let position = crate::SourcePosition {
            line: positive_integer("line")?,
            column: positive_integer("column")?,
        };
        let digest = text("sourceSha256")?;
        if path
            .chars()
            .any(|character| character < ' ' || matches!(character, '\\' | ':'))
            || path
                .split('/')
                .any(|component| matches!(component, "" | "." | ".."))
            || digest.len() != 64
            || !digest
                .bytes()
                .all(|byte| matches!(byte, b'0'..=b'9' | b'a'..=b'f'))
            || text("reason")?.trim().is_empty()
        {
            return Err(bad);
        }
        let matches = files.entry(path.to_owned()).or_default();
        if matches
            .iter()
            .any(|existing| existing.rule == rule && existing.position == position)
        {
            return Err(bad);
        }
        matches.push(Acceptance {
            rule,
            position,
            digest: digest.to_owned(),
        });
    }
    Ok(files)
}

pub(crate) fn profile(config: &ConfigObject, is_root: bool) -> Result<Profile<'_>, InvalidConfig> {
    let object = &config.fields;
    if object.keys().any(|key| {
        !matches!(
            key.as_str(),
            "policy" | "origin" | "reportUnknown" | "exclude" | "includeDefaultExcluded"
        )
    }) {
        return Err(InvalidConfig::UnknownField);
    }
    if !is_root && object.contains_key("includeDefaultExcluded") {
        return Err(InvalidConfig::RootOnly);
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
        accepted_findings: config.accepted_findings.as_ref().map_err(|error| *error)?,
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
