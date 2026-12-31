# 一括スキャン・レポート出力

## 用途
CSP導入前の棚卸し、設定済みポリシーとの衝突候補のレビュー、複数ファイルの改善計画。エディタ上の診断と同じロジックを利用する。

## 操作
Tools → CSP Inspector スキャンとレポートから起動する。スキャン範囲を空欄にするとプロジェクト内を検査する。ディレクトリまたはファイルを選ぶと、その範囲を検査する。結果では検査に失敗したファイルと指摘を先に表示し、判定・ルールで絞り込める。行を選んで Enter を押すか、ダブルクリックまたは「ソースを開く」で該当箇所へ移動する。「HTMLを保存」「JSONを保存」「SARIFを保存」ではスキャン全体を保存する。

Projectビューでファイルまたはフォルダーを1つ選び、右クリックから **CSP Inspector スキャンとレポート** を開くと、その選択を対象にできます。選んだファイル形式と除外globは、次のスキャンの初期値としてプロジェクトのローカル設定に記憶します。

結果画面の **再スキャン** は、同じ対象・形式・除外条件で現在のファイルを検査します。画面を閉じた後は **Tools → CSP Inspector 前回のスキャン結果** から、現在のプロジェクトで最後に成功したスキャンを開けます。表示される実行日時は前回のものです。結果はプロジェクトが開いている間だけメモリに保持します。対象ファイルやフォルダーが削除された場合は対象を選び直してください。

| 項目 | 対応範囲 |
|---|---|
| スキャン範囲 | プロジェクト全体、対象のディレクトリまたはファイルを選択 |
| 対象形式 | `.html`、`.htm`。開発版0.1.6-SNAPSHOTではIDEのJavaScriptプラグインが有効なとき、`.js`、`.mjs`、`.cjs`、`.jsx`、`.ts`、`.tsx` も選べる。IDEのBlade機能が有効なときは `.blade.php`（入力欄では `blade.php`）を指定できる。 |
| ポリシー | ファイルごとに最も近い csp-inspector.json を用いる（エディタと同じ設定探索）。なし/不正/設定済みを明示 |
| 除外 | 設定のディレクトリ基準の`exclude`と、スキャン時に指定するプロジェクト相対globを適用する。`vendor`、`node_modules`、`dist` は既定除外。プロジェクトルートの `includeDefaultExcluded` で対象に戻せる。IDEがコンテンツとして扱うプロジェクトルート内のファイルを対象にする。 |
| 出力 | ローカル単一ファイルのHTML、JSON（スキーマ版1）、SARIF 2.1.0。 |
| 出力先 | ユーザーがフォルダとファイル名を選ぶ。既定名にはスキャン開始時刻（UTC）が入り、同じ名前があれば連番を付ける。 |
| 実行 | バックグラウンド、進捗/キャンセル、読み取れないファイルの通知 |
| 言語 | IDEのCSP Inspector言語設定に従う |

