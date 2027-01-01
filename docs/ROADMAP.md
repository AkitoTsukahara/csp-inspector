# CSP Inspector — 開発ロードマップ

## 0.1.6 公開後の作業

[日英リリースノート](releases/0.1.6.md) に検査範囲と既知の制約をまとめた。[GitHub Releases](https://github.com/AkitoTsukahara/csp-inspector/releases/tag/v0.1.6)で配布中。 [公開準備 #2](https://github.com/AkitoTsukahara/csp-inspector/issues/2)

- [ ] [Marketplaceの審査結果と掲載後の確認](MARKETPLACE.md) · [#41](https://github.com/AkitoTsukahara/csp-inspector/issues/41)
- [x] [Rustコア0.1.6](https://crates.io/crates/csp-inspector-core/0.1.6)を公開し、レジストリからの導入と[APIドキュメント](https://docs.rs/csp-inspector-core/0.1.6/csp_inspector_core/)を確認。
- [x] [Node.js版0.1.6](https://www.npmjs.com/package/@akito_tsukahara/csp-inspector/v/0.1.6)を公開し、取得したパッケージの整合性とJavaScript・TypeScriptからの利用を確認。 · [#173](https://github.com/AkitoTsukahara/csp-inspector/issues/173)
- [x] [IDE側の4層化](ARCHITECTURE.md) と [Rustコアの共通化](RUST_CORE.md)。署名済みZIPに5環境分のJNIを同梱し、ロード失敗時はKotlinで検査する。
- [x] [CLI](NATIVE_CLI.md) でHTML・JavaScript・TypeScriptを検査し、共通ケースの判定・位置・SARIFをIDEと比較する。
- [ ] IntelliJ IDEA UltimateでBlade有効時の画面を確認する。 [#34](https://github.com/AkitoTsukahara/csp-inspector/issues/34)
- [ ] 公式Plugin VerifierのXML依存解決が修正されたら両IDEの263系を再検証する。 [検証記録](DEVELOPMENT.md#plugin-verifier-1411での互換性検証)

## Milestone 1 — HTML版を実用検証する

### 0. 開発者向けのローカルビルド・更新自動化

- [x] テスト、ビルド、ZIPメタデータ・IDE build互換性の確認を一つのコマンドにする。
- [x] PhpStorm/IntelliJ IDEAの選択、標準・カスタムプラグインディレクトリ、正常終了、バックアップ、失敗時復元、再起動後のログ確認に対応する。
- [x] PhpStorm 2026.3.2を対象とした`--dry-run`で、既存IDEを変更せず一連の検証が成功する。
- [x] v0.1.4-SNAPSHOTをPhpStorm 2026.3.2へインストールし、新しい起動ログでロードを確認する。
- [x] IntelliJ IDEAの隔離環境で `--no-restart` による自動インストールと復元を検証する。 [#11](https://github.com/AkitoTsukahara/csp-inspector/issues/11)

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
- [x] IntelliJ fixtureテストでHTML指摘を検証する。未確認部分は追加テストを書く。
- [ ] Plugin Verifierで対象バージョン・依存関係を検証する。IU 261/262は互換。263系は、エイリアス解決を修正したVerifierで再検証する。

### 3. 設定変更・誤検知への対応

- [x] 設定をHTMLの親ディレクトリからプロジェクトルートまで探索し、最も近い設定を適用する。コアの回帰テストを追加。
- [ ] 階層設定の実IDE検証。親/子の優先順位、除外、不正な子設定の診断を確認する。

- [x] 設定保存後にエディタを再検査し、次の一括スキャンで保存済みの設定を使うことをPhpStormで確認する。
- [x] 設定自体の問題を理解できる診断を用意する。
- [x] 許可対象、UNKNOWN、除外、設定なしの扱いを回帰テストで担保する。
- [ ] CSP仕様の準拠範囲と未対応事項を文書化し、誤検知事例を優先的に修正する。

### 3a. 診断の視認性・言語選択（Issue #9）

- [x] SettingsからEnglish/日本語切替と導入候補の強調設定を変更し、検査結果が更新されることを実機で検証する。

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
- [x] README、サンプル、対応ファイル、既知の制約と不具合報告方法を整備する。
- [x] CSP Inspector本体は[MIT](../LICENSE)、著作権表記は `Copyright (c) 2026 AkitoTsukahara`、初回配布先はGitHub Releasesとする。
- [ ] 公開範囲と更新元を合意し、一般公開するリリースを作成する。 [Issue #2](https://github.com/AkitoTsukahara/csp-inspector/issues/2)

## 運用方針（提案）

- 個々のIssueに目的・受け入れ条件・検証結果を記載する。
- 初期登録以降は小さい作業ブランチとPRを基本とする。
- 実機が必要なタスクはユーザーと協力して進める。
- 収益化は当面のロードマップに含めない。
