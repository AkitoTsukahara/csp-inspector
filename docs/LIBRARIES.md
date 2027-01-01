# CSP Inspector libraries · ライブラリを使う

[Main project](../README.md) · [日本語](../README.ja.md) · [Distribution tracking](https://github.com/AkitoTsukahara/csp-inspector/issues/173)

Use the [IDE](USER_GUIDE.md) or [CLI](NATIVE_CLI.md) to scan files. To integrate policy decisions in your own tool, supply **one policy and one observation** per check. Both libraries use the same Rust code. Neither discovers files, executes the inspected code, or sends the policy anywhere.

ファイルを検査する場合は[IDE](USER_GUIDE.ja.md)か[CLI](NATIVE_CLI.md)を使います。自作ツールからは、1件のポリシーと抽出済みの検査対象を渡してください。両ライブラリは同じRustコアを使ってローカルで判定します。

## Rust · [crates.io](https://crates.io/crates/csp-inspector-core/0.1.6) · [API reference](https://docs.rs/csp-inspector-core/0.1.6/csp_inspector_core/)

In a Rust 1.100+ project, add the dependency and run the example as `src/main.rs`. The core has no external dependencies.

Rust 1.100以降のプロジェクトで次のコマンドを実行し、例を `src/main.rs` に保存して `cargo run` で試せます。コアに外部依存はありません。

```sh
cargo add csp-inspector-core@0.1.6
```

```rust
use csp_inspector_core::{evaluate_string_compilation, Policy, Verdict};

fn main() {
    let policy = Policy::parse("script-src 'none'").unwrap();
    let check = evaluate_string_compilation(&policy, false);
    assert_eq!(check.verdict, Verdict::Blocked);
    assert_eq!(check.directive, Some("script-src"));
    println!("{}", check.reason.code()); // STRING_EVALUATION_BLOCKED
}
```

## Node.js · [JavaScript & TypeScript](../packages/csp-inspector/README.md)

To try the npm candidate locally, build the archive from a clean checkout of main with Rust 1.100+, Node.js 22+, npm and the TypeScript compiler. The compiler is used only in the consumer test.

npm公開前のパッケージは、mainのソースから作成できます。Rust 1.100以降、Node.js 22以降、npm、利用側のテスト用にTypeScriptコンパイラを用意してください。

```sh
rustup target add wasm32-unknown-unknown
cargo fetch --locked
scripts/test-library-packages.sh
```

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

## Results · 結果の読み方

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
