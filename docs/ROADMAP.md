# CSP Inspector — 開発ロードマップ

v0.1.5-SNAPSHOTで一括スキャンとHTMLレポートを追加し、PhpStorm 2026.3.2で動作を確認した。GitHub ActionsでテストとZIPビルドが成功している。Plugin Verifier 1.411ではIU 261/262は互換と判定された。263系のXMLエイリアス解決エラーは [Issue #12](https://github.com/AkitoTsukahara/csp-inspector/issues/12) で追跡する。再現結果は [開発メモ](DEVELOPMENT.md#plugin-verifier-1411での互換性検証) を参照。
以下は開発中の作業。バージョン・期限は確約しない。

## Milestone 1 — HTML版を実用検証する（最優先）

### 0. ローカルビルド・インストール自動化

- [x] テスト、ビルド、ZIPメタデータ・IDE build互換性の確認を一つのコマンドにする。
- [x] PhpStorm/IntelliJ IDEAの選択、標準・カスタムプラグインディレクトリ、正常終了、バックアップ、失敗時復元、再起動後のログ確認に対応する。
- [x] PhpStorm 2026.3.2を対象とした`--dry-run`で、既存IDEを変更せず一連の検証が成功する。
- [x] v0.1.4-SNAPSHOTをPhpStorm 2026.3.2へインストールし、新しい起動ログでロードを確認する。
- [ ] IntelliJ IDEAの実機で自動インストールを検証する。

### 1. PhpStorm 2026.3.2とIntelliJ IDEAで動作確認

- [x] PhpStormとIntelliJ IDEAの2026.3.2で検証用ZIPのインストールと起動を確認する。
- [x] PhpStormで `examples/` を独立したプロジェクトとして開き、8件のCSP指摘を確認。
- [x] PhpStormのCLI検査で、親ディレクトリと `examples/` 単独の両方で8件となることを確認する。
- [x] コピーしたサンプル設定に `script-src-attr 'unsafe-inline'` を追加し、CLI検査でCSP002だけが消えて7件になることを確認する。
- [x] IntelliJ IDEAでも同じサンプルの8件検出、ソースへの移動、HTML保存を確認する。 [Issue #4](https://github.com/AkitoTsukahara/csp-inspector/issues/4)
- [x] 両IDEの標準Inspect Codeで、CSP Inspectionの有効時に8件、無効時に0件、再有効化後に8件となることを確認する。
- [x] IDE名、build番号、再現手順、確認結果と不具合を記録する。 [Issue #4](https://github.com/AkitoTsukahara/csp-inspector/issues/4)

### 2. Gradleビルド・自動テスト・互換性確認

- [x] JDK 21で `./gradlew test buildPlugin` が成功する。
- [x] GitHub Actionsでビルドとテストが再現可能になる。
- [ ] IntelliJ fixtureテストでHTML指摘を検証する。未確認部分は追加テストを書く。
- [ ] Plugin Verifierで対象バージョン・依存関係を検証する。IU 261/262は互換。263系は、エイリアス解決を修正したVerifierで再検証する。

### 3. 設定変更・誤検知への対応

- [x] 設定をHTMLの親ディレクトリからプロジェクトルートまで探索し、最も近い設定を適用する。コアの回帰テストを追加。
- [ ] 階層設定の実IDE検証。親/子の優先順位、除外、不正な子設定の診断を確認する。

- [ ] 設定編集後の検査更新を実IDEで確認し、必要なら自動再解析を実装する。
- [ ] 設定自体の問題を理解できる診断を用意する。
- [ ] 許可対象、UNKNOWN、除外、設定なしの扱いを回帰テストで担保する。
- [ ] CSP仕様の準拠範囲と未対応事項を文書化し、誤検知事例を優先的に修正する。

### 3a. 診断の視認性・言語選択（Issue #9）

- [ ] SettingsからEnglish/日本語切替と導入候補の強調設定を変更し、検査結果が更新されることを実機で検証する。

### 3b. 一括スキャンとレポート出力（Issue #10）

- [x] Inspectionと検出・判定・設定探索を共有し、対象範囲と保存先を指定できるCSP専用スキャンを実装する。
- [x] [レポート仕様](SCAN_REPORT.md)に沿って、PhpStormの画面で範囲指定、キャンセル、ソースへの移動、HTML保存を確認する。 [Issue #10](https://github.com/AkitoTsukahara/csp-inspector/issues/10)

## Milestone 2 — Web標準の解析範囲を広げる

### 4. JavaScript/TypeScriptの検出

- [ ] eval、Function、文字列のタイマー等の構文とCSPディレクティブの関係を一次資料で確認する。
- [ ] 静的なコードから高い確度で検出できる対象をJavaScript PSIで実装する。
- [ ] 対応外・シャドーイング等による誤検知を確認し、依存モジュールのないIDEでも起動できるようにする。
- [ ] テストと対応IDEの検証結果を記録する。
- [ ] 静的通信先（connect-src）やCSS関連の追加検査は別タスクとして検討する。

### 5. テンプレート・フレームワーク別の検出（オプション）

- [ ] ユーザー需要とIDEのPSI拡張点に応じて、個別の対応形式を選定する。Bladeは候補の一つであり、必須条件ではない。
- [ ] 対応を選んだ形式について、既存コア判定を再利用し、動的値を断定しない。
- [ ] 必要な依存プラグインがないIDEでも他の機能を利用できるようにする。
- [ ] 対応形式ごとにfixture・実IDE検証・対応範囲の説明を追加する。

## Milestone 3 — 公開準備

### 6. 公開品質・利用者向け情報

- [ ] 実案件での試用から使い勝手、パフォーマンス、誤検知を評価する。
- [ ] README、サンプル、対応ファイル、既知の制約と不具合報告方法を整備する。
- [ ] OSSライセンス、作者・配布名、リリース方法を決め、ユーザーと合意する。
- [ ] 公開範囲とMarketplace公開の可否を別途合意し、初期リリースを作成する。

## 運用方針（提案）

- 個々のIssueに目的・受け入れ条件・検証結果を記載する。
- 初期登録以降は小さい作業ブランチとPRを基本とする。
- 実機が必要なタスクはユーザーと協力して進める。
- 収益化は当面のロードマップに含めない。
