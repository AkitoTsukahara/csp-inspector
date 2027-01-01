# CSP Inspector for Node.js

Evaluate one Content Security Policy at a time using the same Rust core as CSP Inspector.
Node.js 22 or later, ESM, JavaScript and TypeScript. The package includes its WebAssembly
module and type declarations. No post-install downloads or network access during evaluation.

```sh
npm install @akito_tsukahara/csp-inspector
```

```js
import { evaluateExternal, evaluateInline, evaluateStringCompilation, inspectPolicy }
  from '@akito_tsukahara/csp-inspector'

const policy = "default-src 'self'; script-src 'none'"
const result = evaluateStringCompilation(policy)
console.log(result.verdict, result.directive) // BLOCKED script-src

evaluateInline(policy, { kind: 'SCRIPT_ATTRIBUTE', text: 'save()' })
evaluateExternal(policy, { kind: 'IMAGE', literal: '/logo.svg', origin: 'https://example.test' })
inspectPolicy(policy) // Review configuration separately from code observations
```

Provide observations extracted by your tool. For file discovery and code scanning use
the [plugin or CLI](https://github.com/AkitoTsukahara/csp-inspector).
Supply exact rendered text when available. Omit unavailable text, set `hasNonce` for
an unresolved nonce and `dynamic` for dynamic input. Use `baseMayDiffer` when the
document base is uncertain. Set `parserInsertedClassic` only for a known parser-inserted
classic script. Provide an HTTP(S) origin without a path. CONNECT expects an absolute URL.

- Decisions have a `verdict` (ALLOWED, BLOCKED or UNKNOWN), effective `directive`
  (null if unrestricted) and a machine-readable `reason` such as STRING_EVALUATION_BLOCKED.
  UNKNOWN needs more evidence. ALLOWED covers only this observation and supported checks.
- Policy findings contain a rule ID, kind, directive and nullable [start, end) range
  in zero-based UTF-16 units. Use `policy.slice(...range)` when a range exists.
- Invalid policy syntax, embedded NUL, malformed Unicode and invalid observation kinds
  throw TypeError. Limits are 65,536 UTF-16 units per policy and 1 MiB per encoded
  request including URL facts and digest fields. Oversized requests throw RangeError.

This is static analysis. Check actual browser behavior separately. Version 0.1.x
preserves the public API within patch releases. Findings can change with fixes. MIT.

## 日本語

Node.js 22以降で、1件のCSPと抽出済みの検査対象を渡します。ファイル探索やHTMLの解析は
[プラグインやCLI](https://akitotsukahara.github.io/csp-inspector/ja/)で行います。
`verdict` は許可・拒否・判定不能のいずれか、`directive` は適用したディレクティブ、
`reason` は判定理由のコードです。判定不能は追加確認が必要です。
設定の指摘位置はUTF-16単位で、先頭を0として終端を含みません。
