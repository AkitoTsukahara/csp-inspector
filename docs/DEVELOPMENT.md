# 開発メモ（v0.1.1）

## 方針

- CSP導入済みのプロジェクトで、違反の可能性を開発時に知らせる。
- 未導入の場合は厳格なCSP導入の障害候補として弱い警告を出す（実際の違反とは区別する）。
- 静的解析で判定できないものは UNKNOWN、既定で非表示。false positive を抑える。
- ポリシー判定はIDEから独立させる。ブラウザ上での挙動を保証しない。
- ローカル完結。コードやポリシーを外部サービスへ送らない。

## 構成

- `core/Policy.kt` — CSP単一ポリシーの解析、フォールバック、インライン/URL評価
- `core/Config.kt` — 専用JSON設定ファイルの検証、除外パターン、基準ポリシー
- `ide/CspHtmlAnalysis.kt` — HTML PSIの抽出、CSPの設定探索。エディタと一括スキャンで共有
- `ide/CspHtmlInspection.kt` — エディタのIDE警告
- `ide/CspScan.kt`、`ide/CspScanAction.kt`、`ide/CspScanReport.kt` — 一括スキャン、対象と結果の画面、HTML出力
- `src/test/kotlin/…/core` — IDE不要のJUnitテスト
- `src/test/kotlin/…/ide` — JetBrains fixture統合テスト
- `examples/` — 手動検証用のHTMLと設定

## 次の作業（優先順）

1. PhpStorm 2026.3.2とIntelliJ IDEAでエディタ上のハイライト、Inspect Code、設定を変更した場合の挙動を検証する。
2. CSP3仕様・ブラウザテストとの比較を行い、URLマッチングやhash・nonce・strict-dynamicを段階的に拡張する。
3. 設定変更時の自動再解析とポリシー設定自体の診断を追加する。
4. TypeScript/JavaScript PSIで eval、Function、文字列タイマー、静的通信先の検出を追加する。
5. CSS関連の検査拡張を検討し、Bladeなどのテンプレート対応はオプションとして評価する。
6. WebStorm/PhpStormのバージョン別互換性確認、改善提案と誤警告抑制。
7. OSSライセンス、リポジトリ、MarketplaceのプラグインID等を確定し公開。

## 受け入れ基準

- 許可されたインラインコードに違反警告を出さない。
- script-src-attr/elem、style-src-attr/elemの優先順位が正しい。
- ポリシーを取得できないときに現行ポリシー違反と断定しない。
- サポート外の動的条件は UNKNOWN とする。
- ソースコードや設定内容を外部へ送信しない。
- IDE標準Inspectionのため、プロジェクト全体の診断にも利用できることを検証する。

## ローカルプラグインの更新

macOS上のPhpStormへの検証版インストールは、対象IDEとは別のターミナルから`./scripts/install-local-plugin.sh`を実行する。既定でテストとビルドを先に完了し、ZIPと対象IDEの互換性を確認してから、IDEの正常終了、既存プラグインのバックアップ、置換、再起動、ログによるロード確認を行う。`--dry-run`ではIDEを停止・変更しない。IntelliJ IDEAは`--ide idea`で選択できる。

スクリプトはJetBrainsの標準macOSプラグインディレクトリを使用し、`idea.plugins.path`が明示されていればそれを優先する。対象はプラグインID `dev.cspinspector`だけとし、他のプラグインやIDE設定は変更しない。

タスクの最新の優先順位・受け入れ条件は [開発ロードマップ](ROADMAP.md) を参照。
