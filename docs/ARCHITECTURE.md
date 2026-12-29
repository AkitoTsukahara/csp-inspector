# CSP Inspectorの設計

Ports & Adaptersの依存方向を採用する。ドメインのCSP判定、アプリケーションの検査方針、入出力処理、IDE統合を分ける。移行は7段階で行い、残りの機能実装は移行完了後に進める。[移行の追跡Issue #75](https://github.com/AkitoTsukahara/csp-inspector/issues/75)

| 層 | 責務 | 依存先 |
| --- | --- | --- |
| `domain` | CSPのパース・評価、ポリシー診断、ルールIDと理由コード | JDKとKotlin標準ライブラリ |
| `application` | 設定と探索、指摘の分類、スキャン結果とその比較、入出力の契約 | `domain`、標準ライブラリ |
| `adapter` | 設定JSON、レポート入出力、日英のResourceBundle | `application`、`domain`、Gson、標準ライブラリ |
| `ide` | 言語別のPSI抽出、Inspection、IDEのスキャン実行と画面、VFSと個人設定 | 内側の層、`adapter`、IntelliJ Platform SDK |

SDKの型は `ide` に、Gsonの型は `adapter` に置く。依存規則の検査は通常のGradleテストに含め、移行で解消した例外を都度削除する。構成は当面単一Gradleモジュールとし、最終段階でモジュール化の効果と配布への影響を検討する。

## 検査と表示

1. 言語別の抽出器がPSIから `Observation` を1件ずつ渡す。HTML、JavaScript／TypeScript、BladeはJetBrainsの拡張ポイントで登録する。
2. ドメインが観測されたリソースとポリシーから `Decision` を返す。
3. 共通のパイプラインが `Decision` と設定から `Finding` を作り、指摘種別と表示の有無を決める。
4. エディタ、スキャン画面、レポートが共通のメッセージ目録で表示する。警告の強調とPSI上の範囲はIDE側で扱う。

## 公開済みの契約

移行の基準は Issue #52 を含む `main` の `138e146` とする。既存の説明文、診断ID、表示位置、強調、設定の優先順位とエラー、既定の除外、JSONスキーマ版1、HTML、SARIF 2.1.0、および差分比較の読み込みを回帰テストで照合する。プラグインID、InspectionのshortName、Actionと設定画面のID、`sourceAnalyzer` の名前、既存の個人設定キーを維持する。

## 用語

- `Observation` は、ルールと検査対象、位置を含む抽出結果。
- `Decision` は、CSPによる判定と適用ディレクティブ、理由コードを含む。判定値を `Verdict` と呼ぶ。
- `Finding` は、エディタやスキャンで扱う指摘。設定に基づいて拒否、導入候補、判定不能に分類する。
- `adoption` は、プロジェクトのCSP設定がないときの導入候補モード。JSONの既存値 `baseline` は互換性のため使用する。
- `previous` は、差分比較で選んだ前回のレポート。

## 拡張手順

| 変更 | 主な作業と回帰確認 |
| --- | --- |
| 検出ルール | ドメインのルールID、言語別抽出器、日英の目録を更新する。検出・許可・判定不能・除外を確認し、仕様とREADMEの一覧を更新する。 |
| 対応言語 | `ide/extract` に抽出器を置き、SDKの任意依存と拡張ポイントを登録する。該当言語の有効時と無効時、エディタとスキャンの一致を試験する。 |
| レポート形式 | `adapter/report` の出力実装を追加する。固定入力、エスケープ、機密値の除外、上書き防止を試験する。 |
| ソース式 | ドメインのパーサと照合関数へ追加する。一次仕様に沿って一致・不一致・判定不能を確認し、ポリシー診断との整合を試験する。 |

[CSP Level 3](https://www.w3.org/TR/CSP3/) · [IntelliJ Platform SDKのInspection](https://plugins.jetbrains.com/docs/intellij/code-inspections.html) · [拡張ポイント](https://plugins.jetbrains.com/docs/intellij/plugin-extension-points.html)
