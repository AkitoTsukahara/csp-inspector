use csp_inspector_core::{classify_finding, FindingDisposition, Rule, Verdict};

#[test]
fn rules_match_the_shared_id_registry() {
    let cases = include_str!("../../../fixtures/core/rule-ids.tsv");
    let expected: Vec<_> = cases
        .lines()
        .skip(1)
        .map(|line| line.split_once('\t').unwrap().1)
        .collect();
    assert_eq!(Rule::ALL.map(Rule::id).as_slice(), expected);
}

#[test]
fn classifications_match_shared_contract() {
    let cases = include_str!("../../../fixtures/core/finding-disposition.tsv");
    for line in cases.lines().skip(1) {
        let fields: Vec<_> = line.split('\t').collect();
        let [verdict, adoption, report_unknown, kind, hidden] = fields.as_slice() else {
            panic!("invalid finding fixture");
        };
        let verdict = match *verdict {
            "ALLOWED" => Verdict::Allowed,
            "BLOCKED" => Verdict::Blocked,
            "UNKNOWN" => Verdict::Unknown,
            _ => panic!("unknown fixture verdict"),
        };
        let expected = match *kind {
            "-" => None,
            "BLOCKED" => Some(FindingDisposition::Blocked),
            "ADOPTION" => Some(FindingDisposition::Adoption),
            "UNKNOWN" => Some(FindingDisposition::Unknown {
                hidden: hidden.parse().unwrap(),
            }),
            _ => panic!("unknown fixture disposition"),
        };
        assert_eq!(
            classify_finding(
                verdict,
                adoption.parse().unwrap(),
                report_unknown.parse().unwrap()
            ),
            expected
        );
    }
}
