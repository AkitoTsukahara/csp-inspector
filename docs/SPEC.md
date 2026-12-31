# CSP Inspector — 製品仕様（開発版）

## 目的

CSP（Content Security Policy）を設定したWebアプリケーションで、HTML・JavaScript・TypeScriptの編集時に、ポリシーに抵触する候補を発見する。CSP導入前のプロジェクトでも、厳格なポリシー導入の障害となる候補を見つけられるようにする。

対象は、特定のフレームワークやサーバーサイド言語に依存しないWebアプリケーション開発者。PhpStormは第一の実機検証対象であり、製品の対象をPHPやLaravelに限定するものではない。JetBrains IDEの標準Inspectionを活用し、コードレビューやブラウザでの検証より前に改善に着手できることを目指す。

## 利用の流れ

1. JetBrains IDEにプラグインをインストールする。
2. プロジェクトルートまたは対象ディレクトリの `csp-inspector.json` に検証対象のCSPを記述する。
3. HTMLを編集すると、違反候補が該当箇所に表示される。
4. 指摘されたルールIDと適用ディレクティブを手掛かりに修正する。
5. IDEのInspect Codeで対象範囲をまとめて検査する（実IDEでの検証は未完了）。
6. 実際のサービスはブラウザやHTTPレスポンスによって別途検証する。

設定ファイルがない場合も、厳格なCSP導入を妨げるインラインコードなどの候補を弱い警告として表示する。

## MVPの範囲

| 項目 | 現状・方針 |
| --- | --- |
| 対応ファイル | HTML。JavaScriptプラグインが有効なら `.js`、`.mjs`、`.cjs`、`.jsx`、`.ts`、`.tsx` の文字列評価とブラウザー標準の `fetch` の通信先も検査する。Blade言語機能が有効なら `.blade.php` の静的なHTMLも対象。 |
| PhpStorm | 2026.3.2（263、第一の検証対象） |
| IntelliJ IDEA | 2026.1（261、SDKビルド基準）、利用可能なバージョンで手動検証 |
| ポリシー入力 | 単一のCSPヘッダー値を持つJSON設定 |
| 診断表示 | 標準Inspectionのハイライト、問題一覧 |
| 将来拡張 | CSS関連の検査。優先順はロードマップを参照。 |
| データ処理 | ローカルのみ。コード・ポリシーの送信なし |
| 収益化 | 対象外。無料公開を想定。ライセンス未確定 |

