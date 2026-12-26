# CSP Inspector — 開発検証版 v0.1.5

CSP導入済みのWebアプリケーションを対象に、開発中のHTMLからCSPに抵触する可能性のある箇所を検出するJetBrains IDE向けプラグインです。特定の言語・フレームワークには特化せず、Web開発全般を対象とします。無料OSSとしての公開を目指すプロトタイプですが、まだ公開していません。

## Macでプラグインを試す

1. **PhpStorm 2026.3.2（PS-263.9005.83）** を第一の検証対象にしています。IntelliJ IDEA 2026.1〜2026.3でも試せるように互換範囲を261〜263系に設定しています。
2. Settings → Plugins → 歯車 → Install Plugin from Disk を選択し、Gradleで `build/distributions/` に生成したプラグインZIP（または別途提供した検証用ZIP）を、展開せず指定する。開発用のGit bundleはインストールには使いません。
3. 必要に応じてIDEを再起動。
4. リポジトリのルート、または `examples/` ディレクトリをプロジェクトとして開く。
5. `examples/index.html`（examplesを直接開いた場合は `index.html`）を開き、警告・Inspectionsの「Security → Content Security Policy」を確認する。
6. `csp-inspector.json` の policy を変え、HTMLを再度開くか Code → Inspect Code で再検査する。

初期版についてはユーザーのPhpStormで警告表示を確認しました。v0.1.3の実IDEでの動作は未検証です。新しいバージョンはGradleで生成したZIPで確認してください。不具合があればZIPをアンインストールし、IDEバージョン、idea.log内の該当エラー、再現手順を確認してください（秘密情報は共有しないでください）。

## 開発用リポジトリの復元

Git bundleには前回のプロトタイプと今回の互換性対応の履歴が入っています。GitHubは不要です。ダウンロード先で次を実行します。

```sh
git clone csp-inspector-0.1.1.bundle csp-inspector
cd csp-inspector
git remote remove origin
git log --oneline
```

ここで削除する origin はローカルのbundleを指すリモート設定です。ファイルや履歴は削除されません。将来GitHubを使う場合は、空の非公開リポジトリを作成してから、そのURLを origin として追加できます。公開前にライセンスと作者表記を確認してください。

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

v0.1.1のGradleビルドはユーザーのMacで成功しました。v0.1.3はJDK 21で全46件（コア43件、IDE fixture 3件）のテストと`buildPlugin`に成功しました。Plugin Verifier 1.411ではIU 261/262は互換、IU 263およびローカルPhpStorm 263では`com.intellij.modules.xml`を解決できないという結果です。公式仕様上このエイリアスは有効で、実PhpStormではプラグインがロードされていますが、Verifierとの差異は未解決です。

### ローカルインストールの自動化（macOS）

対象IDE内のTerminalではなく、Terminal.appなど別のターミナルから次を実行します。

```sh
scripts/install-local-plugin.sh
```

テスト、`buildPlugin`、生成ZIPのプラグインID・バージョン・対応IDE build範囲の検証、既存CSP Inspectorのバックアップ、インストール、PhpStormの再起動、`idea.log`でのロード確認を一度に行います。PhpStormに未保存内容の確認画面が残って正常終了しない場合、プラグインファイルを変更する前に中止します。バックアップはGit管理外の`.local-plugin-backups/`に保存されます。復元する場合はIDEを終了し、現在のCSP Inspectorフォルダをプラグインディレクトリの外に移動し、表示されたバックアップフォルダを元の位置に戻してからIDEを起動します。

変更を加えずに確認するには`--dry-run`、IntelliJ IDEAを対象にするには`--ide idea`を指定します。標準外の構成には`--app PATH`または`--plugins-dir PATH`を利用できます。全オプションは`scripts/install-local-plugin.sh --help`で確認できます。

## 検証対象

| 対象 | 期待される結果（examples の設定使用時） |
|---|---|
| インラインscript | CSP001 |
| onclick | CSP002 |
| javascript: URL | CSP003 |
| インラインstyleブロック | CSP007 |
| style属性 | CSP008 |
| 許可されていない外部script | CSP009 |
| 許可されていない外部画像 | CSP011 |
| 許可されていないiframe | CSP013 |
| 同一オリジンのscript・CSS | 警告なし |
| application/jsonデータscript | 警告なし |

ユーザーはexamplesを独立したプロジェクトとして開き、PhpStormで8件のCSP警告を確認しました。v0.1.3でリポジトリルートを開いた場合も同じ結果になることが期待値です。CSPを取得できないプロジェクトでは厳格なCSP導入の障害候補のみを弱い警告として検出します。

