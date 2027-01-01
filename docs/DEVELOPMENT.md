# 開発メモ

[ライブラリ・プラグインの配布手順](DISTRIBUTION.md)

## 方針

- CSP導入済みのプロジェクトで、違反の可能性を開発時に知らせる。
- 未導入の場合は厳格なCSP導入の障害候補として弱い警告を出す（実際の違反とは区別する）。
- 静的解析で判定できないものは UNKNOWN、既定で非表示。false positive を抑える。
- ポリシー判定はIDEから独立させる。ブラウザ上での挙動を保証しない。
- ローカル完結。コードやポリシーを外部サービスへ送らない。

## 構成

- `crates/csp-core` — IDEとCLIで共有するCSP判定。`fixtures/core/` の期待値でKotlinとの一致を検証する
- `crates/csp-jni` — JVMとRustコアの接続。`ide/nativecore` がロードとKotlinへの切り替えを担当する
- `crates/csp-cli` — [IDE非依存のCLI](NATIVE_CLI.md)。`fixtures/cli-parity/` でIDEと共通の入力を検証する

- `domain/policy`、`domain/evaluation` — ポリシー解析、フォールバック、インラインとURLの評価
- `application` — 設定探索、スキャンモデル、差分比較
- `adapter/report` — HTML・JSON・SARIFのレポート処理と前回のJSONレポートの読み込み
- `ide/extract`、`ide/inspection` — HTML、JavaScript／TypeScript、Bladeの抽出とエディタの検査
- `ide/config`、`ide/settings` — IDEでの設定ファイルの取得と個人設定
- `ide/scan`、`ide/ui` — 一括スキャンの実行と画面
- `src/test/kotlin/…/architecture` — 層の依存規則。サブパッケージのJUnitとIDE fixtureは各責務を検証する
- `examples/` — 手動検証用のHTMLと設定

設計移行の規則と公開済みの契約は [アーキテクチャ](ARCHITECTURE.md) を参照。

## 変更後の検証