検出ルールの詳細は [READMEの一覧](../README.md#what-it-checks) を正とする。

## 判定契約

| 状態 | 意味 | 表示（通常） |
| --- | --- | --- |
| ALLOWED | 設定されたポリシーの対応範囲内で許可 | 指摘なし |
| BLOCKED | 設定されたポリシーの対応範囲内で拒否 | 警告 |
| UNKNOWN | 静的値・対応範囲では判定できない | 既定で非表示、設定で弱い警告 |

設定未作成時は現行ポリシー違反とは断定せず、想定する厳格なCSP導入の障害候補のみを弱い警告とする。設定不正（未知・重複キー、不正な型や値など）は静かに既定ポリシーへ置き換えず、設定の問題を理由付きで警告しファイル内の検査を中止する。警告に生の設定値は含めない。

## Bladeテンプレート

IDEのBladeパーサーが提供するHTMLのPSIを使い、インライン`script`、イベント属性、`javascript:` URL、`style`、既存の外部リソース検査を適用する。エディタと一括スキャンは、同じHTML検査と最寄りのCSP設定を使う。テンプレートの条件分岐内に書かれた静的な要素も、出力される可能性がある箇所として検査する。 [PhpStormのBlade対応](https://www.jetbrains.com/help/phpstorm/blade-templates-support.html) [IntelliJ PlatformのFile View Provider](https://plugins.jetbrains.com/docs/intellij/file-view-providers.html)

対象となる値や属性の構造がBlade式・ディレクティブによって決まる場合は、ポリシーが適用され、実行時の情報が必要であればUNKNOWNとする。BladeコメントやPHPの文字列内に書かれたマークアップは対象外。テンプレートを実行せず、コンポーネントの属性転送、includeや継承の展開、出力されるタグや属性の推定は行わない。通常の `.php` ファイルは対象外。IDEでBladeが無効なときは、Bladeの検査とスキャン形式の選択肢が無効になる。 [Laravel Bladeの構文](https://laravel.com/docs/12.x/blade)

インラインの `script` や `style` の本文が空白以外の固定テキストから始まる場合、後続に式があっても既存のポリシーで検査する。ハッシュの照合にレンダリング後の本文が必要な場合はUNKNOWNとする。 [CSP Level 3のインライン検査](https://www.w3.org/TR/CSP3/#should-block-inline)

## イベント属性と `javascript:` による遷移

CSP002は、組み込み要素の標準イベント属性を `script-src-attr` で検査する。メディアやフォームなどのイベント属性も含む。ウィンドウ固有の属性は `body` と `frameset` に適用する。カスタムコンポーネントの属性と、独自の `on` で始まる属性は対象外。 [HTMLイベントハンドラー仕様](https://html.spec.whatwg.org/multipage/webappapis.html#event-handlers)

CSP003は、リンクの `href`、フレームの `src`、フォームの `action`、送信コントロールの `formaction` で使われる `javascript:` を `script-src-elem` で検査する。`srcdoc` が優先される `iframe` や、ダイアログを閉じるフォームは対象外。 [HTMLナビゲーション仕様](https://html.spec.whatwg.org/multipage/browsing-the-web.html#the-javascript:-url-special-case) · [CSP Level 3](https://w3c.github.io/webappsec-csp/#script-src-elem)

## テンプレート内のJavaScript

JavaScript言語機能が有効な場合、HTMLとBladeのインライン `<script>` と標準イベント属性に対し、IDEが生成したJavaScriptの構文情報を使って CSP004〜006 と CSP014 を検査する。エディタではHTMLのCSP Inspectionが担当する。一括スキャンも同じ判定処理を使い、ホストファイルの最寄りの設定、相対パス、行・列をレポートに記録する。

対象はブラウザーで実行される種類のインラインスクリプトと、静的な標準イベント属性。外部 `src` 付きのスクリプト本文、JSONなどのデータブロック、展開が必要なBladeのスクリプト本文は、既存のHTML検査の範囲に従う。

## 外部リソースのパスとスタイルシート

`origin` は配信ページのディレクトリを指定しない。`images/p.png` のような文書相対URLの照合で、ホスト・スキーム・ポートが一致し、許可に配信先のパスが必要な場合はUNKNOWNとする。ホストだけで決まる場合や、ルート相対・絶対URLでは従来どおり照合する。 [HTMLの基底URL](https://html.spec.whatwg.org/multipage/urls-and-fetching.html#document-base-urls)

外部スタイルシートは `style-src-elem` → `style-src` → `default-src` の順に設定を探す。静的なnonceが一致した場合は許可し、不一致や指定なしの場合はURLの照合を続ける。nonceによる許可の可能性があり値を確定できない場合はUNKNOWNとする。 [CSP Level 3のスタイルシート検査](https://www.w3.org/TR/CSP3/#style-src-elem-pre-request)

## strict-dynamic 下の外部スクリプト

CSP009は、有効な `script-src-elem`、なければ `script-src`、最後に `default-src` を使う。このディレクティブに `'strict-dynamic'` がある場合、CSP Level 3ではホスト・スキームの指定や `'self'` でパーサー挿入のスクリプトを許可できない。外部スクリプトのリクエストは、まずnonceと整合性メタデータによる許可を確認する。 [CSP Level 3のリクエスト検査](https://www.w3.org/TR/CSP3/#script-directives-pre-request-check) [strict-dynamicの仕様](https://www.w3.org/TR/CSP3/#strict-dynamic-usage)

通常のHTML文書として配信する `.html`・`.htm` に書かれた、ブラウザーのHTMLパーサーが挿入する静的なクラシックスクリプトを対象にする。静的なHTTP(S)または相対URLについて、nonceによる許可がなく、CSPのハッシュと `integrity` の組み合わせでも許可され得ない場合に拒否とする。相対URLのホストを決めるための `origin` は不要だが、`base` によって解決先が変わり得る場合は判定不能とする。

一致を確認できるリテラルのnonceは許可として扱う。nonceがレンダリングで決まる場合や、ハッシュによる許可に整合性メタデータの確認が必要な場合は判定不能とする。モジュールではimport mapの整合性メタデータやモジュールの読み込み経路が関係するため、パーサー挿入を理由とする拒否判定の対象外とする。Blade、`template` 内、`nomodule` 付き、生成されるタグや実行時に作られるスクリプトでも、この拒否を推定しない。 [HTMLのscript処理](https://html.spec.whatwg.org/multipage/scripting.html#script-processing-model) [モジュールの整合性メタデータ](https://html.spec.whatwg.org/multipage/webappapis.html#resolving-a-module-integrity-metadata)

## 文字列コンパイル

IDEが組み込みの `Function` に解決した直接呼び出しは、引数の形にかかわらず検査する。`eval` とタイマーでは、文字列リテラル、タグなしテンプレートリテラル、文字列の連結、参照先がプリミティブの `string` と明示された変数と必須引数を対象とする。値の型や参照先が定まらなければUNKNOWNとする。グローバルオブジェクトを介した直接呼び出し（例 `self.setTimeout`）も、IDEが修飾子と関数を標準宣言に解決できる場合は検査する。同名のローカル関数や、関数を直接渡すタイマーは対象外。 [ECMAScriptのFunctionコンストラクタ](https://tc39.es/ecma262/#sec-createdynamicfunction) [CSP Level 3の文字列コンパイル](https://www.w3.org/TR/CSP3/#can-compile-strings)

## fetch の通信先

CSP014はIDEがブラウザーの標準宣言に解決した `fetch` に対して（`window.fetch` などの直接呼び出しを含む）、最初の引数の文字列リテラルを検査する。適用順は `connect-src` → `default-src`。どちらもない場合、この検査の指摘は出ない。エディタと一括スキャンは既存の外部リソース判定を共有する。 [CSP Level 3 connect-src](https://www.w3.org/TR/CSP3/#directive-connect-src) [フォールバック順](https://www.w3.org/TR/CSP3/#get-fetch-directive-fallback-list)

静的に判定するのは通常のDNSホストまたは標準表記のIPv4アドレスを含む絶対HTTP(S) URLの最初の通信先。相対・スキーム相対URLは実行時のAPIベースURLに依存するため、設定に `origin` がある場合も判定不能とする。 `origin` は絶対URLの `'self'` 判定に用いる。動的な引数、`Request` オブジェクト、曖昧な参照、資格情報を含むURL、ブラウザー固有の正規化やHTTPからHTTPSへの書き換えが必要なURL、IPアドレスを直接指定するCSPソースとの照合も判定不能とする。 [Fetch StandardのRequest構築](https://fetch.spec.whatwg.org/#dom-request) [URL Standardのホスト解析](https://url.spec.whatwg.org/#concept-host-parser) [CSP Level 3のホスト照合](https://www.w3.org/TR/CSP3/#host-part-match)

同名のローカル関数やブラウザー以外の宣言だけに解決する呼び出し、メンバー呼び出し、別名、XHRやWebSocketは対象範囲外。リダイレクト後の通信先や実際の通信結果は扱わない。診断は関数名を示し、URL・クエリ・資格情報・ソース断片はレポートに含めない。

## ポリシー自体の診断

IDEのJSON機能が有効なとき、`csp-inspector.json` を開くと設定エラーや `policy` の見直し箇所を標準Inspectionで確認できる。設定エラーはコードの検査と同じ検証処理で検出し、最初に見つかったエラーを該当するキーや値に日英で表示する。

| ID | 種別 | 判定条件 |
| --- | --- | --- |
| CSPP001 | 設定上の問題 | 対応する既知のディレクティブが重複。大文字・小文字を区別せず、ブラウザーが無視する2回目以降を指摘する。 |
| CSPP002 | 設定上の問題 | 対応する既知のソースリストで `'none'` と別のソース式を併記。ソースの許可範囲自体はこの診断では評価しない。 |
| CSPP003 | 要確認 | 文字列評価に適用される `script-src`、またはそのフォールバックの `default-src` に `'unsafe-eval'` がある。 |
| CSPP004 | 要確認・判定不能 | インラインスクリプトまたはイベントハンドラーに実際に適用されるソースリストに `'unsafe-inline'` がある。nonce・hashの構文に合うソース式または `'strict-dynamic'` があれば指摘しない。nonce・hashらしい式の構文を確認できない場合は `reportUnknown: true` で判定不能を表示する。 |
| CSPP005 | 要確認 | `base-uri` がない。ベースURLを制限する必要があるか確認する。 |
| CSPP006 | 要確認 | `frame-ancestors` がない。ページを埋め込む必要がある相手を確認する。 |
| CSPP007 | 要確認 | 既知のディレクティブ名と1文字の違いまたは隣り合う2文字の入れ替えがあり、候補が1つに絞れる。 |
| CSPP008 | 要確認 | ソースリストに、引用符を付けるとキーワード・nonce・ハッシュの形式になる指定がある。意図したホスト名か確認する。 |

設定上の問題は警告、要確認と判定不能は弱い警告として表示する。設定の書き換えは提案せず、ポリシー値・URL・nonce・hashを診断メッセージに展開しない。確認対象は設定上のヘッダー値で、配信中のヘッダー、複数ポリシー、Report-Only、HTMLのmeta、個々のブラウザーの互換性は扱わない。専用の一括スキャンとHTMLレポートはコードとポリシーの衝突候補を引き続き扱う。

[CSP Level 3](https://www.w3.org/TR/CSP3/) · [ディレクティブの解析](https://www.w3.org/TR/CSP3/#parse-serialized-policy) · [Strict CSPの指針](https://www.w3.org/TR/CSP3/#strict-csp)

## 設定探索

対象ファイルの親ディレクトリからプロジェクトルートまで、最も近い `csp-inspector.json` を選択する。親子の設定は合成しない。不正な設定は親へフォールバックせず診断する。`exclude` のglobは選択した設定のディレクトリ基準とする。`vendor`、`node_modules`、`dist` はどの階層でも既定で除外する。ルートの設定に `includeDefaultExcluded` を指定すると、プロジェクト相対のglobに一致したパスをエディタとスキャンの対象に戻せる。省略時と空配列は既定の除外を適用する。対象に戻したファイルも最寄りのポリシーと `exclude` を使う。スキャン時の除外とIDEのコンテンツ境界は引き続き適用する。ネストした設定の `includeDefaultExcluded` は設定エラーとする。無効なルート設定からは例外を適用しない。探索範囲は正規化したローカルのパスに基づく。一括スキャンはプロジェクトルート内にあるIDEのコンテンツルートを対象にする。エディタでルート外のファイルを開いた場合は導入候補の検査を使う。シンボリックリンクの挙動は検証待ち。

## 受容済みの指摘

最寄りの設定の `acceptedFindings` は、設定済みポリシーが拒否した指摘に対するレビュー上の判断を記録する。設定相対パス、ルールID、行・列、ファイル全体のハッシュがすべて一致した指摘を受容済みとして表示する。CSPの判定上は拒否のままとする。エディタでは弱い警告、一括スキャンとレポートでは受容済みの指摘として確認できる。許可、導入候補、判定不能、設定エラーには適用しない。 [設定方法](SCAN_REPORT.md#受容済みの指摘を記録する)

## 設定例

```json
{
  "origin": "https://example.test",
  "policy": "default-src 'self'; script-src 'self'; style-src 'self'",
  "exclude": ["generated/**"],
  "reportUnknown": false
}
```

`origin` は任意。実行時に取得したポリシー、HTTPヘッダー、nonce等が必須な判定は自動取得しない。実サービスの秘密情報を設定やIssueに添付しない。

## MVP完了条件

- PhpStormとIntelliJ IDEAでインストールでき、サンプルの検出・非検出が期待値どおりである。
- 設定の有無・変更・不正、許可されたコード、判定不能、除外がテストされている。
- Inspect Codeでプロジェクトを検査できる。
- Gradleで再現可能なビルド、テスト、Plugin Verifierを通し、検証したIDEバージョンを明記する。
- セキュリティ上の限界、対応外のケースを公開前に明記する。

## 非目標

- ブラウザやCSPの完全なエミュレーション、実際のCSP適用やXSS防止の保証。
- 動的なCSPの自動発見、運用中のページへの能動的なアクセス・診断。
- レポート集約サービス、脆弱性スキャナー全般、CSPを緩める自動修正。

制約と既知の対応外事項は [README](../README.md#deliberate-limitations) を参照。
