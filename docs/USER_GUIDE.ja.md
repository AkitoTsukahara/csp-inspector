# CSP Inspector 利用ガイド

[English](USER_GUIDE.md) · [プロジェクトの README](../README.ja.md)

CSPを導入する前の棚卸しや、設定済みのポリシーに合わせて修正する箇所の確認に使えます。エディタと一括スキャンは同じルールで検査します。

## インストールと更新

### 署名済みZIPのインストール（0.1.6）

1. [GitHub Releasesのv0.1.6](https://github.com/AkitoTsukahara/csp-inspector/releases/tag/v0.1.6) から `csp-inspector-0.1.6.zip`、`csp-inspector-signing-cert.pem`、`SHA256SUMS` を入手します。ZIPは展開しません。
2. ZIPと証明書のチェックサムを照合します。自己署名証明書を登録する前に、証明書のSHA-256フィンガープリントも信頼できる場所から入手した本ガイドの値と照合してください。不一致があれば作業を中止します。macOSでは3ファイルの保存先で次のコマンドを実行します。

```sh
shasum -a 256 -c SHA256SUMS
openssl x509 -in csp-inspector-signing-cert.pem -noout -fingerprint -sha256
```

```text
16:CC:06:60:AB:42:4A:8F:3F:83:6C:26:BD:64:A0:64:24:C4:D2:58:46:02:04:D3:CD:E7:3E:00:EA:A7:9F:FB
```

3. **Settings → Plugins → 歯車 → Manage Plugin Certificates** で `csp-inspector-signing-cert.pem` を登録します。[JetBrainsの証明書登録手順](https://plugins.jetbrains.com/docs/intellij/plugin-signing.html#using-self-signed-certificates)
4. 歯車メニューの **Install Plugin from Disk** からZIPを選び、案内があればIDEを再起動します。

[手元でビルドした開発版](../README.ja.md#インストールして試す)は、手順4で自分が作成したZIPを選びます。配布用証明書の登録は不要です。

### 対応環境と更新

対応ビルド範囲は261〜263系です。HTMLはIDEのHTML機能を使います。JavaScriptとTypeScriptはIDEのJavaScriptプラグイン、BladeはJetBrainsのBlade機能が必要です。IntelliJ IDEAでBladeを使うにはUltimateとPHP・Bladeプラグインを有効にしてください。検証したIDEと既知のVerifierの制約は [検証記録](DEVELOPMENT.md#plugin-verifier-1411での互換性検証) を参照してください。

**Settings → Plugins → 歯車 → Manage Plugin Repositories** で **+** を押し、次のURLを一度登録してください。

`https://github.com/AkitoTsukahara/csp-inspector/releases/latest/download/updatePlugins.xml`

ZIPからインストールすると、IDEに更新元が未設定と表示されることがあります。**Installed → CSP Inspector → Additional Info → Updates from** で登録した更新元を選びます。歯車メニューの **Update Plugins Automatically** を有効にすると、次回からIDEが互換版を取得し、再起動時に適用します。 [JetBrainsのプラグイン更新手順](https://www.jetbrains.com/help/idea/managing-plugins.html#update-plugins)

同じバージョン番号の0.1.6検証版をお使いの場合は、正式版のZIPを **Install Plugin from Disk** で入れ直してください。

## 最初のスキャン

1. [examplesフォルダー](../examples/) をプロジェクトとして開き、`index.html` の診断を確認します。
2. **Tools → CSP Inspector スキャンとレポート** を開きます。ファイルまたはフォルダーを指定できます。空欄にするとプロジェクトをスキャンします。
3. 指摘を選び、Enterまたは **ソースを開く** で移動します。手元で読むならHTML、次回の結果と比べるならJSONで保存します。
4. 一件だけ試す場合は、[最初のCSP指摘を直す](SCAN_REPORT.md#最初の指摘を修正する)の手順で、インラインイベントハンドラを修正します。

## プロジェクトのCSPを設定する

プロジェクトルート、または対象ファイルの親フォルダーに `csp-inspector.json` を作ります。ファイルに最も近い設定が適用され、子フォルダーの設定は独立して使われます。検査したい単一のCSPヘッダー値を記入します。`'self'` の確認が必要な場合は、アプリケーションのオリジンも指定できます。

```json
{
  "policy": "default-src 'self'; script-src-attr 'none'",
  "origin": "https://example.test",
  "exclude": ["generated/**"],
  "reportUnknown": true
}
```

- `exclude` は、その設定ファイルを置いたフォルダーからの相対globです。スキャン画面で入力する除外globはプロジェクトルートが基準です。
- `vendor`、`node_modules`、`dist` は既定で除外されます。管理対象のファイルを戻す場合は、ルート設定の `includeDefaultExcluded` を使用します。
- 設定ファイルをエディタで開くと、記入ミスや検討すべきポリシー設定が表示されます。設定のエラーを修正して保存し、一括スキャンを実行し直してください。 [設定の仕様](SPEC.md#設定探索)

## 診断を読み、修正前後を比べる

| 判定 | 確認すること |
| --- | --- |
| 拒否 | 診断に示されたコードとCSPディレクティブを確認します。 |
| 導入候補 | 厳格なCSPを導入するときに変更が必要になりそうな箇所です。 |
| 判定不能 | 診断に示された確認手順に沿って、生成されたHTMLや実行時の値を調べます。`reportUnknown` を有効にすると個別の位置を表示できます。 |
| 受容済み | 最寄りの設定に記録したレビュー判断を確認します。対象ファイルを編集したら、再レビューします。 |
| 検査失敗 | ファイルや設定の読み込みなど、表示された原因を確認して再スキャンします。 |

診断言語は **Settings → Tools → CSP Inspector** から、IDEに合わせるか、英語・日本語を選択できます。

修正前の結果をJSONで保存し、変更後に同じ範囲・拡張子・除外条件で再スキャンします。結果画面で **JSONと比較** を選び、前回のレポートを指定します。新規・解消・継続・比較不能の分類と、スキャン条件の違いを確認してください。指摘の移動や入れ替わりが考えられる場合は、前後のコードも確認します。 [差分比較と受容済みの指摘](SCAN_REPORT.md)

## AIエージェントに調査を依頼する

同じプロジェクトを開いたエージェントに [読み取り専用のレビュー依頼文](../site/ja/csp-review.md) を渡すと、ルールIDと位置を基に調査や改善案を依頼できます。提案の内容と範囲を確認したうえで修正し、再スキャンで変化を確かめます。

HTML・JSON・SARIFは手元に保存されます。レポートにはプロジェクト相対のファイルパス、位置、診断が含まれます。外部サービスと共有する前に、共有できるレポートとファイルを確認し、エージェントのファイルアクセスや通信を調査に必要な範囲に絞ってください。

## うまくいかないとき

- **エディタに診断が出ない** — **Settings → Editor → Inspections → Security** のCSP検査と言語プラグインを確認します。CSP設定がある場合は、対象ファイルに適用される最寄りの設定が有効かも確認します。
- **スキャンに含まれないファイルがある** — 対象範囲、拡張子、除外条件を確認します。対象はプロジェクトルート内にあるIDEのコンテンツルートです。
- **設定変更が反映されない** — `csp-inspector.json` を保存して再スキャンします。IDEの外で編集した場合は、ディスクから再読み込みします。
- **レポートを保存できない** — 書き込み可能なフォルダーに新しい名前で保存します。既存レポートは保持されます。

ルールや対応範囲は [製品仕様](SPEC.md) を参照してください。不具合を報告するときは、IDEのビルド番号、プラグインのバージョン、ルールID、機密情報を含まない再現例を添えてください。 [GitHub Issues](https://github.com/AkitoTsukahara/csp-inspector/issues)
