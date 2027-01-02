# CSP Inspector

CSPの導入や運用で、見直しが必要なコードを見つけるPhpStorm・IntelliJ IDEA向けプラグインです。編集中に診断を確認し、プロジェクトをまとめてスキャンして、修正前後の結果を比較できます。

**[ドキュメント（導入・設定・機能別ガイド）](https://akitotsukahara.github.io/csp-inspector/docs/ja/)** · [紹介サイト](https://akitotsukahara.github.io/csp-inspector/ja/) · [利用ガイド](docs/USER_GUIDE.ja.md) · [English](README.md) · [リリースノート](docs/releases/0.1.6.md)

| やりたいこと | 使い方 |
| --- | --- |
| 編集中に指摘を確認する | [署名済みプラグインを入手](https://github.com/AkitoTsukahara/csp-inspector/releases/tag/v0.1.6) · [最初の指摘を直す](https://akitotsukahara.github.io/csp-inspector/ja/first-scan/) |
| CIでスキャンする | [Rust CLIとSARIF出力](docs/NATIVE_CLI.md) |
| 自作ツールでCSPを判定する | [crates.io](https://crates.io/crates/csp-inspector-core/0.1.6) · [npm](https://www.npmjs.com/package/@akito_tsukahara/csp-inspector/v/0.1.6) · [Rust API](https://docs.rs/csp-inspector-core/0.1.6/csp_inspector_core/) · [Rust・Node.jsの組み込み例](docs/LIBRARIES.md) · [配布状況](https://github.com/AkitoTsukahara/csp-inspector/issues/173) |

[![PhpStormでCSPに抵触する可能性のあるコードを一覧表示し、行と列から該当箇所へ移動](docs/marketplace/scan-ja.png)](https://akitotsukahara.github.io/csp-inspector/ja/#screens)

## インストールして試す

1. [CSP Inspector 0.1.6](https://github.com/AkitoTsukahara/csp-inspector/releases/tag/v0.1.6) をダウンロードし、[ファイルの照合と証明書の登録](docs/USER_GUIDE.ja.md#インストールと更新)を済ませます。**Settings → Plugins → 歯車 → Install Plugin from Disk** でZIPを選び、案内があればIDEを再起動します。
2. [examples](examples/) をプロジェクトとして開き、`index.html` で **Security → Content Security Policy** の指摘を確認します。
3. **Tools → CSP Inspector スキャンとレポート** で一括スキャンします。結果からソースを開いたり、HTMLレポートを保存したりできます。[指摘を1件直して修正前後を比較する手順](docs/SCAN_REPORT.md#最初の指摘を修正する)もあります。

署名済みZIPは対応環境で[Rustコア](docs/RUST_CORE.md)を使い、読み込めなければKotlinで検査します。ソースからKotlin版を試す場合は、JDK 21で `./gradlew buildPlugin` を実行し、`build/distributions/` のZIPを選んでください。

対応範囲は261〜263系です。PhpStormとIntelliJ IDEAの2026.3.2で動作を確認しています。JavaScript・TypeScriptの検査にはIDEのJavaScript機能が必要です。不具合の報告には、IDE名とビルド番号、プラグインのバージョン、再現手順を添え、ログから機密情報を除いてください。

## Blade対応

IDEのBlade機能を有効にすると、`.blade.php` に書かれた静的なHTMLをエディタと一括スキャンで検査できます。レポートにも同じ結果が出ます。PhpStormにはBlade機能が付属します。IntelliJ IDEAではUltimateとJetBrainsのPHP・Bladeプラグインが必要です。Blade式やディレクティブで検査対象の値が変わる箇所は、最寄りの設定で `"reportUnknown": true` にすると判定不能として表示します。 [対応範囲](docs/SPEC.md#bladeテンプレート) [JetBrainsのPHP対応](https://www.jetbrains.com/help/idea/php-specific-guidelines.html)

## IDE標準のプラグイン更新

**Settings → Plugins → 歯車 → Manage Plugin Repositories** で **+** を押し、次のURLを一度登録してください。

`https://github.com/AkitoTsukahara/csp-inspector/releases/latest/download/updatePlugins.xml`

ZIPからインストールすると、IDEに更新元が未設定と表示されることがあります。**Installed → CSP Inspector → Additional Info → Updates from** で登録した更新元を選びます。

歯車メニューの **Update Plugins Automatically** を有効にすると、IDEが互換版をダウンロードし、次回の再起動時に適用します。すぐに確認する場合は、macOSのIDEメニューから **Check for Updates** を実行します。更新元に接続できない場合は **Settings → Plugins → 歯車 → Install Plugin from Disk** で、配布元が提供する新しい互換ZIPを選び、再起動してください。既存のプラグインに上書きで更新すると、診断言語と導入候補の強調設定が引き継がれます。

[JetBrains公式の更新手順](https://www.jetbrains.com/help/idea/managing-plugins.html#update-plugins) · [更新リポジトリの作り方](docs/DEVELOPMENT.md#配布版の更新リポジトリ)

## 開発環境の起動

JDK 21をインストールして、リポジトリのルートで以下を実行します。Gradle Wrapperを同梱しているので通常はGradleの手動インストールは不要です。

```sh
./gradlew test
./gradlew runIde
```

`runIde` は互換範囲の下限に合わせた IntelliJ IDEA 2026.1 を別インスタンスで起動します。PhpStormでの検証には上記のZIPを使用します。サンプルプロジェクトをそこで開くと検証できます。初回はGradle、SDK等のダウンロードが必要です。

```sh
./gradlew buildPlugin
./gradlew verifyPlugin
```

Plugin Verifier 1.411の結果と263系での原因は [開発メモ](docs/DEVELOPMENT.md#plugin-verifier-1411での互換性検証) に記録しています。

### ローカルインストールの自動化（macOS）

対象IDE内のTerminalではなく、Terminal.appなど別のターミナルから次を実行します。

```sh
scripts/install-local-plugin.sh
```

テスト、`buildPlugin`、生成ZIPのプラグインID・バージョン・対応IDE build範囲の検証、既存CSP Inspectorのバックアップ、インストール、PhpStormの再起動、`idea.log`でのロード確認を一度に行います。PhpStormに未保存内容の確認画面が残って正常終了しない場合、プラグインファイルを変更する前に中止します。バックアップはGit管理外の`.local-plugin-backups/`に保存されます。復元する場合はIDEを終了し、現在のCSP Inspectorフォルダをプラグインディレクトリの外に移動し、表示されたバックアップフォルダを元の位置に戻してからIDEを起動します。

変更を加えずに確認するには`--dry-run`、IntelliJ IDEAを対象にするには`--ide idea`を指定します。標準外の構成には`--app PATH`または`--plugins-dir PATH`を利用できます。全オプションは`scripts/install-local-plugin.sh --help`で確認できます。

最初に一件だけ試す場合は、[CSP002の修正と再スキャン](docs/SCAN_REPORT.md#最初の指摘を修正する)を参照してください。改善案をAIエージェントに依頼する場合は、[読み取り専用のテンプレート](site/ja/csp-review.md)を利用できます。

## 検証対象

0.1.6では、IDEのJavaScriptプラグインが有効な場合に `.js`、`.mjs`、`.cjs`、`.jsx`、`.ts`、`.tsx` を検査できます。組み込みの `eval`（CSP004）、`Function`（CSP005）、文字列を渡す `setTimeout`／`setInterval`（CSP006）の直接呼び出しを対象とし、`script-src`、なければ `default-src` を使用します。`self.setTimeout` のような呼び出しも、IDEがブラウザー標準の宣言に解決できた場合に検査します。エディタと一括スキャンで同じ判定を使い、スキャン結果はHTML、JSON、SARIFとして手元に保存できます。 [レポート仕様とローカルでの利用例](docs/SCAN_REPORT.md) [CSP Level 3の文字列コンパイル](https://www.w3.org/TR/CSP3/#can-compile-strings)

HTMLとBladeでは、JavaScript言語機能が有効な場合、インライン `<script>` と標準イベント属性内のJavaScriptもHTML Inspectionで検査します。エディタとレポートは元ファイルの行・列を示します。 [対応範囲](docs/SPEC.md#テンプレート内のjavascript)

組み込みの `Function` は引数の形にかかわらず検査します。`eval` とタイマーでは、文字列リテラル、タグなしテンプレートリテラル、文字列の連結、`string` 型を明示したTypeScriptの変数と必須引数を検査します。同名のローカル定義、関数を渡すタイマー、メンバー呼び出し、別名経由は対象外です。 [文字列コンパイルの対応範囲](docs/SPEC.md#文字列コンパイル)

CSP014は、IDEがブラウザー標準に解決した `fetch`（`window.fetch` など）の直接呼び出しを対象に、文字列リテラルで渡された絶対HTTP(S) URLを `connect-src`、未指定なら `default-src` で検査します。相対URLや動的な引数は判定不能として扱い、`reportUnknown` で表示できます。エディタ、一括スキャン、全レポート形式で判定を共有します。 [connect-srcの仕様](https://www.w3.org/TR/CSP3/#directive-connect-src) [対応範囲](docs/SPEC.md#fetch-の通信先)

外部リソースの検査では、最初のURLをCSPのホスト名、ワイルドカード、ポート、パスと照合します。末尾が `/` のパスはディレクトリ配下に適用されます。ブラウザーによって解釈が変わり得るパスは判定不能として扱います。 [CSPのパス照合](https://www.w3.org/TR/CSP3/#path-part-match)

| 対象 | 期待される結果（examples の設定使用時） |
|---|---|
| インラインscript | CSP001 |
| HTMLイベント属性（`onclick`、`onbeforetoggle` など） | CSP002 |
| リンク・フレーム・フォームの `javascript:` 遷移 | CSP003 |
| インラインstyleブロック | CSP007 |
| style属性 | CSP008 |
| 許可されていない外部script | CSP009 |
| 許可されていない外部画像 | CSP011 |
| 許可されていないiframe | CSP013 |
| 同一オリジンのscript・CSS | 警告なし |
| application/jsonデータscript | 警告なし |

v0.1.5-SNAPSHOTは、PhpStormの `examples/` スキャンとIntelliJ IDEAのサンプルプロジェクト全体のスキャンで、いずれも上の8件を検出しました。CSPを取得できないプロジェクトでは、厳格なCSP導入の障害候補を弱い警告として検出します。

## ポリシー自体を確認する

`csp-inspector.json` を開くと、**Content Security Policy: policy configuration** が不明なキー、重複キー、不正な値を該当箇所に表示します。設定が有効な場合は、CSPディレクティブの重複や見直し箇所も確認できます。表示言語はCSP Inspectorの設定に従います。 [診断ルール](docs/SPEC.md#ポリシー自体の診断)

## 設定連動を確認する

最初の期待値はCSP Inspectorの指摘が8件です。サンプルの `policy` に `script-src-attr 'unsafe-inline';` を一時的に追記し、再検査するとCSP002のみ消えて7件になります。IDEの外で設定ファイルを編集し、自動で取り込まれない場合は、File → Reload All from Diskで再読込します。確認後はサンプルの設定を戻してください。実際のサービスのCSPを変更する必要はありません。

HTMLファイルのあるディレクトリからプロジェクトルートまで設定ファイルを探索し、最も近い設定だけを適用します（親子の設定は合成しません）。設定ファイルの `exclude` はその設定のディレクトリからの相対パスです。一括スキャンは、プロジェクトルート内にあるIDEのコンテンツルートを対象にします。シンボリックリンクの挙動は検証待ちです。

`vendor`、`node_modules`、`dist` は既定で除外します。その中にプロジェクトで管理するファイルがある場合は、ルートの `csp-inspector.json` に `"includeDefaultExcluded": ["dist/maintained/**"]` のようにプロジェクト相対のglobを指定します。エディタと一括スキャンの両方に適用されます。明示的な除外と、IDEでプロジェクトのコンテンツから除外したディレクトリは引き続き対象外です。

設定ファイルのキーの誤記・重複、型や値の不正がある場合は検査を止め、理由を警告します。ポリシーや設定値そのものは警告に含めません。

## 結果の読み方

- ALLOWED：設定された単一ポリシーと、対応する静的解析範囲内で許可
- BLOCKED：設定されたポリシーの対応範囲内では拒否
- UNKNOWN：動的な値やnonce・ハッシュに必要な情報、モジュールの読み込み経路などが不足し、判定できない

`'strict-dynamic'` の下では、通常のHTMLに書かれた静的な外部クラシックスクリプトを、nonceや整合性メタデータによる許可がなく拒否と判断できる場合にCSP009で指摘します。 [判定条件](docs/SPEC.md#strict-dynamic-下の外部スクリプト)

UNKNOWNはデフォルトでは表示しません。実行時のCSP動作やアプリケーション全体の安全性を保証するものではありません。

## 検証状況

- PhpStorm `PS-263.9005.83` で8件の検出、日本語HTMLの保存、ソースへの移動、実行中のキャンセルを確認しました。 [Issue #10](https://github.com/AkitoTsukahara/csp-inspector/issues/10)
- IntelliJ IDEA `IU-263.9005.84` で8件の検出、英語HTMLの保存、ソースへの移動を確認しました。サンプルの設定を変えるとCSP002だけが消えて7件になりました。 [Issue #4](https://github.com/AkitoTsukahara/csp-inspector/issues/4)
- MarketplaceのPlugin Verifier 1.411はv0.1.6をPhpStorm 2026.3.2とIntelliJ IDEA 2026.3.2・2026.2.7・2026.1.5.3で互換と判定しました。ローカル検証では両製品の263系にXMLエイリアス解決エラーが残っています。 [Issue #12](https://github.com/AkitoTsukahara/csp-inspector/issues/12)

## 次のステップ

1. 修正版のPlugin Verifierが公開されたら、両製品の263系を再検証する。
2. IntelliJ IDEA Ultimateの画面でBladeの診断を確認する。 [Issue #34](https://github.com/AkitoTsukahara/csp-inspector/issues/34)

仕様の詳細と制約は `README.md`、`docs/DEVELOPMENT.md` を参照してください。

## ライセンス

CSP Inspectorは [MIT License](LICENSE) で提供されます。配布ZIPには [同梱する第三者コンポーネントのライセンス通知](licenses/THIRD_PARTY_NOTICES.md) も収録しています。

## 不具合の報告・改善提案

外部からのフィードバックは[Issue](https://github.com/AkitoTsukahara/csp-inspector/issues/new/choose)で受け付けています。PRを作成できるのは共同開発者のみです。[報告時のお願い](CONTRIBUTING.md)

**About** に表示されるIDEの製品名とビルド番号、CSP Inspectorのバージョン、表示されたルールID、再現手順と期待結果・実際の結果を記載してください。スキャンが遅い場合は、範囲、ファイル形式、おおよその件数と所要時間も添えてください。再現には小さな合成サンプルを使い、ログやレポートを添える場合は非公開のパス、URL、ポリシー値、nonceを除いてください。 [GitHub Issues](https://github.com/AkitoTsukahara/csp-inspector/issues)

## 仕様・今後の開発

- [製品仕様](docs/SPEC.md)
- [ロードマップ・タスクの受け入れ条件](docs/ROADMAP.md)
- [エージェント共通の開発ルール](AGENTS.md)

## 診断の言語と表示

Settings → Tools → CSP Inspector で診断の言語を選択できます。既定ではIDEの表示言語に従い、未対応言語の場合は英語で表示します。English / 日本語の明示指定も可能です。「CSP導入候補を強調する」を有効にすると、設定未検出時の導入候補も通常の警告として表示します。設定済みCSPに対する違反とは区別し、UNKNOWNは弱い警告のままです。

v0.1.2以前は `examples/` を独立したプロジェクトとして開く必要がありました。v0.1.3では親のリポジトリを開いた場合も同じサンプル設定が選ばれ、警告8件を期待します。

Tools → CSP Inspector スキャンとレポートから、プロジェクト全体、ディレクトリ、ファイルを対象に一括検査できます。結果一覧からソースを開き、HTML、JSON、SARIFをローカルに保存できます。詳細は [一括スキャンとレポート](docs/SCAN_REPORT.md) を参照してください。 CIでは[Rust製CLI](docs/NATIVE_CLI.md)でUTF-8のHTML・JavaScript・TypeScriptを検査できます。名前解決はファイル内で行います。Bladeやプロジェクト全体の型解決が必要な場合は、対応する言語機能を有効にしてIDEをヘッドレスで実行してください。どちらも最寄りの設定と受容済みの指摘を反映し、SARIFを保存できます。 [CIでのSARIF出力](docs/SCAN_REPORT.md#ciでsarifを生成する)

レビュー済みの指摘は、最寄りの `csp-inspector.json` の `acceptedFindings` に登録できます。エディタとレポートに受容済みと表示され、対象ファイルを編集すると再確認できるよう警告に戻ります。 [受容済みの指摘](docs/SCAN_REPORT.md#受容済みの指摘を記録する)

前回との違いを確認するには、一括スキャンの結果をJSONで保存し、次回の結果画面で **JSONと比較** を選びます。新規・解消・継続・比較不能の指摘、ファイル別とルール別の件数、スキャン条件の差を確認できます。 [差分比較の仕様](docs/SCAN_REPORT.md#差分比較)

## プライバシー・セキュリティ・サポート

[プライバシー方針](PRIVACY.md) · [セキュリティ報告](SECURITY.md) · [サポート方針](SUPPORT.md) · [コントリビューション](CONTRIBUTING.md) · [行動規範](CODE_OF_CONDUCT.md)