v0.1.4-SNAPSHOTはPhpStorm 2026.3.2（PS-263.9005.83）への更新と再起動後のロードを確認済みです。隔離プロファイルでCLI検査を実行し、サンプル単独と親ディレクトリからの検査でどちらも8件、コピーした設定に `script-src-attr 'unsafe-inline'` を追加するとCSP002だけが消えて7件でした。CLIではプラグインの言語設定が未指定の状態で、IDEの英語・日本語にそれぞれ追従しました。

## 設定連動を確認する

最初の期待値はCSP Inspectorの指摘が8件です。サンプルの `policy` に `script-src-attr 'unsafe-inline';` を一時的に追記し、再検査するとCSP002のみ消えて7件になる想定です。確認後はサンプルの設定を戻してください。実際のサービスのCSPを変更する必要はありません。

HTMLファイルのあるディレクトリからプロジェクトルートまで設定ファイルを探索し、最も近い設定だけを適用します（親子の設定は合成しません）。設定ファイルの `exclude` はその設定のディレクトリからの相対パスです。vendor、node_modules、distはプロジェクト全体で既定除外です。リンク先の外部ディレクトリやシンボリックリンクは未検証です。

設定ファイルのキーの誤記・重複、型や値の不正がある場合は検査を止め、理由を警告します。ポリシーや設定値そのものは警告に含めません。

## 結果の読み方

- ALLOWED：設定された単一ポリシーと、対応する静的解析範囲内で許可
- BLOCKED：設定されたポリシーの対応範囲内では拒否
- UNKNOWN：動的な値、未対応のソース式、nonce/hash、strict-dynamic 等により判定できない

UNKNOWNはデフォルトでは表示しません。実行時のCSP動作やアプリケーション全体の安全性を保証するものではありません。

## 検証状況

- Kotlinによるコアのコンパイル：成功
- v0.1.3のコアJUnitテスト：43件成功（設定探索に関するテスト8件を追加）
- IntelliJ IDEA 2026.1 Build IU-261.22158.277の実SDKに対するプラグインコードのコンパイル：成功
- PhpStorm 2026.3.2 Build PS-263.9005.83 の実SDKでも同じソースのコンパイルに成功
- Gradleのビルド対象は互換範囲の下限であるIDEA 261
- 初期版で両IDEのランタイムとライブラリを使用したInspectionクラスの生成、短縮名の照合、サンプル設定の解析に成功
- v0.1.3の正式Gradleテスト（全46件）と`buildPlugin`：JDK 21で成功。
- Plugin Verifier 1.411：IU 261/262は互換。IU 263とローカルPhpStorm 263は`com.intellij.modules.xml`未解決として失敗。公式仕様と実ロード結果との差異を要調査。
- v0.1.1の実IDE：PhpStormで設定未検出時の5件の導入候補を確認。examplesを独立したプロジェクトとして開いた場合の設定済みポリシーの8件もユーザーが確認。v0.1.3の階層設定と設定UIは実IDE未確認。

## 次のステップ

1. PhpStorm 2026.3.2とIntelliJ IDEAでインストールと警告表示を確認。
2. Gradleによる正式ビルド・fixtureテストを成功させる。
3. 誤検知と判定不能を減らし、設定変更への追従、プロジェクト診断を検証。
4. JavaScript/TypeScriptのeval・Function等を検出し、対応IDEを追加検証する。
5. CSS関連やBladeなどのテンプレート対応を必要に応じて検討する。
6. OSSライセンス（MITを候補）と公開先を決める。

仕様の詳細と制約は `README.md`、`docs/DEVELOPMENT.md` を参照してください。

## 仕様・今後の開発

- [製品仕様](docs/SPEC.md)
- [ロードマップ・タスクの受け入れ条件](docs/ROADMAP.md)
- [エージェント共通の開発ルール](AGENTS.md)

## 診断の言語と表示

Settings → Tools → CSP Inspector で診断の言語を選択できます。既定ではIDEの表示言語に従い、未対応言語の場合は英語で表示します。English / 日本語の明示指定も可能です。「CSP導入候補を強調する」を有効にすると、設定未検出時の導入候補も通常の警告として表示します。設定済みCSPに対する違反とは区別し、UNKNOWNは弱い警告のままです。

v0.1.2以前は `examples/` を独立したプロジェクトとして開く必要がありました。v0.1.3では親のリポジトリを開いた場合も同じサンプル設定が選ばれ、警告8件を期待します。

Tools → CSP Inspector スキャンとレポートから、プロジェクト全体、ディレクトリ、ファイルを対象に一括検査できます。結果一覧からソースを開き、オフラインで読めるHTMLを保存できます。詳細は [一括スキャンとレポート](docs/SCAN_REPORT.md) を参照してください。
