use crate::{
    javascript::inspect_script,
    scan::LocatedDecision,
    web_url::{parse_url, resolve_relative},
};
use csp_core::{
    evaluate_external, evaluate_inline, ExternalKind, ExternalObservation, InlineKind,
    InlineObservation, Policy, Rule, UrlParts,
};
use html5gum::{
    emitters::default::{DefaultEmitter, StartTag},
    Token, Tokenizer,
};
use oxc::span::SourceType;

struct HtmlScan<'text, 'policy> {
    source: &'text str,
    policy: &'policy Policy<'policy>,
    origin: Option<&'policy UrlParts<'policy>>,
    adoption: bool,
    base_may_differ: bool,
    results: Vec<LocatedDecision>,
}

pub(crate) fn inspect_html(
    source: &str,
    policy: &Policy<'_>,
    origin: Option<&UrlParts<'_>>,
    adoption: bool,
) -> Vec<LocatedDecision> {
    let mut emitter = DefaultEmitter::<usize>::new_with_span();
    emitter.naively_switch_states(true);
    let tokens: Vec<_> = Tokenizer::new_with_emitter(source, emitter)
        .map(|result| result.expect("in-memory UTF-8 input cannot fail to read"))
        .collect();
    let base_may_differ = tokens.iter().any(|token| {
        matches!(token, Token::StartTag(tag) if bytes(&tag.name) == "base" && attr(tag, "href").is_some())
    });
    let mut scan = HtmlScan {
        source,
        policy,
        origin,
        adoption,
        base_may_differ,
        results: Vec::new(),
    };
    // Track only contexts that affect parser insertion. A sibling cannot change a script's status.
    let mut uncertain_ancestors = Vec::new();
    let mut duplicate_attribute = None;
    let mut navigation = NavigationContext::default();
    for (index, token) in tokens.iter().enumerate() {
        match token {
            Token::Error(error) if error.value == html5gum::Error::DuplicateAttribute => {
                duplicate_attribute = Some(error.span.start);
            }
            Token::EndTag(end) => {
                let name = bytes(&end.name);
                if uncertain_ancestors.last() == Some(&name) {
                    uncertain_ancestors.pop();
                }
                navigation.close(name);
            }
            _ => {}
        }
        if let Token::StartTag(tag) = token {
            let duplicate = duplicate_attribute
                .take()
                .is_some_and(|offset| (tag.span.start..tag.span.end).contains(&offset));
            let position = tag.span.start + 1;
            let name = bytes(&tag.name);
            match name {
                "template" | "noscript" | "iframe" | "noframes" => uncertain_ancestors.push(name),
                "svg" | "math" if !tag.self_closing => uncertain_ancestors.push(name),
                _ => {}
            }
            let raw_tag = source.get(tag.span.start..tag.span.end).unwrap_or_default();
            let generated = is_dynamic(raw_tag);
            let nonce = tag.attributes.get(&b"nonce"[..]).and_then(|attribute| {
                let raw = source.get(attribute.span.start..attribute.span.end)?;
                let nonce = bytes(&attribute.value);
                (!is_dynamic(nonce) && !raw.contains('&')).then_some(nonce)
            });
            scan.attributes(tag, navigation.attribute(tag));
            navigation.open(tag);
            if matches!(name, "script" | "style") {
                let tag_type = attr(tag, "type").map_or("", |(value, _)| value.trim());
                if name == "script" && !is_script_type(tag_type)
                    || name == "style"
                        && !tag_type.is_empty()
                        && !tag_type.eq_ignore_ascii_case("text/css")
                {
                    continue;
                }
                if name == "script" && attr(tag, "src").is_some() {
                    let classic = uncertain_ancestors.is_empty()
                        && !duplicate
                        && !generated
                        && !tag.self_closing
                        && !tag_type.eq_ignore_ascii_case("module")
                        && !tag_type.contains(';')
                        && attr(tag, "nomodule").is_none()
                        && (attr(tag, "type").is_some()
                            || attr(tag, "language").is_none_or(|(value, _)| value.is_empty()));
                    scan.external(
                        tag,
                        ("src", ExternalKind::Script, Rule::ExternalScript),
                        nonce,
                        classic,
                    );
                } else {
                    let end = tokens[index + 1..]
                        .iter()
                        .find_map(|token| match token {
                            Token::EndTag(end) if bytes(&end.name) == name => Some(end.span.start),
                            _ => None,
                        })
                        .unwrap_or(source.len());
                    let body = source.get(tag.span.end..end).unwrap_or_default();
                    if !body.trim().is_empty() {
                        let (kind, rule) = if name == "script" {
                            (InlineKind::ScriptElement, Rule::InlineScript)
                        } else {
                            (InlineKind::StyleElement, Rule::InlineStyle)
                        };
                        let leading_dynamic = TEMPLATE_MARKERS
                            .iter()
                            .any(|marker| body.trim_start().starts_with(marker));
                        scan.inline(
                            position,
                            rule,
                            InlineObservation {
                                kind,
                                text: None,
                                nonce,
                                has_nonce: attr(tag, "nonce").is_some(),
                                dynamic: leading_dynamic,
                            },
                        );
                        // Let the JS parser distinguish template literals from invalid script bodies.
                        if name == "script" && !generated && !tag.self_closing {
                            let module = tag_type.eq_ignore_ascii_case("module");
                            scan.script(body, tag.span.end, module, false);
                        }
                    }
                }
                continue;
            }
            match name {
                "img" => scan.external(
                    tag,
                    ("src", ExternalKind::Image, Rule::ImageUrl),
                    None,
                    false,
                ),
                "iframe"
                    if attr(tag, "srcdoc").is_none()
                        && !attr(tag, "src").is_some_and(|(value, _)| javascript_url(value)) =>
                {
                    scan.external(
                        tag,
                        ("src", ExternalKind::Frame, Rule::FrameUrl),
                        None,
                        false,
                    )
                }
                "link"
                    if attr(tag, "rel").is_some_and(|(relation, _)| {
                        relation
                            .split_ascii_whitespace()
                            .any(|relation| relation.eq_ignore_ascii_case("stylesheet"))
                    }) =>
                {
                    scan.external(
                        tag,
                        ("href", ExternalKind::Style, Rule::ExternalStylesheet),
                        nonce.filter(|_| !duplicate),
                        false,
                    )
                }
                _ => {}
            }
        }
    }
    scan.results.sort_by_key(|result| result.offset);
    scan.results
}