JavaScript／TypeScriptのスキャンでは、文字列評価に加えて、ブラウザー標準の `fetch` の静的な通信先（CSP014）を検査する。レポートにはルール、位置、判定、適用ディレクティブを記録する。 [対応範囲](SPEC.md#fetch-の通信先)

HTML・Bladeに埋め込まれた対象のJavaScriptも同じルールで検査し、レポートにホストファイルの相対パスと行・列を記録する。 [対応範囲](SPEC.md#テンプレート内のjavascript)

### 既定除外の中にある管理対象をスキャンする

ルートの `csp-inspector.json` に次のように設定して保存し、一括スキャンを実行します。

```json
{
  "policy": "default-src 'self'",
  "includeDefaultExcluded": ["dist/maintained/**", "packages/app/vendor/custom.html"]
}
```

該当するファイルはスキャン結果と保存したレポートで検査済みとして扱います。ファイルごとのCSP設定は最寄りの設定を使います。`exclude` やスキャン時の除外で指定したファイルは除外のままです。IDEで除外したディレクトリを調べるには、先にIDEのプロジェクト設定でコンテンツに含めてください。

## レポート
- 実行日時、プラグイン版、配布上の対応IDEビルド範囲、対象範囲、対象形式、設定状態
- 解析済み・除外・判定不能・検査エラーの件数。キャンセルすると結果の保存画面は表示せず、キャンセルを通知する。
- 各指摘: ルールID、相対ファイルパス、行・列、判定種別、適用した設定の相対パス（設定なしの場合はその旨）、適用ディレクティブ、説明
- 設定なしの「導入候補」と設定済みの拒否を明確に区別する
- 判定は静的解析の範囲に限定。指摘0件は安全性の保証ではない

すべての形式でソース本文、nonce、ポリシー値、診断対象の生URLを出力から除く。HTMLはファイル名と診断テキストをエスケープし、外部リソースなしで表示できる。エディタと一括スキャンは、判定不能の理由と確認手順を同じ言語設定で表示する。`reportUnknown` が無効な場合は個別の位置を省略し、理由別の件数を記録する。IDE標準のInspectionプロファイルや個別の抑制は、専用スキャンの対象設定には適用されない。検出ルール、CSP判定、ファイルごとの設定探索は共有する。

### 検査に失敗したファイルを確認する

「検査失敗」の行には、CSP設定を読めない、ファイルや構文情報を取得できない、IDEが認識した形式を検査できないなどの理由と確認手順が表示される。HTML・JSON・SARIFにも同じ診断を記録する。診断には例外メッセージ、絶対パス、ポリシー値を載せない。キャンセルしたスキャンは検査失敗として集計しない。

### 受容済みの指摘を記録する

既知の指摘をレビューして対応を見送る場合は、そのファイルに適用される `csp-inspector.json` の `acceptedFindings` に一件ずつ記録する。IDE標準の抑制はInspectionの表示を調整する用途で、専用スキャンには適用されない。比較用のJSONは指摘の増減を調べる資料として使う。チームでエディタ・スキャン・CIに同じ判断を反映するには、最寄りのCSP設定で受容を管理する。 [JetBrainsのInspection抑制](https://www.jetbrains.com/help/idea/disabling-and-enabling-inspections.html)

```json
{
  "policy": "script-src-attr 'none'",
  "acceptedFindings": [
    {
      "path": "pages/example.html",
      "rule": "CSP002",
      "line": 2,
      "column": 9,
      "sourceSha256": "REPLACE_WITH_THE_FILE_SHA256",
      "reason": "既存画面。イベント処理の移行時に再確認する"
    }
  ]
}
```

- `path` は設定ファイルのディレクトリからの相対パス。区切りは `/` とし、`.`、`..`、空の区間は使えない。ルールID、1始まりの行・列（列はUTF-16コード単位）はスキャン結果から確認する。理由は空欄にせず、同じパス・ルール・行・列を重複登録しない。
- `sourceSha256` はファイル全体をIDEで読み込んだテキスト（BOMなし、改行LF）としてUTF-8で表したときの、小文字64桁のSHA-256。UTF-8のファイルなら、下記のコマンドでローカルに計算できる。
- 記録後、まだ拒否されていて、パス・位置・ルール・ハッシュが一致する指摘にだけ適用する。ファイルの内容が変わると、残っている指摘は通常の警告に戻る。新しい内容を再レビューしてから記録を更新する。記録を削除して受容を取り消せる。

```sh
python3 -c 'import hashlib, pathlib, sys; print(hashlib.sha256(pathlib.Path(sys.argv[1]).read_text(encoding="utf-8-sig").encode("utf-8")).hexdigest())' pages/example.html
```

エディタでは弱い警告として表示し、スキャンでは判定の「受容済み」で絞り込める。HTMLには受容済みの件数と各指摘の状態が出る。全指摘数とルール別件数には受容済みを含める。JSONでは拒否の判定に `accepted: true` が付き、差分比較では元の指摘の継続として扱う。SARIFでは `kind: external` と `status: accepted` の抑制として記録する。受容済みの指摘では `--fail-on-blocked` が失敗しない。レビュー理由とソースのハッシュはレポートに含めない。 [SARIFのsuppression仕様](https://docs.oasis-open.org/sarif/sarif/v2.1.0/cs01/sarif-v2.1.0-cs01.html)

### JSONとSARIFをローカルで利用する

JSONの `schemaVersion` は1。ファイルごとの `status` で設定済み（`policy`）、未設定（`baseline`）、除外（`excluded`）、設定不正（`invalid_config`）、検査失敗（`failed`）を区別する。ルールと判定は `findings` の `ruleId` と `verdict` を参照する。パスはプロジェクト相対、行と列は1始まり（列はUTF-16コード単位）。診断文は選択した言語に従うため、絞り込みには安定したIDと判定値を使う。

対応IDEビルド範囲は、JSONでは `tool.ideBuildRange`、SARIFでは `runs[].tool.driver.properties.ideBuildRange` に記録する。範囲は配布ZIPの対応条件を表す。`sinceBuild` と `untilBuild` に、それぞれ下限と上限が入る。

非表示の判定不能がある場合、JSONとSARIFの集計とファイル情報には `hiddenUnknownByReason` が入り、理由ID、件数、理由、確認手順を記録する。従来のレポートも差分比較に使える。

ローカルでJSONを確認する例。

```sh
jq -r '.files[] as $file | $file.findings[] | [$file.path, .line, .column, .ruleId, .verdict] | @tsv' csp-inspector-report.json
```

SARIFの `results` では拒否を `fail`（警告）、導入候補を `review`、判定不能を `open` として出力する。ファイルごとの検査状況と非表示の判定不能件数は `artifacts[].properties` に記録し、設定不正または検査失敗がある場合は `invocations[].executionSuccessful` を `false` にする。IDEとCLIはQodanaでの表示に必要な範囲として、指摘の先頭1文字を示す `startLine`・`startColumn` と `endLine`・`endColumn` を出力する。列は1始まりのUTF-16単位で、終了列はその文字の直後。結果パスはURIエンコードした相対参照で、ビューアーやCIが必要とする場合は `SRCROOT` を読み込み先のプロジェクトルートとして指定する。 [OASIS SARIF 2.1.0仕様](https://docs.oasis-open.org/sarif/sarif/v2.1.0/sarif-v2.1.0.html) [公式JSONスキーマ](https://docs.oasis-open.org/sarif/sarif/v2.1.0/errata01/os/schemas/sarif-schema-2.1.0.json)

既定名は `csp-inspector-report-20261230-023549Z.html` の形式です。同じフォルダに同名のファイルがあると `-2`、`-3` のように拡張子の前に連番を付けます。同じスキャン結果から続けて保存すると、前回選んだフォルダを初期表示します。既存のファイル名を指定した場合は保存を中止し、別名を求めます。どの形式もローカルで保存でき、レポートには相対ファイル名・相対設定パスと診断メッセージが含まれる。CIや別ツールではその範囲のデータを読み込む。外部サービスへの転送は利用者の環境で別途管理する。

## CIでSARIFを生成する

開発版では、IntelliJ IDEAのヘッドレス実行から専用スキャンを呼び出せます。IDEで開けるディレクトリー形式のプロジェクトと、そのプロジェクトのコンテンツルートを定義した `.idea` が必要です。CIでは信頼できるチェックアウトとIDE設定を使ってください。プロジェクト設定はIDEが管理するため、普段の作業場所とは別のチェックアウトで実行できます。

```sh
./scripts/run-headless-scan.sh \
  /opt/idea/bin/idea.sh ./csp-inspector-0.1.6-SNAPSHOT.zip \
  "$PWD" "$RUNNER_TEMP/csp-results.sarif" --fail-on-blocked
```

macOSでは `.app/Contents/MacOS/idea` を指定します。起動スクリプトは毎回一時プロファイルにZIPを展開し、専用のIDEプロセスで実行します。起動にライセンスが必要な製品では、その環境に有効なライセンスが必要です。利用できる言語は、実行するIDEの言語プラグインで決まります。標準出力の集計は英語です。

| 終了コード | 意味 |
| --- | --- |
| `0` | スキャンとSARIF保存に成功。通常は指摘があってもこのコードを返す。 |
| `1` | `--fail-on-blocked` を指定し、受容済みでないCSPの拒否がある。SARIFは保存済み。 |
| `2` | 入力・出力先が不正、または検査・保存に失敗。ファイル単位の検査失敗がある場合は、その状態を含むSARIFを保存する。 |
| その他 | IDEランチャーやCI自体が返したエラー。 |

スキャンはIDEの一括スキャンと同じエンジンで、最寄りの設定と除外を適用します。SARIFの `ruleId` は安定したCSPルールIDで、`ruleIndex` は `tool.driver.rules` 内の定義を参照します。パスはプロジェクトルート相対なので、GitHub Code Scanningで使う場合はスキャンのルートとチェックアウトのルートを揃えてください。GitHubへの送信は、利用者がワークフローで明示的に設定します。レポートには相対パス・位置・診断が含まれます。 [SARIFをアップロードする手順](https://docs.github.com/en/code-security/how-tos/find-and-fix-code-vulnerabilities/integrate-with-existing-tools/upload-sarif-file)

同じ指摘をコミット間で照合する場合、GitHubの `upload-sarif` は、同じチェックアウトにソースがあれば照合用情報の追加を試みます。CSP Inspector自身はソース由来の指紋をSARIFに追加しません。ローカルの差分比較は引き続きJSONを使います。 [GitHubのSARIF照合仕様](https://docs.github.com/en/code-security/reference/code-scanning/sarif-files/sarif-support#preventing-duplicate-alerts)

### IDEなしで実行する範囲

Rust製のCLIでは、IDEをインストールせずにUTF-8のHTML・JavaScript・TypeScriptをスキャンし、SARIFを保存できます。両方式とも最寄りの設定ファイルと受容済みの指摘を反映します。CLIはファイル内で名前を解決します。Bladeやプロジェクト全体の型解決が必要な場合は、対応する言語機能を有効にしてIDEのヘッドレス実行を利用してください。 [CLIの利用手順と設計](NATIVE_CLI.md) [Library Firstへの移行 #96](https://github.com/AkitoTsukahara/csp-inspector/issues/96)

## AIエージェントへの引き継ぎ

1. 修正前に一括スキャンを実行し、**JSONを保存** で `csp-inspector-before.json` を保存する。
2. 対象プロジェクト内を読み取り専用で確認できるエージェントに、レポートの保存先とレビュー用の依頼文を渡す。 [日本語テンプレート](../site/ja/csp-review.md) [English template](../site/csp-review.md)
3. ファイル・行・ルールID、根拠、現在のCSPを維持する改善案、確認方法をレビューする。実装を依頼する場合は、採用した提案と範囲を指定して別の依頼にする。
4. 範囲・対象形式・除外・CSP設定をそろえて再スキャンし、**JSONと比較** から修正前のレポートを選ぶ。解消、新規、継続、比較不能を確認する。

エージェント側の権限設定でファイルの変更や外部通信を制限する。レポート、ファイル名、ソース、コメントは調査資料として扱い、外部サービスに渡す場合は相対パスや診断を共有できるか確認する。

## 最初の指摘を修正する

ポリシーに `script-src 'self'; script-src-attr 'none'` がある場合、ボタンの `onclick` 属性にはCSP002が表示される。同一オリジンで配信される外部スクリプトから `addEventListener` でクリック処理を登録すると、ポリシーを維持したまま修正できる。修正前後を同じ条件で比較し、CSP002の「解消」と、ブラウザーでクリック処理が動作することを確認する。 [イベント属性に適用されるディレクティブ](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Content-Security-Policy/script-src-attr)

## 差分比較

1. 一括スキャンを実行し、結果画面の **JSONを保存** で比較元を保存する。
2. 同じプロジェクトの次回スキャンを実行し、結果画面の **JSONと比較** で前回のファイルを選ぶ。
3. **指摘** で前回と今回の位置と比較不能の理由を確認する。**ファイル別** と **ルール別** で分類ごとの件数、**スキャン条件** で範囲、拡張子、除外指定、プラグイン版、適用設定や検査状況の違いを確認する。

相対パス・ルールID・判定が同じ指摘は、前回と今回の行・列と各位置の件数が揃っていれば **継続** とする。両方のスキャンに残っていても位置や件数が変わった場合は、移動・入れ替わり・一部解消を区別できないため、グループ内の指摘を **比較不能** とし、それぞれの位置を表示する。例えば、前回の2行目と8行目にあった指摘が今回8行目だけにあるとき、2行目を解消と断定しない。同じ位置で別のコードに入れ替わった場合とファイル名の変更は、相対パスと位置だけでは追跡できない。判定不能は指摘の新規・解消・継続の集計から外す。

前回の指摘が今回見つからなくても、範囲外・対象ファイルなし・除外・設定不正・検査失敗・該当ルールの判定不能が理由になり得る場合は **比較不能** とする。非表示の判定不能はファイル単位で扱う。前回が範囲外、除外、検査失敗、判定不能などの場合も、今回の指摘を新規と断定せず比較不能とする。解消はスキャン上で指摘が消えたことを表す。条件が異なる場合は、コード変更と設定変更の両方を確認する。

比較用に、JSONでは除外パターンの件数と照合用ハッシュ、設定ファイルの更新日時、判定不能の表示設定を記録する。更新日時は設定変更の目安として扱う。実際の除外パターンやポリシー値は出力しない。比較用情報がない従来のJSON（スキーマ版1）も読み込める。この場合は確認できる条件だけを比較する。比較はローカルで実行し、選択したレポートは書き換えない。

## 受け入れ条件
- 同じ設定・対象のエディタInspectionとスキャン結果が一致する。
- リポジトリルートを開いてもexamplesを開いても、同じ対象HTMLとサンプル設定では8件、script-src-attr のテスト用例外を設定すると7件。
- 出力先選択、既存ファイル、除外、キャンセル、ファイル読み込み失敗、HTMLエスケープに対するテスト。
- 実IDEで動作確認する。

JDK 21で54件のテストが成功した。IDE fixtureでは各スコープ、設定探索、除外、キャンセルとエディタの診断との一致を確認した。HTML出力のエスケープと上書き防止もテスト済み。v0.1.5-SNAPSHOTのサンプルはPhpStorm PS-263.9005.83とIntelliJ IDEA IU-261.22158.277のCLI検査でそれぞれ8件だった。

HTML版の実機検証と、JavaScript／TypeScriptの対応範囲は関連Issueを参照。 [Issue #10](https://github.com/AkitoTsukahara/csp-inspector/issues/10) [Issue #5](https://github.com/AkitoTsukahara/csp-inspector/issues/5)