1. 判定の変更は、依存の初回取得後に `cargo test --workspace --locked --offline` と `./gradlew --offline test buildPlugin` で確認する。CLIは `cargo build -p csp-cli --locked --offline` で作成する。
2. CLIとIDEの共通範囲は `scripts/test-native-cli-parity.py` で照合する。引数とヘッドレス起動手順は [CI](../.github/workflows/ci.yml) を参照。
3. 配布版は [Rustコアの同梱・署名手順](RUST_CORE.md#署名付き配布候補の作成) に従い、通常起動とKotlinフォールバックで結果を照合する。

## 受け入れ基準

- 許可されたインラインコードに違反警告を出さない。
- script-src-attr/elem、style-src-attr/elemの優先順位が正しい。
- ポリシーを取得できないときに現行ポリシー違反と断定しない。
- サポート外の動的条件は UNKNOWN とする。
- ソースコードや設定内容を外部へ送信しない。
- IDE標準Inspectionのため、プロジェクト全体の診断にも利用できることを検証する。

## リポジトリの取得とCI

Gitのオブジェクト形式はSHA-256。新しいディレクトリに取得する場合は、SHA-256に対応したGitを使う。 [git initの仕様](https://git-scm.com/docs/git-init#Documentation/git-init.txt---object-formatltformatgt)

```sh
git init --object-format=sha256 csp-inspector
git -C csp-inspector remote add origin https://github.com/AkitoTsukahara/csp-inspector.git
git -C csp-inspector fetch origin main
git -C csp-inspector switch --track -c main origin/main
git -C csp-inspector rev-parse --show-object-format
```

CIはPRの先端コミットと `main` へのpushを検証する。作業ブランチを単独で検証する場合は **Build and test** を手動実行してブランチを指定する。LinuxでGradleテスト、配布ZIP、ヘッドレススキャンを確認し、macOSでは実機インストールを伴わないインストーラーの自己テストを実行する。利用するActionsは配布元リポジトリの完全なコミットIDに固定し、更新時は差分とCIの結果を確認する。 [GitHub Actionsの固定方法](https://docs.github.com/en/actions/reference/security/secure-use#using-third-party-actions)

## Bladeのfixture

通常の `./gradlew test` では、Blade未導入時の一括スキャンとHTMLの回帰を確認する。Bladeを有効にしたIDE fixtureでは、同じHTML Inspectionを使うエディタと一括スキャンの行・列・診断文、許可・拒否・判定不能、除外、HTML・JSON・SARIF出力を確認する。

IntelliJ IDEA 2026.1 SDKに対応するJetBrains提供の [PHP 261.22158.182](https://plugins.jetbrains.com/plugin/6610-php/versions/stable/989361) と [Blade 261.22158.182](https://plugins.jetbrains.com/plugin/7569-blade/versions/stable/989369) を同じディレクトリに展開する。`php-impl/` と `blade/` を含むディレクトリを指定してテストを実行する。両プラグインはfixtureにだけ追加される。

```sh
./gradlew test --tests '*CspBladeInspectionTest' -PbladeFixturePlugins=/path/to/extracted-plugins
```

## ローカルプラグインの更新

macOS上のPhpStormへの検証版インストールは、対象IDEとは別のターミナルから`./scripts/install-local-plugin.sh`を実行する。既定でテストとビルドを先に完了し、ZIPと対象IDEの互換性を確認してから、IDEの正常終了、既存プラグインのバックアップ、置換、再起動、ログによるロード確認を行う。`--dry-run`ではIDEを停止・変更しない。IntelliJ IDEAは`--ide idea`で選択できる。

スクリプトはJetBrainsの標準macOSプラグインディレクトリを使用し、`idea.plugins.path`が明示されていればそれを優先する。対象はプラグインID `dev.cspinspector`だけとし、他のプラグインやIDE設定は変更しない。

## 配布ZIPのライセンス

配布ZIPの `csp-inspector/licenses/` には、リポジトリの [MIT License](../LICENSE) と、同梱ライブラリの一覧・ライセンス文書が入る。依存ライブラリを更新した場合は、`buildPlugin` で生成したZIPの `lib/` と [第三者ライブラリの一覧](../licenses/THIRD_PARTY_NOTICES.md) を照合し、配布元のライセンスと表示要件を確認する。

`python3 scripts/verify-bundled-notices.py <配布ZIP>` は、ZIP内の一覧から `group:artifact` とバージョンを読み取り、本体と検索用JARを除いた `lib/` のファイル名と照合する。通常版と署名版のCIで実行する。ライセンス本文や表示要件の確認は別途必要。

## GitHub Pagesの案内サイト

英語は `site/index.html`、日本語は `site/ja/index.html` を編集する。両ページが同じCSSを使う。ローカルで見るにはリポジトリルートから `python3 -m http.server --bind 127.0.0.1 --directory site 8000` を実行し、`http://127.0.0.1:8000/` を開く。

[英語版](https://akitotsukahara.github.io/csp-inspector/)と[日本語版](https://akitotsukahara.github.io/csp-inspector/ja/)はGitHub Actions経由で公開する。リリース時には両ページのバージョン、配布ファイル、インストール・更新ガイドのリンクを確認する。既定ブランチから **Publish CSP Inspector site** を手動実行すると、`site/` だけが配布される。実行結果のURLで日英両ページと切り替えを確認する。 [GitHub Pagesの公開元設定](https://docs.github.com/en/pages/getting-started-with-github-pages/configuring-a-publishing-source-for-your-github-pages-site)

## プラグイン版と対応IDE

JetBrains Gradleプラグインの `patchPluginXml` が配布用の記述子を生成する。レポート用の設定も同じGradle値から生成し、更新一覧は配布ZIPの記述子から作る。 [JetBrainsのpatchPluginXml仕様](https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-tasks.html#patchPluginXml)

プラグインとRustクレートのリリース版は、ルートの `Cargo.toml` の `[workspace.package]` で定義する。版を更新したら `cargo generate-lockfile --offline` で `Cargo.lock` を同期する。対応IDEビルド範囲は `build.gradle.kts` で定義する。GradleはCargoの実行環境なしで版を読み取り、配布ZIPとレポートに反映する。

SDKと依存関係を取得済みの作業ディレクトリでは、`./gradlew --offline test buildPlugin` でキャッシュ済みの依存関係を使ってビルドできる。`./gradlew --offline -q printPluginMetadata` で定義値を表示する。CIのヘッドレススキャンでは、Gradle・配布ZIPから生成した更新一覧・SARIFの値を照合する。

## 配布版の更新リポジトリ

GitHub Releasesの各正式版に署名済みZIPと `updatePlugins.xml` を添付する。IDEには最新の正式版を指す固定URL `https://github.com/AkitoTsukahara/csp-inspector/releases/latest/download/updatePlugins.xml` を登録する。

1. JDK 21でテストとビルドを実行し、承認済みの配布ZIPを用意する。
2. Python 3.9以上でZIPから一覧を生成する。第2引数はZIPを置くHTTPSディレクトリのURL。プラグインID、バージョン、対応ビルドはZIP内の `plugin.xml` から取得する。

   ```sh
   python3 scripts/generate-plugin-repository.py csp-inspector-0.1.6.zip \
     https://github.com/AkitoTsukahara/csp-inspector/releases/download/v0.1.6/ > updatePlugins.xml
   ```

3. XMLのZIP名がリリース添付名と一致することを確認し、両方を下書きに添付する。公開後に固定URLから認証なしでXMLとその参照先のZIPを取得し、署名済みZIPと照合する。

更新の取得・適用はIDEが担う。公開時はリリース版のバージョンに対応するZIPを用いる。 [JetBrainsのカスタムリポジトリ仕様](https://plugins.jetbrains.com/docs/intellij/custom-plugin-repository.html)

PhpStorm PS-263.9005.83とIntelliJ IDEA IU-263.9005.84の検証用プロファイルで、ローカルのHTTPSリポジトリから0.1.5を0.1.6-SNAPSHOTに更新した。264系専用の検証版は更新候補に入らなかった。IDE標準の自動更新サービスが互換ZIPを取得し、再起動時に同じプラグインIDで新版を読み込んだ。診断言語（PhpStormは日本語、IntelliJ IDEAは英語）と導入候補の強調を引き継いだ。 [Issue #19](https://github.com/AkitoTsukahara/csp-inspector/issues/19)

## Plugin Verifier 1.411での互換性検証

2027年1月1日、Marketplaceに提出した署名済みv0.1.6は、PhpStorm 2026.3.2、IntelliJ IDEA 2026.3.2・2026.2.7・2026.1.5.3の4件すべてで「Compatible」と判定された。[対象ZIPとMarketplaceの検証結果](https://github.com/AkitoTsukahara/csp-inspector/issues/12#issuecomment-8276032195)。掲載の承認は別途審査される。

ローカルでのv0.1.6の署名済み配布候補（#161 取り込み後）の検証では、IU 261・262が互換、PS・IU 263は各1件のXML依存未解決と2件の互換性候補。終了コードは0でも263系を合格扱いにしない。 [対象ZIPと再検証結果](https://github.com/AkitoTsukahara/csp-inspector/issues/12#issuecomment-8245447849)

以下はv0.1.5-SNAPSHOTをJDK 21でオフライン検証した結果。実IDEの列は、インストール後に `examples/index.html` を検査した結果を示す。

| IDEビルド | Plugin Verifier 1.411 | 実IDE |
| --- | --- | --- |
| IntelliJ IDEA `IU-261.27258.209` | 互換 | CLIで指摘8件 |
| IntelliJ IDEA `IU-262.13339.17` | 互換 | 未実施 |
| IntelliJ IDEA `IU-263.9005.84` | XMLエイリアス未解決。XML PSIクラス3件の参照を解決できず | CLIと画面で指摘8件。HTML保存成功 |
| PhpStorm `PS-263.9005.83` | XMLエイリアス未解決。XML PSIクラス3件の参照を解決できず | CLIと画面で指摘8件 |

263系では、XMLとHTMLの実装がIDE同梱の `com.intellij.xml` に移り、`com.intellij.modules.xml` は引き続き利用できるエイリアスになった。両SDKでエイリアスの宣言とXML PSIのJARを確認した。 [JetBrainsの2026.3 API変更一覧](https://plugins.jetbrains.com/docs/intellij/api-changes-list-2026.html)

Verifier 1.411はIDE内蔵の `intellij.spellchecker.xml` がそのXMLエイリアスを参照する際、インラインコンテンツモジュールの依存型 `InlineDeclaredModuleV2Dependency.Plugin` をプラグインIDだけで検索する。同じエイリアスをモジュールとして検索すると、両SDKで `com.intellij.xml` に解決した。 [Verifier 1.411の同梱依存リゾルバー](https://github.com/JetBrains/intellij-plugin-verifier/blob/1.411/intellij-plugin-verifier/verifier-intellij/src/main/java/com/jetbrains/pluginverifier/dependencies/resolution/BundledPluginDependencyFinder.kt#L22-L40)

Verifierの依存グラフは、先に記録した未解決の理由を同じ依存IDに再利用する。実行コードのない最小ZIPでも、`com.intellij.modules.platform` だけの宣言でスペルチェッカー由来の失敗が依存ツリーに現れ、`com.intellij.modules.xml` を必須依存に追加すると、その失敗がトップレベルの必須依存として報告された。両方の263系SDKで再現した。 [Verifier 1.411の依存グラフ](https://github.com/JetBrains/intellij-plugin-verifier/blob/1.411/intellij-plugin-verifier/verifier-intellij/src/main/java/com/jetbrains/pluginverifier/dependencies/DependenciesGraphBuilder.kt#L98-L129)

最小ZIPで必須依存を `com.intellij.xml` にすると、263系の両製品では互換になり、IDEA 261/262ではその依存が見つからなかった。製品の `plugin.xml` はJetBrainsが案内するエイリアスを維持する。263系はVerifierの修正版が利用できるようになった時点で再検証する。 [Issue #12](https://github.com/AkitoTsukahara/csp-inspector/issues/12)

## リリース候補の確認

1. 対象コミットを記録し、JDK 21で `./gradlew clean test buildPlugin` を実行する。上記の署名手順で作成した配布ZIP内のプラグインID `dev.cspinspector`、バージョン、対象IDEのbuild範囲を照合し、ZIPのSHA-256を記録する。
2. 同じZIPをPhpStormとIntelliJ IDEAにインストールする。再起動後のロード、サンプルの8件検出、ソースへの移動、HTML保存、実行中のキャンセルを確認する。HTMLの相対パスと外部リソース参照の有無を確認する。 [Issue #4](https://github.com/AkitoTsukahara/csp-inspector/issues/4) [Issue #10](https://github.com/AkitoTsukahara/csp-inspector/issues/10)
3. Plugin Verifierのバージョン、対象IDEビルド、判定結果を記録する。263系のXMLエイリアスは修正版で再検証する。 [Issue #12](https://github.com/AkitoTsukahara/csp-inspector/issues/12)
4. GitHub Releasesの下書きで日英のリリースノート、署名済みZIP、公開証明書、`SHA256SUMS` を照合する。タグ作成と正式公開は承認を得てから行う。 [公開準備 Issue #2](https://github.com/AkitoTsukahara/csp-inspector/issues/2)

タスクの最新の優先順位・受け入れ条件は [開発ロードマップ](ROADMAP.md) を参照。
