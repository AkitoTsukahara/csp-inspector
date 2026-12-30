#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct SourcePosition {
    /// 1-based line number.
    pub line: usize,
    /// 1-based column in UTF-16 code units, matching the IDE and SARIF.
    pub column: usize,
}

pub struct SourcePositions<'source> {
    source: &'source str,
    line_starts: Vec<usize>,
}

impl<'source> SourcePositions<'source> {
    pub fn new(source: &'source str) -> Self {
        let bytes = source.as_bytes();
        let mut line_starts = vec![0];
        line_starts.extend(bytes.iter().enumerate().filter_map(|(offset, &byte)| {
            let line_end =
                byte == b'\n' || (byte == b'\r' && bytes.get(offset + 1) != Some(&b'\n'));
            line_end.then_some(offset + 1)
        }));
        Self {
            source,
            line_starts,
        }
    }

    /// Maps a byte boundary in the original UTF-8 text to its reporting position.
    /// Both bytes of CRLF refer to the preceding line's end.
    pub fn position(&self, offset: usize) -> Option<SourcePosition> {
        if !self.source.is_char_boundary(offset) {
            return None;
        }
        let line = self.line_starts.partition_point(|start| *start <= offset);
        let prefix = &self.source[self.line_starts[line - 1]..offset];
        let prefix = prefix.strip_suffix('\r').unwrap_or(prefix);
        Some(SourcePosition {
            line,
            column: prefix.encode_utf16().count() + 1,
        })
    }
}