impl HtmlScan<'_, '_> {
    fn attributes(&mut self, tag: &StartTag<usize>, navigation: Option<&str>) {
        let element = bytes(&tag.name);
        for (name, value) in &tag.attributes {
            let name = bytes(name);
            let content = bytes(&value.value);
            if content.trim().is_empty() {
                continue;
            }
            let (kind, rule) = if is_event(element, name) {
                (InlineKind::ScriptAttribute, Rule::InlineEventHandler)
            } else if name == "style" {
                (InlineKind::StyleAttribute, Rule::StyleAttribute)
            } else if navigation == Some(name) && javascript_url(content) {
                (InlineKind::JavaScriptUrl, Rule::JavaScriptUrl)
            } else {
                continue;
            };
            let dynamic = is_dynamic(content);
            self.inline(
                value.span.start,
                rule,
                InlineObservation {
                    kind,
                    text: None,
                    nonce: None,
                    has_nonce: false,
                    dynamic,
                },
            );
            if rule == Rule::InlineEventHandler && !dynamic {
                if let Some(start) = handler_offset(self.source, value.span.start, content) {
                    self.script(content, start, false, true);
                }
            }
        }
    }

    fn script(&mut self, body: &str, offset: usize, module: bool, handler: bool) {
        let source_type = SourceType::script().with_module(module);
        if let Ok(mut observations) = inspect_script(
            body,
            source_type,
            self.policy,
            self.origin,
            self.adoption,
            handler,
        ) {
            for finding in &mut observations {
                finding.offset += offset;
            }
            self.results.extend(observations);
        }
    }

    fn inline(&mut self, offset: usize, rule: Rule, observation: InlineObservation<'_>) {
        let decision = evaluate_inline(self.policy, observation, |_, _, _| None);
        self.results.push(LocatedDecision {
            rule,
            offset,
            decision,
        });
    }

    fn external(
        &mut self,
        tag: &StartTag<usize>,
        (name, kind, rule): (&str, ExternalKind, Rule),
        nonce: Option<&str>,
        parser_inserted_classic: bool,
    ) {
        if self.adoption {
            return;
        }
        let Some((value, offset)) = attr(tag, name) else {
            return;
        };
        let literal = value.trim();
        if literal.is_empty() {
            return;
        }
        let raw = parse_url(literal);
        let original_attr = tag
            .attributes
            .get(name.as_bytes())
            .and_then(|value| self.source.get(value.span.start..value.span.end));
        let dynamic = is_dynamic(value)
            || value.contains(['&', '\\'])
            || original_attr.is_some_and(|text| text.contains('&'));
        let absolute_path = raw.as_ref().map(|url| {
            if url.path.starts_with('/') {
                url.path.to_owned()
            } else {
                format!("/{}", url.path)
            }
        });
        let resolved = raw
            .as_ref()
            .zip(absolute_path.as_deref())
            .and_then(|(url, path)| resolve_relative(url, self.origin, path));
        let observation = ExternalObservation {
            kind,
            literal,
            raw,
            resolved,
            nonce,
            has_nonce: matches!(kind, ExternalKind::Script | ExternalKind::Style)
                && attr(tag, "nonce").is_some(),
            has_integrity: attr(tag, "integrity").is_some(),
            base_may_differ: self.base_may_differ,
            dynamic,
            parser_inserted_classic,
        };
        let decision = evaluate_external(self.policy, self.origin, &observation);
        self.results.push(LocatedDecision {
            rule,
            offset,
            decision,
        });
    }
}

#[derive(Default)]
struct NavigationContext<'a> {
    forms: Vec<bool>,
    frameset_content: Vec<&'a str>,
}

