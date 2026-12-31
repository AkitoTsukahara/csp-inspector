# CSP Inspector release notes

[0.1.6 · Release candidate / 配布候補](docs/releases/0.1.6.md)

# CSP Inspector 0.1.5

## 日本語

CSP Inspectorは、HTMLを静的に検査し、Content Security Policy（CSP）に抵触する可能性のあるコードをJetBrains IDE上で表示します。

- インラインのスクリプト、イベントハンドラ、スタイル、`javascript:` URLと、スクリプト・スタイルシート・画像・フレームの参照を検査します。
- HTMLファイルごとに最も近い `csp-inspector.json` を使用し、設定済みポリシーで拒否される箇所と、設定がない場合のCSP導入候補を区別します。
- プロジェクト全体、フォルダ、ファイルを一括検査できます。拡張子と除外パターンを指定でき、バックグラウンドで実行中の検査をキャンセルできます。
- 一覧から該当行へ移動でき、外部リソースを読み込まないHTMLレポートを保存できます。
- 診断は既定でIDEの表示言語に従います。英語・日本語を指定でき、未対応の言語では英語を使用します。

### インストールと互換性

Settings → Plugins → Install Plugin from Diskから `csp-inspector-0.1.5.zip` を選び、IDEの案内に従って再起動します。

対象ビルド範囲は261〜263です。PhpStorm 2026.3.2とIntelliJ IDEA 2026.3.2で、標準Inspect Code、一括スキャン、HTML保存を確認しました。Plugin Verifier 1.411ではIntelliJ IDEA 261・262が互換と判定され、両製品の263系でXMLエイリアス解決エラーが報告されています。 [互換性 Issue #12](https://github.com/AkitoTsukahara/csp-inspector/issues/12)

解析対象はHTMLです。動的な値など静的に判定できない箇所は、CSP違反と断定しません。ブラウザで実際に適用されるポリシーも確認してください。

## English

CSP Inspector checks HTML for potential Content Security Policy (CSP) conflicts in JetBrains IDEs.

- Checks inline scripts, event handlers and styles, `javascript:` URLs, and references to scripts, stylesheets, images and frames.
- Uses the nearest `csp-inspector.json` for each HTML file and distinguishes policy rejections from potential obstacles to adopting CSP when no policy is configured.
- Scans a project, folder or file in the background, with configurable extensions, exclusions and cancellation.
- Opens the relevant source line from the results and exports a self-contained HTML report.
- Follows the IDE language by default. English and Japanese can be selected explicitly. Unsupported languages fall back to English.

### Install and compatibility

In Settings → Plugins, choose Install Plugin from Disk, select `csp-inspector-0.1.5.zip`, and restart if prompted.

The declared build range is 261–263. Inspect Code, batch scanning and HTML export were tested in PhpStorm and IntelliJ IDEA 2026.3.2. Plugin Verifier 1.411 reports compatibility with IntelliJ IDEA 261 and 262 and an unresolved XML alias on both 263 IDEs. [Compatibility Issue #12](https://github.com/AkitoTsukahara/csp-inspector/issues/12)

The plugin analyzes HTML. It leaves cases such as dynamic values undetermined when static analysis cannot resolve them. Verify the deployed policy in a browser as part of CSP testing.
