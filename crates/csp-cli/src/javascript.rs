use crate::{scan::LocatedDecision, web_url::parse_url};
use csp_core::{
    evaluate_external, evaluate_string_compilation, ExternalKind, ExternalObservation, Policy,
    Rule, UrlParts,
};
use oxc::{
    allocator::Allocator,
    ast::{
        ast::{Expression, IdentifierReference, TSType},
        AstKind,
    },
    parser::{ParseOptions, Parser},
    semantic::{Semantic, SemanticBuilder},
    span::SourceType,
    syntax::operator::BinaryOperator,
};

pub(crate) fn inspect_script(
    text: &str,
    source_type: SourceType,
    policy: &Policy<'_>,
    origin: Option<&UrlParts<'_>>,
    adoption: bool,
    is_handler: bool,
) -> Result<Vec<LocatedDecision>, ()> {
    let allocator = Allocator::default();
    let parsed = Parser::new(&allocator, text, source_type)
        .with_options(ParseOptions {
            allow_return_outside_function: is_handler,
            ..ParseOptions::default()
        })
        .parse();
    if !parsed.diagnostics.is_empty() {
        return Err(());
    }
    let result = SemanticBuilder::new()
        .with_build_nodes(true)
        .build(&parsed.program);
    let semantic = result.semantic;
    let mut findings = Vec::new();
    for node in semantic.nodes().iter() {
        let (callee, argument, construct) = match node.kind() {
            AstKind::CallExpression(call) => (&call.callee, call.arguments.first(), false),
            AstKind::NewExpression(call) => (&call.callee, call.arguments.first(), true),
            _ => continue,
        };
        let Some((name, offset)) = builtin_name(&semantic, callee) else {
            continue;
        };
        let rule = match name {
            "Function" => Rule::FunctionConstructor,
            "eval" if !construct => Rule::EvalCall,
            "setTimeout" | "setInterval" if !construct => Rule::StringTimer,
            "fetch" if !construct && !adoption => Rule::FetchUrl,
            _ => continue,
        };
        let decision = match rule {
            Rule::FunctionConstructor => evaluate_string_compilation(policy, false),
            Rule::FetchUrl => {
                let Some(argument) = argument else { continue };
                let url = argument.as_expression().and_then(|expression| {
                    match unparenthesize(expression) {
                        Expression::StringLiteral(value) => value.value.as_str(),
                        _ => None,
                    }
                });
                let literal = url
                    .unwrap_or_default()
                    .trim_matches(|character| character <= ' ');
                evaluate_external(
                    policy,
                    origin,
                    &ExternalObservation {
                        kind: ExternalKind::Connect,
                        literal,
                        raw: url.and_then(|_| parse_url(literal)),
                        resolved: None,
                        nonce: None,
                        has_nonce: false,
                        has_integrity: false,
                        base_may_differ: false,
                        dynamic: url.is_none(),
                        parser_inserted_classic: false,
                    },
                )
            }
            _ => {
                let Some(argument) = argument else { continue };
                let certainty = argument.as_expression().map_or(Some(false), |expression| {
                    string_argument(&semantic, unparenthesize(expression))
                });
                let Some(certain) = certainty else { continue };
                evaluate_string_compilation(policy, !certain)
            }
        };
        findings.push(LocatedDecision {
            rule,
            offset,
            decision,
        });
    }
    findings.sort_by_key(|finding| finding.offset);
    Ok(findings)
}

fn builtin_name<'a>(
    semantic: &Semantic<'a>,
    callee: &'a Expression<'a>,
) -> Option<(&'a str, usize)> {
    match callee {
        Expression::Identifier(identifier) if is_unbound(semantic, identifier) => {
            Some((identifier.name.as_str(), identifier.span.start as usize))
        }
        Expression::StaticMemberExpression(member) => {
            let Expression::Identifier(object) = &member.object else {
                return None;
            };
            if !matches!(object.name.as_str(), "globalThis" | "window" | "self")
                || !is_unbound(semantic, object)
            {
                return None;
            }
            Some((
                member.property.name.as_str(),
                member.property.span.start as usize,
            ))
        }
        _ => None,
    }
}

fn is_unbound(semantic: &Semantic<'_>, identifier: &IdentifierReference<'_>) -> bool {
    identifier
        .reference_id
        .get()
        .is_some_and(|id| semantic.scoping().get_reference(id).symbol_id().is_none())
}

fn string_argument(semantic: &Semantic<'_>, expression: &Expression<'_>) -> Option<bool> {
    if known_string(expression) {
        return Some(true);
    }
    match expression {
        Expression::NumericLiteral(_)
        | Expression::BooleanLiteral(_)
        | Expression::NullLiteral(_)
        | Expression::BigIntLiteral(_)
        | Expression::RegExpLiteral(_)
        | Expression::FunctionExpression(_)
        | Expression::ArrowFunctionExpression(_) => None,
        Expression::Identifier(identifier) => {
            let symbol = identifier
                .reference_id
                .get()
                .and_then(|id| semantic.scoping().get_reference(id).symbol_id());
            match symbol.map(|symbol| semantic.symbol_declaration(symbol).kind()) {
                Some(AstKind::Function(_)) => None,
                Some(AstKind::VariableDeclarator(declaration)) => Some(
                    declaration
                        .type_annotation
                        .as_ref()
                        .is_some_and(|annotation| {
                            matches!(annotation.type_annotation, TSType::TSStringKeyword(_))
                        }),
                ),
                Some(AstKind::FormalParameter(parameter)) => Some(
                    !parameter.optional
                        && parameter
                            .type_annotation
                            .as_ref()
                            .is_some_and(|annotation| {
                                matches!(annotation.type_annotation, TSType::TSStringKeyword(_))
                            }),
                ),
                _ => Some(false),
            }
        }
        _ => Some(false),
    }
}

fn known_string(expression: &Expression<'_>) -> bool {
    match unparenthesize(expression) {
        Expression::StringLiteral(_) | Expression::TemplateLiteral(_) => true,
        Expression::BinaryExpression(binary) => {
            binary.operator == BinaryOperator::Addition
                && (known_string(&binary.left) || known_string(&binary.right))
        }
        _ => false,
    }
}

fn unparenthesize<'a, 'ast>(mut expression: &'a Expression<'ast>) -> &'a Expression<'ast> {
    while let Expression::ParenthesizedExpression(parenthesized) = expression {
        expression = &parenthesized.expression;
    }
    expression
}
