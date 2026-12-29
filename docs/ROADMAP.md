# CSP Inspector — 開発ロードマップ

v0.1.5-SNAPSHOTで一括スキャンとHTMLレポートを追加し、PhpStorm 2026.3.2で動作を確認した。GitHub ActionsでテストとZIPビルドが成功している。Plugin Verifier 1.411ではIU 261/262は互換と判定された。263系のXMLエイリアス解決エラーは [Issue #12](https://github.com/AkitoTsukahara/csp-inspector/issues/12) で追跡する。再現結果は [開発メモ](DEVELOPMENT.md#plugin-verifier-1411での互換性検証) を参照。
以下は開発中の作業。バージョン・期限は確約しない。

残りの機能実装に先立ち、4層へのリファクタリングを進める。進行順と受け入れ条件は [設計移行 #75](https://github.com/AkitoTsukahara/csp-inspector/issues/75) と [アーキテクチャ](ARCHITECTURE.md) を参照。

v0.1.5はHTML版の限定配布候補。初回一般公開までにJavaScript／TypeScriptとBladeの検査、利用者向けの自動更新、CSPポリシー診断、JSON／SARIF出力、スキャン結果の差分比較をそろえる。 [Issue #2](https://github.com/AkitoTsukahara/csp-inspector/issues/2)

## Milestone 1 — HTML版を実用検証する（最優先）

### 0. 開発者向けのローカルビルド・更新自動化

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

- [x] 設定保存後にエディタを再検査し、次の一括スキャンで保存済みの設定を使うことをPhpStormで確認する。
- [ ] 設定自体の問題を理解できる診断を用意する。
- [ ] 許可対象、UNKNOWN、除外、設定なしの扱いを回帰テストで担保する。
- [ ] CSP仕様の準拠範囲と未対応事項を文書化し、誤検知事例を優先的に修正する。

### 3a. 診断の視認性・言語選択（Issue #9）

- [ ] SettingsからEnglish/日本語切替と導入候補の強調設定を変更し、検査結果が更新されることを実機で検証する。

### 3b. 一括スキャンとレポート出力（Issue #10）

- [x] Inspectionと検出・判定・設定探索を共有し、対象範囲と保存先を指定できるCSP専用スキャンを実装する。
- [x] [レポート仕様](SCAN_REPORT.md)に沿って、PhpStormの画面で範囲指定、キャンセル、ソースへの移動、HTML保存を確認する。 [Issue #10](https://github.com/AkitoTsukahara/csp-inspector/issues/10)

## Milestone 2 — JavaScript／TypeScriptの検査と利用者向け自動更新

### 4. JavaScript／TypeScriptの検出

- [x] eval、Function、文字列のタイマー等の構文とCSPディレクティブの関係を一次資料で確認する。
- [x] `.js` と `.ts` を対象に、静的に判定できる動的コード評価をエディタと一括スキャンで検査する。判定を共有し、HTMLレポートに収録する。
- [x] シャドーイングや判定不能のケースをテストする。言語機能がないIDEでもHTML検査を利用できるようにする。
- [x] テストと対応IDEの検証結果を記録する。
- [x] ブラウザー標準の `fetch` に渡される静的な通信先を `connect-src` で検査する。 [Issue #25](https://github.com/AkitoTsukahara/csp-inspector/issues/25)
- [ ] CSS関連の追加検査は別タスクとして検討する。

対象範囲と受け入れ条件は [Issue #5](https://github.com/AkitoTsukahara/csp-inspector/issues/5) を参照。

### 5. 配布版のプラグイン更新

- [x] 限定配布向けのHTTPSカスタムプラグインリポジトリを用意できるようにする。実際の配信先は公開準備で決定する。 [Issue #2](https://github.com/AkitoTsukahara/csp-inspector/issues/2)
- [x] PhpStormとIntelliJ IDEAで、標準のプラグイン更新が次の版を検出し、既存の設定を引き継ぐことを確認する。 [Issue #19](https://github.com/AkitoTsukahara/csp-inspector/issues/19)

## Milestone 3 — Bladeとスキャン結果の活用

- [x] Bladeテンプレートの静的部分をエディタと一括スキャンで検査し、レポートに含める。必要な言語機能があるIDEで有効にする。 [Issue #1](https://github.com/AkitoTsukahara/csp-inspector/issues/1)
- [x] CSPポリシー自体を診断し、該当ディレクティブと確認すべき点を表示する。 [Issue #20](https://github.com/AkitoTsukahara/csp-inspector/issues/20)
- [x] 共通のスキャン結果をJSON／SARIFで出力し、CIや他ツールでの利用に対応する。 [Issue #21](https://github.com/AkitoTsukahara/csp-inspector/issues/21)
- [x] スキャン結果を比較し、新規・解消・継続の指摘と、検査条件の違いを表示する。 [Issue #22](https://github.com/AkitoTsukahara/csp-inspector/issues/22)

## Milestone 4 — 初回一般公開の準備

- [ ] 実案件の試用で使い勝手、パフォーマンス、誤検知を評価し、配布・更新・検査・レポートの一連の操作を両IDEで確認する。
- [ ] README、サンプル、対応ファイル、既知の制約と不具合報告方法を整備する。
- [ ] OSSライセンス、作者・配布名、リリース方法を決め、ユーザーと合意する。
- [ ] 公開範囲と更新元を合意し、一般公開するリリースを作成する。 [Issue #2](https://github.com/AkitoTsukahara/csp-inspector/issues/2)

## 運用方針（提案）

- 個々のIssueに目的・受け入れ条件・検証結果を記載する。
- 初期登録以降は小さい作業ブランチとPRを基本とする。
- 実機が必要なタスクはユーザーと協力して進める。
- 収益化は当面のロードマップに含めない。
