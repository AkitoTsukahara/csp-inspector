use csp_core::{evaluate_string_compilation, Policy, PolicyParseError};

#[test]
fn string_compilation_matches_shared_contract() {
    let cases = include_str!("../../../fixtures/core/string-compilation.tsv");
    for line in cases.lines().skip(1) {
        let fields: Vec<_> = line.split('\t').collect();
        let [name, input, dynamic, directive, verdict, reason] = fields.as_slice() else {
            panic!("invalid string compilation fixture");
        };
        let policy = Policy::parse(input).expect("valid fixture policy");
        let decision = evaluate_string_compilation(&policy, dynamic.parse().unwrap());
        assert_eq!(decision.directive.unwrap_or("-"), *directive, "{name}");
        assert_eq!(decision.verdict.code(), *verdict, "{name}");
        assert_eq!(decision.reason.code(), *reason, "{name}");
    }
}

#[test]
fn policy_keeps_occurrences_and_first_directive_with_utf16_positions() {
    let policy = Policy::parse("default-src 😀;  SCRIPT-SRC   'none' ; script-src *").unwrap();
    assert_eq!(
        policy.directive("script-src").unwrap().sources(),
        ["'none'"]
    );
    let locations = policy.locations();
    assert_eq!(locations.len(), 3);
    assert_eq!(
        locations[0].source_ranges.as_slice(),
        std::slice::from_ref(&(12..14))
    );
    assert_eq!(locations[1].name_range, 17..27);
    assert_eq!(
        locations[1].source_ranges.as_slice(),
        std::slice::from_ref(&(30..36))
    );
    assert_eq!(locations[2].name, "script-src");
}

#[test]
fn invalid_policies_have_fixed_errors() {
    for (input, error) in [
        (" ; \t ", PolicyParseError::Empty),
        (
            "default-src 'self', script-src 'none'",
            PolicyParseError::PolicyList,
        ),
        ("default-src \0", PolicyParseError::NullCharacter),
        ("1-default-src *", PolicyParseError::InvalidDirectiveName),
    ] {
        assert_eq!(Policy::parse(input), Err(error));
    }
}

#[test]
fn policy_review_matches_shared_contract() {
    use csp_core::{inspect_policy, PolicyFindingKind};
    let cases = include_str!("../../../fixtures/core/policy-review.tsv");
    for line in cases.lines().skip(1) {
        let fields: Vec<_> = line.split('\t').collect();
        let [name, input, findings] = fields.as_slice() else {
            panic!("invalid policy review fixture");
        };
        let policy = Policy::parse(input).expect("valid fixture policy");
        let output: Vec<_> = inspect_policy(&policy)
            .iter()
            .map(|item| {
                let kind = match item.kind {
                    PolicyFindingKind::Configuration => "CONFIGURATION",
                    PolicyFindingKind::Review => "REVIEW",
                    PolicyFindingKind::Unknown => "UNKNOWN",
                };
                format!("{}:{kind}:{}", item.rule.id(), item.directive)
            })
            .collect();
        let output = if output.is_empty() {
            "-".to_string()
        } else {
            output.join(",")
        };
        assert_eq!(output, *findings, "{name}");
    }
}
