# CSP Inspector libraries · ライブラリを使う

[Main project](../README.md) · [日本語](../README.ja.md) · [Distribution tracking](https://github.com/AkitoTsukahara/csp-inspector/issues/173)

Use the [IDE](USER_GUIDE.md) or [CLI](NATIVE_CLI.md) to scan files. To integrate policy decisions in your own tool, supply **one policy and one observation** per check. Both libraries use the same Rust code. Neither discovers files, executes the inspected code, or sends the policy anywhere.

ファイルを検査する場合は[IDE](USER_GUIDE.ja.md)か[CLI](NATIVE_CLI.md)を使います。自作ツールからは、1件のポリシーと抽出済みの検査対象を渡してください。両ライブラリは同じRustコアを使ってローカルで判定します。

## Try the packages locally · 公開前の試し方

Registry publication is tracked in [#173](https://github.com/AkitoTsukahara/csp-inspector/issues/173). These steps use a local checkout of main. Rust 1.100+, Node.js 22+, npm and the TypeScript compiler are required for the full package check. The compiler is a test tool only.

配布先への登録状況は [#173](https://github.com/AkitoTsukahara/csp-inspector/issues/173) で確認できます。次の手順はmainのソースから配布物を作ります。TypeScriptは利用側の型検査にだけ必要です。

```sh
rustup target add wasm32-unknown-unknown
cargo fetch --locked
scripts/test-library-packages.sh
```

### Rust · [API and example](../crates/csp-core/README.md)

From a sibling Cargo project, use the following path dependency. 別のプロジェクトからローカルのコアを参照できます。

```toml
[dependencies]
csp-inspector-core = { path = "../csp-inspector/crates/csp-core" }
```

```rust
use csp_inspector_core::{evaluate_string_compilation, Policy, Verdict};

let policy = Policy::parse("script-src 'none'").unwrap();
let check = evaluate_string_compilation(&policy, false);
assert_eq!(check.verdict, Verdict::Blocked);
assert_eq!(check.directive, Some("script-src"));
```

### Node.js · [JavaScript & TypeScript](../packages/csp-inspector/README.md)

Install the tested archive in a sibling Node project. 生成したtgzを別のNode.jsプロジェクトに導入します。

```sh
npm install --offline ../csp-inspector/target/library-packages/akito_tsukahara-csp-inspector-0.1.6.tgz
```

```js
import { evaluateStringCompilation } from '@akito_tsukahara/csp-inspector'

const result = evaluateStringCompilation("script-src 'none'")
console.log(result.verdict, result.directive, result.reason)
// BLOCKED script-src STRING_EVALUATION_BLOCKED
```

| Result | Meaning | 読み方 |
| --- | --- | --- |
| ALLOWED | Allowed for this check | この検査の対象範囲では許可 |
| BLOCKED | Blocked by the applicable directive | 適用ディレクティブが拒否 |
| UNKNOWN | Inspect runtime facts | 実行時の情報を追加確認 |
| directive | Effective directive, absent when unrestricted | 適用されたディレクティブ。制約がなければ未設定 |
| reason | Machine-readable decision code | 判定理由を示すコード |
| range | Optional UTF-16 offsets, zero-based, end exclusive | 設定の指摘位置。UTF-16単位、先頭0、終端を含まない |

Check runtime behavior in a browser. The 0.1.x patch series preserves public signatures. Fixes may change results. [Feedback](../CONTRIBUTING.md)

実際の挙動はブラウザでも確認してください。0.1.xのパッチ更新では公開APIの互換性を維持します。誤判定の修正により検査結果が変わることがあります。
