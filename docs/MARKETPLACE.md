# CSP Inspector の Marketplace 掲載状況

**審査中** · 対象は [v0.1.6](https://github.com/AkitoTsukahara/csp-inspector/releases/tag/v0.1.6) · [進捗 #41](https://github.com/AkitoTsukahara/csp-inspector/issues/41)

2027年1月1日に [CSP Inspector](https://plugins.jetbrains.com/plugin/38071-csp-inspector) を申請し、バージョン画面で「Under review」を確認。Marketplaceでの公開前は申請者以外がページを開けない場合がある。現在のインストール方法は[GitHub Releasesからの導入](USER_GUIDE.ja.md)を参照。

## 申請時の表示と追加原稿

| 入力欄 | 原稿と使い方 |
| --- | --- |
| Description | [英語・日本語のHTML](marketplace/description.html)を順番どおりに使用。冒頭の英語は “Find CSP issues while writing your code.” |
| Getting Started | [日英の手順](marketplace/getting-started.html)。設定、修正前のJSON保存、再スキャン、比較、ブラウザーでの動作確認までを案内。 |
| Media | 下記の英語版3枚を順番に登録済み。日本語版は日本語向けの案内にも利用できる。 |

[掲載ガイド](https://plugins.jetbrains.com/docs/marketplace/best-practices-for-listing.html)に沿って英語の要約を最初の40文字に収めた。既定の説明は配布ZIP内の[プラグイン記述子](../src/main/resources/META-INF/plugin.xml)から取得される。申請時のプレビューには英語の説明と日本語の概要、日英の利用ガイド、Issueへのリンクが表示された。DescriptionとGetting Startedの編集ボタンは無効で、上記の追加原稿は未反映。編集可能になったら説明の取得元と、次回更新時に掲載文を維持する設定を確認する。

## スクリーンショットとキャプション

| 順序 | English | 日本語 |
| --- | --- | --- |
| 1 | [See which directive blocks both inline click handlers.](marketplace/editor-en.png) | [2つのボタンのクリック処理を拒否するディレクティブを確認。](marketplace/editor-ja.png) |
| 2 | [Review nine findings across four files and jump to the source.](marketplace/scan-en.png) | [4ファイルの指摘9件を一覧で確認し、該当コードへ移動。](marketplace/scan-ja.png) |
| 3 | [Compare scans to see two resolved findings and seven that remain.](marketplace/comparison-en.png) | [修正前後を比べて、解消した2件と残った7件を確認。](marketplace/comparison-ja.png) |

撮影環境はIntel Mac、PhpStorm 2026.3.2（PS-263.9005.83）、公開版v0.1.6、ダークテーマ。6枚とも1280×800のPNG。英語のIDEでプラグインの表示言語を切り替え、撮影専用のテストから実際のエディタとダイアログの表示領域を記録した。合成サンプル以外のコードや実ユーザーのパスは含まない。一覧は拒否された指摘に絞り、診断列を広げて撮影した。比較画面の時刻はスキャン時のもの。

1. 架空のメモアプリ「Draft Studio」の `index.html` を開く。`script-src-attr 'none'` による `CSP002` が13行23列と14行24列に表示される。
2. HTML 3ファイルとJavaScript 1ファイルをスキャンし、修正前のJSONを保存する。判定不能・除外・失敗は各0件。
3. 2つの `onclick` を削除し、同一オリジンの `draft.js` で `addEventListener` を使って登録する。ポリシーとスキャン条件を維持し、再スキャンしてJSONと比較する。解消2、継続7、新規0、比較不能0を日英で確認した。

## 申請情報と関連リンク

| 項目 | 内容 |
| --- | --- |
| Name / Plugin ID | CSP Inspector / `dev.cspinspector` |
| Vendor | 個人 `AkitoTsukahara`。公開版の記述子は `CSP Inspector contributors`。 |
| Website | [English](https://akitotsukahara.github.io/csp-inspector/) · [日本語](https://akitotsukahara.github.io/csp-inspector/ja/) |
| Documentation | [User guide](https://github.com/AkitoTsukahara/csp-inspector/blob/main/docs/USER_GUIDE.md) · [利用ガイド](https://github.com/AkitoTsukahara/csp-inspector/blob/main/docs/USER_GUIDE.ja.md) |
| Support | [GitHub Issues](https://github.com/AkitoTsukahara/csp-inspector/issues) |
| License / Source code | [MIT](../LICENSE) · `Copyright (c) 2026 AkitoTsukahara` · [公開ソース](https://github.com/AkitoTsukahara/csp-inspector) |
| Distribution | 無料、一般公開。GitHub Releasesでの配布は継続。 |
| Tags | Inspection、Security、Static Analysis |
| Privacy | 検査とレポート生成はローカルで実行。[プライバシー方針](../PRIVACY.md)で取り扱う情報・通信・共有時の注意を案内する。 |
| Security and support | [報告手順](../SECURITY.md)と[サポート方針](../SUPPORT.md)。入口は Issues。 |
| Logo | [ライト](../src/main/resources/META-INF/pluginIcon.svg) · [ダーク](../src/main/resources/META-INF/pluginIcon_dark.svg) の40×40 SVGを本体JARに収録。 |

## 申請記録

- 署名済みのGitHub Releases版 `csp-inspector-0.1.6.zip` をStableに提出。SHA-256 は `7654031e81b7001e8f42d0f56c96b53801bdc689eed61f289743a0c1e936cbe0`。
- 管理画面でPlugin ID、MIT、ソースURL、無料配布、バージョン、対応範囲 `261.0 — 263.*` を確認。英語版の実画面3枚は保存後に再読み込みして順序を照合した。
- [Marketplaceの検証一覧](https://plugins.jetbrains.com/plugin/38071-csp-inspector/versions#verification-results) にIntelliJ IDEAの自動検査と、追加依頼したPhpStorm 2026.3.2の検査が登録された。検査結果と掲載承認は別に追跡する。

## 引き続き確認すること

- [ ] ローカルのPlugin Verifier 1.411はIntelliJ IDEA 261・262で互換。263系では両IDEにXML依存の解決失敗1件と互換性の指摘候補2件が残る。[Marketplaceの検査4件](https://github.com/AkitoTsukahara/csp-inspector/issues/12#issuecomment-8276032195)はすべて互換。ローカルでの再検証を継続する。
- [ ] BladeはPhpStormの画面とIntelliJ IDEAのfixtureで検証済み。IntelliJ IDEA Ultimateの[画面確認 #34](https://github.com/AkitoTsukahara/csp-inspector/issues/34)を継続する。
- [ ] 編集可能になったら日英の追加原稿と、Documentation URL、Bugtracker、著作権表記を登録し、プレビューで確認する。
- [ ] 審査結果を記録し、掲載後に両IDEで検索・インストール・更新元を確認する。GitHub Releases版と併せて[利用ガイド](USER_GUIDE.ja.md)を更新する。

[登録手順](https://plugins.jetbrains.com/docs/marketplace/uploading-a-new-plugin.html) · [審査基準](https://plugins.jetbrains.com/docs/marketplace/jetbrains-marketplace-approval-guidelines.html) · [署名の仕組み](https://plugins.jetbrains.com/docs/intellij/plugin-signing.html)

プライバシー・セキュリティ報告・サポートのリンクは掲載用原稿に追加する。審査中のZIPは変更せず、掲載情報が編集可能になった時点で管理画面の反映・表示を確認する。
