# CSP Inspector Core

Check a **single Content Security Policy** against observations supplied by your tool.
Runs locally with no runtime dependencies or network access. Requires Rust 1.100+.

```sh
cargo add csp-inspector-core
```

```rust
use csp_inspector_core::{evaluate_string_compilation, inspect_policy, Policy, Verdict};

let policy = Policy::parse("default-src 'self'; script-src 'none'").unwrap();
// The caller has identified a direct call with a known string argument.
let result = evaluate_string_compilation(&policy, false);
assert_eq!(result.verdict, Verdict::Blocked);
assert_eq!(result.directive, Some("script-src"));

for finding in inspect_policy(&policy) {
    println!("{} {}", finding.rule.id(), finding.directive);
}
```

Use `evaluate_inline` with rendered text and a local digest provider, or
`evaluate_external` with URL facts from your parser. Keep missing facts unknown.
`Unknown` indicates that more evidence is needed. `Allowed` only describes
this check within the supported model. Verify actual behavior in a browser.
Policy ranges count UTF-16 code units from zero, excluding the end.

The caller extracts observations and supplies one policy at a time. Use the
[plugin or CLI](https://github.com/AkitoTsukahara/csp-inspector) for file scanning.
The 0.1.x series preserves the public API within patch releases. New checks
may change findings. MIT licensed.

## 日本語

1件のCSPと、呼び出し元で抽出した検査対象を受け取ります。上の例では文字列を
実行する直接呼び出しを検査し、拒否の根拠となるディレクティブを確認できます。
判定不能は違反と区別してください。位置はUTF-16単位で、先頭は0、終端は含みません。
[利用ガイド](https://akitotsukahara.github.io/csp-inspector/ja/)
