use csp_cli::{SourcePosition, SourcePositions};

#[test]
fn maps_utf8_offsets_to_one_based_utf16_columns() {
    let text = "😀<script>\r\n📝x\rnext\n";
    let positions = SourcePositions::new(text);
    for (offset, line, column) in [
        (0, 1, 1),
        (4, 1, 3),
        (12, 1, 11),
        (13, 1, 11),
        (14, 2, 1),
        (18, 2, 3),
        (19, 2, 4),
        (20, 3, 1),
        (24, 3, 5),
        (25, 4, 1),
    ] {
        assert_eq!(
            positions.position(offset),
            Some(SourcePosition { line, column }),
            "{offset}"
        );
    }
    assert_eq!(positions.position(1), None);
    assert_eq!(positions.position(text.len() + 1), None);
}

#[test]
fn empty_document_has_a_first_position() {
    assert_eq!(
        SourcePositions::new("").position(0),
        Some(SourcePosition { line: 1, column: 1 })
    );
}
