# 一括スキャン・レポート出力

## 用途
CSP導入前の棚卸し、設定済みポリシーとの衝突候補のレビュー、複数ファイルの改善計画。エディタ上の診断と同じロジックを利用する。

## 操作
Tools → CSP Inspector スキャンとレポートから起動する。スキャン範囲を空欄にするとプロジェクト内を検査する。ディレクトリまたはファイルを選ぶと、その範囲を検査する。検査後に結果テーブルで指摘を選択し、「ソースを開く」で該当行へ移動する。「HTMLを保存」「JSONを保存」「SARIFを保存」から形式を選び、出力先とファイル名を指定する。

| 項目 | 対応範囲 |
|---|---|
| スキャン範囲 | プロジェクト全体、対象のディレクトリまたはファイルを選択 |
| 対象形式 | `.html`、`.htm`。開発版0.1.6-SNAPSHOTではIDEのJavaScriptプラグインが有効なとき、`.js`、`.ts` も選べる。 |
| ポリシー | ファイルごとに最も近い csp-inspector.json を用いる（エディタと同じ設定探索）。なし/不正/設定済みを明示 |
| 除外 | 設定のディレクトリ基準の`exclude`と、スキャン時に指定するプロジェクト相対globを適用する。vendor、node_modules、distは既定除外。IDEのコンテンツ外は対象外。 |
| 出力 | ローカル単一ファイルのHTML、JSON（スキーマ版1）、SARIF 2.1.0。 |
| 出力先 | ユーザーがフォルダとファイル名を選ぶ。既存ファイルは保持し、別名を指定する。 |
| 実行 | バックグラウンド、進捗/キャンセル、読み取れないファイルの通知 |
| 言語 | IDEのCSP Inspector言語設定に従う |

## レポート
- 実行日時、プラグイン版、対象範囲、対象形式、設定状態
- 解析済み・除外・判定不能・検査エラーの件数。キャンセルすると結果の保存画面は表示せず、キャンセルを通知する。
- 各指摘: ルールID、相対ファイルパス、行・列、判定種別、適用した設定の相対パス（設定なしの場合はその旨）、適用ディレクティブ、説明
- 設定なしの「導入候補」と設定済みの拒否を明確に区別する
- 判定は静的解析の範囲に限定。指摘0件は安全性の保証ではない

すべての形式でソース本文、nonce、ポリシー値、診断対象の生URLを出力から除く。HTMLはファイル名と診断テキストをエスケープし、外部リソースなしで表示できる。`reportUnknown` が無効な場合は判定不能の件数だけを記録する。IDE標準のInspectionプロファイルや個別の抑制は、専用スキャンの対象設定には適用されない。検出ルール、CSP判定、ファイルごとの設定探索は共有する。

### JSONとSARIFをローカルで利用する

JSONの `schemaVersion` は1。ファイルごとの `status` で設定済み（`policy`）、未設定（`baseline`）、除外（`excluded`）、設定不正（`invalid_config`）、検査失敗（`failed`）を区別する。ルールと判定は `findings` の `ruleId` と `verdict` を参照する。パスはプロジェクト相対、行と列は1始まり（列はUTF-16コード単位）。診断文は選択した言語に従うため、絞り込みには安定したIDと判定値を使う。

ローカルでJSONを確認する例。

```sh
jq -r '.files[] as $file | $file.findings[] | [$file.path, .line, .column, .ruleId, .verdict] | @tsv' csp-inspector-report.json
```

SARIFの `results` では拒否を `fail`（警告）、導入候補を `review`、判定不能を `open` として出力する。ファイルごとの検査状況と非表示の判定不能件数は `artifacts[].properties` に記録し、設定不正または検査失敗がある場合は `invocations[].executionSuccessful` を `false` にする。結果パスはURIエンコードした相対参照で、ビューアーやCIが必要とする場合は `SRCROOT` を読み込み先のプロジェクトルートとして指定する。 [OASIS SARIF 2.1.0仕様](https://docs.oasis-open.org/sarif/sarif/v2.1.0/sarif-v2.1.0.html) [公式JSONスキーマ](https://docs.oasis-open.org/sarif/sarif/v2.1.0/errata01/os/schemas/sarif-schema-2.1.0.json)

既存のファイルは上書きしない。どの形式もローカルで保存でき、レポートには相対ファイル名・相対設定パスと診断メッセージが含まれる。CIや別ツールではその範囲のデータを読み込む。外部サービスへの転送は利用者の環境で別途管理する。

## 受け入れ条件
- 同じ設定・対象のエディタInspectionとスキャン結果が一致する。
- リポジトリルートを開いてもexamplesを開いても、同じ対象HTMLとサンプル設定では8件、script-src-attr のテスト用例外を設定すると7件。
- 出力先選択、既存ファイル、除外、キャンセル、ファイル読み込み失敗、HTMLエスケープに対するテスト。
- 実IDEで動作確認する。

JDK 21で54件のテストが成功した。IDE fixtureでは各スコープ、設定探索、除外、キャンセルとエディタの診断との一致を確認した。HTML出力のエスケープと上書き防止もテスト済み。v0.1.5-SNAPSHOTのサンプルはPhpStorm PS-263.9005.83とIntelliJ IDEA IU-261.22158.277のCLI検査でそれぞれ8件だった。

HTML版の実機検証と、JavaScript／TypeScriptの対応範囲は関連Issueを参照。 [Issue #10](https://github.com/AkitoTsukahara/csp-inspector/issues/10) [Issue #5](https://github.com/AkitoTsukahara/csp-inspector/issues/5)