impl<'a> NavigationContext<'a> {
    fn open(&mut self, tag: &'a StartTag<usize>) {
        let name = bytes(&tag.name);
        if name == "form" {
            self.forms.push(!is_dialog(tag, "method"));
        }
        if name == "frameset"
            || (!self.frameset_content.is_empty() && !tag.self_closing && !is_void(name))
        {
            self.frameset_content.push(name);
        }
    }

    fn close(&mut self, name: &str) {
        if name == "form" {
            self.forms.pop();
        }
        if self.frameset_content.last() == Some(&name) {
            self.frameset_content.pop();
        }
    }

    fn attribute(&self, tag: &StartTag<usize>) -> Option<&'static str> {
        match bytes(&tag.name) {
            "a" | "area" => Some("href"),
            "iframe" if attr(tag, "srcdoc").is_none() => Some("src"),
            "frame" if self.frameset_content.last() == Some(&"frameset") => Some("src"),
            "form" if !is_dialog(tag, "method") => Some("action"),
            "button" | "input" if is_submit_control(tag) && self.navigates(tag) => {
                Some("formaction")
            }
            _ => None,
        }
    }

    fn navigates(&self, tag: &StartTag<usize>) -> bool {
        if is_dialog(tag, "formmethod") {
            return false;
        }
        if let Some((owner, _)) = attr(tag, "form") {
            return !owner.trim().is_empty();
        }
        self.forms
            .last()
            .is_some_and(|navigates| *navigates || attr(tag, "formmethod").is_some())
    }
}

fn is_void(name: &str) -> bool {
    const VOID_ELEMENTS: &[&str] = &[
        "area", "base", "br", "col", "embed", "frame", "hr", "img", "input", "link", "meta",
        "param", "source", "track", "wbr",
    ];
    VOID_ELEMENTS.contains(&name)
}

fn is_dialog(tag: &StartTag<usize>, attribute: &str) -> bool {
    attr(tag, attribute).is_some_and(|(value, _)| value.eq_ignore_ascii_case("dialog"))
}

fn is_submit_control(tag: &StartTag<usize>) -> bool {
    let kind = attr(tag, "type").map_or("", |(value, _)| value);
    if kind.eq_ignore_ascii_case("submit") {
        return true;
    }
    if bytes(&tag.name) == "input" {
        return kind.eq_ignore_ascii_case("image");
    }
    !kind.eq_ignore_ascii_case("button")
        && !kind.eq_ignore_ascii_case("reset")
        && attr(tag, "command").is_none()
        && attr(tag, "commandfor").is_none()
}

fn handler_offset(source: &str, attribute_start: usize, decoded: &str) -> Option<usize> {
    let raw_value = source.get(attribute_start..)?.split_once('=')?.1;
    let raw_value = raw_value.trim_start_matches(|character: char| character.is_ascii_whitespace());
    let raw_value = raw_value.strip_prefix(['\'', '"']).unwrap_or(raw_value);
    // A decoded entity or a normalized line ending may change byte offsets.
    // Only map JavaScript positions when the full decoded value occurs verbatim.
    raw_value
        .starts_with(decoded)
        .then_some(source.len() - raw_value.len())
}

fn bytes(value: &[u8]) -> &str {
    std::str::from_utf8(value).unwrap_or_default()
}

fn attr<'tag>(tag: &'tag StartTag<usize>, name: &str) -> Option<(&'tag str, usize)> {
    tag.attributes
        .get(name.as_bytes())
        .map(|value| (bytes(&value.value), value.span.start))
}

fn is_event(element: &str, name: &str) -> bool {
    let contains =
        |list: &str, word: &str| list.split_ascii_whitespace().any(|entry| entry == word);
    if contains(include_str!("html-window-events.txt"), name) {
        return matches!(element, "body" | "frameset");
    }
    contains(include_str!("html-events.txt"), name)
        && contains(include_str!("html-elements.txt"), element)
}

fn javascript_url(value: &str) -> bool {
    value
        .trim_start_matches(|ch| ch <= ' ')
        .split_once(':')
        .is_some_and(|(scheme, _)| {
            scheme
                .bytes()
                .filter(|byte| !matches!(byte, b'\t' | b'\n' | b'\r'))
                .map(|byte| byte.to_ascii_lowercase())
                .eq(b"javascript".iter().copied())
        })
}

const TEMPLATE_MARKERS: [&str; 6] = ["{{", "{%", "<%", "<?", "${", "@php"];

fn is_dynamic(value: &str) -> bool {
    TEMPLATE_MARKERS.iter().any(|marker| value.contains(marker))
}

fn is_script_type(value: &str) -> bool {
    value.is_empty()
        || value.eq_ignore_ascii_case("module")
        || matches!(
            value
                .split(';')
                .next()
                .unwrap_or_default()
                .to_ascii_lowercase()
                .as_str(),
            "text/javascript"
                | "application/javascript"
                | "application/ecmascript"
                | "text/ecmascript"
                | "application/x-javascript"
                | "text/jscript"
                | "text/livescript"
                | "text/x-javascript"
        )
}
