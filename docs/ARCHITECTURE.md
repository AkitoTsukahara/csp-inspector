# CSP Inspectorの設計

Ports & Adaptersの依存方向を採用する。ドメインのCSP判定、アプリケーションの検査方針、入出力処理、IDE統合を分ける。以下の表はIDE側の構成を示す。[移行の追跡Issue #75](https://github.com/AkitoTsukahara/csp-inspector/issues/75)

| 層 | 責務 | 依存先 |
| --- | --- | --- |
| `domain` | CSPのパース・評価、ポリシー診断、ルールIDと理由コード | JDKとKotlin標準ライブラリ |
| `application` | 設定と探索、指摘の分類、スキャン結果とその比較、入出力の契約 | `domain`、標準ライブラリ |
| `adapter` | 設定JSON、レポート入出力、日英のResourceBundle | `application`、`domain`、Gson、標準ライブラリ |
| `ide` | 言語別のPSI抽出、Inspection、IDEのスキャン実行と画面、VFSと個人設定 | 内側の層、`adapter`、IntelliJ Platform SDK |

SDKの型は `ide` に、Gsonの型は `adapter` に置く。依存規則の検査は通常のGradleテストに含め、依存方向の例外一覧は設けない。

## IDEとCLIの共通判定

- `crates/csp-core` はIDEやファイルシステムに依存せず、ポリシーと観測値を受け取る。判定、適用ディレクティブ、理由コードとポリシー診断の契約は [Rustコアの設計](RUST_CORE.md) を参照。
- IDEでは `ide/nativecore/CspNativeCore.kt` が `crates/csp-jni` を介してコアを呼ぶ。`FindingPipeline` は判定を取得できない場合にKotlinの評価器を使う。ポリシー診断にもKotlinの代替経路がある。Rustが返した `UNKNOWN` は有効な判定として扱う。
- [CLI](NATIVE_CLI.md) は `crates/csp-cli` でファイルを探索し、構文を解析してコアを直接呼ぶ。IDEのPSIとCLIの構文解析器は独立している。両者が扱う入力は `fixtures/cli-parity/` と `scripts/test-native-cli-parity.py` で位置・判定・SARIFを照合する。

## Gradleと配布

単一Gradleモジュールを採用する。依存方向とパッケージの検査を通常のJUnitに含め、CIで検出する。通常の `buildPlugin` はKotlinで動作する。署名済み配布ZIPにはプラグインJAR、実行時依存、5環境分のネイティブライブラリとライセンス文書を含める。

Gradleサブプロジェクトに分けると、コンパイル時に依存方向を制約でき、ドメインのテストをIDE SDKの取得と切り離せる。採用する場合は、IntelliJ Platform向けのJAR構成、任意依存の記述子、Blade fixture、検索可能な設定、両IDEでのロードを検証する。現時点では、この検証と配布変更のコストを避け、パッケージ分割と回帰テストで境界を維持する。IDEに依存しないCLIを配布する段階で再評価する。

## 検査と表示

1. 言語別の抽出器がPSIから `Observation` を1件ずつ渡す。HTML、JavaScript／TypeScript、BladeはJetBrainsの拡張ポイントで登録する。
2. RustコアまたはKotlinの評価器が観測されたリソースとポリシーから `Decision` を返す。
3. 共通のパイプラインが `Decision` と設定から `Finding` を作り、指摘種別と表示の有無を決める。
4. エディタ、スキャン画面、レポートが共通のメッセージ目録で表示する。警告の強調とPSI上の範囲はIDE側で扱う。

設定探索の範囲と除外ルールは `application/config` に置く。IDEの設定リゾルバーは毎回最寄りのファイルを選び、保存済みのVFSデータから設定を取得する。解析済みの結果はプロジェクト単位で再利用し、VFSの更新と文字コードの変更を反映する。個人設定はInspectionやスキャンを開始する時に読み込み、診断言語や強調の指定を後続の処理に渡す。

## 公開済みの契約

移行の基準は Issue #52 を含む `main` の `138e146` とする。既存の説明文、診断ID、表示位置、強調、設定の優先順位とエラー、既定の除外、JSONスキーマ版1、HTML、SARIF 2.1.0、および差分比較の読み込みを回帰テストで照合する。プラグインID、InspectionのshortName、Actionと設定画面のID、`sourceAnalyzer` の名前、既存の個人設定キーを維持する。

## 用語

- `Observation` は、ルールと検査対象、位置を含む抽出結果。
- `Decision` は、CSPによる判定と適用ディレクティブ、理由コードを含む。判定値を `Verdict` と呼ぶ。
- `Finding` は、エディタやスキャンで扱う指摘。設定に基づいて拒否、導入候補、判定不能に分類する。
- `adoption` は、プロジェクトのCSP設定がないときの導入候補モード。JSONの既存値 `baseline` は互換性のため使用する。
- `previous` は、差分比較で選んだ前回のレポート。

## 拡張手順

判定を変えるときは、まず仕様に基づく期待値を `fixtures/core/` に加える。Rustコアと以下のKotlin実装を合わせて変更する。JNIに渡す値や理由コードを追加する場合は `crates/csp-jni/src/lib.rs` と `CspNativeCore.kt` の対応を確認し、`experiments/jvm-bridge/pipeline/JniFindingPipelineTest.kt` で結合を検証する。CLIも対象なら抽出とSARIFの比較ケースを追加する。

| 変更 | 主な作業と回帰確認 |
| --- | --- |
| 検出ルール | `domain/rule/CspRule.kt` に安定したIDを追加し、`ide/extract` の言語別抽出器から `Observation` を流す。日英の `messages/CspInspector.properties` と `messages/CspInspector_ja.properties` にラベルを追加する。検出・許可・判定不能・除外、行・列と強調、出力スナップショットを試験し、仕様とREADMEを更新する。 |
| 対応言語 | `ide/extract` に `CspSourceAnalyzer` の実装を置く。 `META-INF/plugin.xml` と任意依存用の記述子に `sourceAnalyzer` を登録し、スキャン対象の拡張子を定義する。言語サポートの有効時・無効時と、エディタとスキャンの結果の一致を試験する。 |
| レポート形式 | `adapter/report` に `ReportWriter` の実装を置き、保存画面が参照する `ScanReportFormat` に登録する。固定入力、エスケープ、機密値の除外、上書き防止を試験する。比較用JSONの読み書きは `JsonReportSchema` と既存レポートの試験で確認する。 |
| ソース式 | `domain/policy/SourceExpression.kt` で型を追加し、`domain/evaluation/SourceMatcher.kt` またはインライン判定に照合を追加する。一次仕様に沿って一致・不一致・判定不能とフォールバックを確認し、ポリシー診断との整合を試験する。 |

[CSP Level 3](https://www.w3.org/TR/CSP3/) · [IntelliJ Platform SDKのInspection](https://plugins.jetbrains.com/docs/intellij/code-inspections.html) · [拡張ポイント](https://plugins.jetbrains.com/docs/intellij/plugin-extension-points.html)
