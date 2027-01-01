use csp_inspector_core::{evaluate_external, ExternalKind, ExternalObservation, Policy, UrlParts};

#[test]
fn external_matches_shared_contract() {
    let cases = include_str!("../../../fixtures/core/external.tsv");
    for line in cases.lines().skip(1) {
        let fields: Vec<_> = line.split('\t').collect();
        let [name, input, kind, origin, literal, raw, resolved, flags, nonce, directive, verdict, reason] =
            fields.as_slice()
        else {
            panic!("invalid external fixture");
        };
        let flag = |value| flags.split(',').any(|flag| flag == value);
        let observation = ExternalObservation {
            kind: match *kind {
                "SCRIPT" => ExternalKind::Script,
                "STYLE" => ExternalKind::Style,
                "IMAGE" => ExternalKind::Image,
                "FRAME" => ExternalKind::Frame,
                "CONNECT" => ExternalKind::Connect,
                _ => panic!("unknown fixture kind"),
            },
            literal,
            raw: fixture_url(raw),
            resolved: fixture_url(resolved),
            nonce: optional(nonce),
            has_nonce: flag("nonce"),
            has_integrity: flag("integrity"),
            base_may_differ: flag("base"),
            dynamic: flag("dynamic"),
            parser_inserted_classic: flag("parser"),
        };
        let policy = Policy::parse(input).expect("valid fixture policy");
        let decision = evaluate_external(&policy, fixture_url(origin).as_ref(), &observation);
        assert_eq!(decision.directive.unwrap_or("-"), *directive, "{name}");
        assert_eq!(decision.verdict.code(), *verdict, "{name}");
        assert_eq!(decision.reason.code(), *reason, "{name}");
    }
}

fn optional(value: &str) -> Option<&str> {
    (value != "-").then_some(value)
}

fn fixture_url(value: &str) -> Option<UrlParts<'_>> {
    let fields: Vec<_> = optional(value)?.split('|').collect();
    let [scheme, host, port, path, flags] = fields.as_slice() else {
        panic!("invalid URL facts");
    };
    Some(UrlParts {
        scheme: optional(scheme),
        host: optional(host),
        port: optional(port).map(|port| port.parse().expect("valid fixture port")),
        path,
        has_authority: flags.contains('a'),
        has_user_info: flags.contains('u'),
    })
}
