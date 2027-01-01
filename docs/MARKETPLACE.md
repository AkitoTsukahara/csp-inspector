# CSP Inspector の Marketplace 掲載準備

**未申請** · 対象は [v0.1.6](https://github.com/AkitoTsukahara/csp-inspector/releases/tag/v0.1.6) · [進捗 #41](https://github.com/AkitoTsukahara/csp-inspector/issues/41)

## 掲載原稿

| 入力欄 | 原稿と使い方 |
| --- | --- |
| Description | [英語・日本語のHTML](marketplace/description.html)を順番どおりに使用。冒頭の英語は “Find CSP issues while writing your code.” |
| Getting Started | [日英の手順](marketplace/getting-started.html)。設定、修正前のJSON保存、再スキャン、比較、ブラウザーでの動作確認までを案内。 |
| Media | 下記の英語版3枚を順番に登録する案。日本語版は日本語向けの案内にも利用できる。 |

[掲載ガイド](https://plugins.jetbrains.com/docs/marketplace/best-practices-for-listing.html)に沿って英語の要約を最初の40文字に収めた。既定の説明は配布ZIP内の[プラグイン記述子](../src/main/resources/META-INF/plugin.xml)から取得される。今回の原稿はMarketplaceの管理画面で編集するための案。採用する場合は説明の取得元を掲載ページに設定し、以降の更新で上書きされないことを確認する。既存の署名済みZIPは変更しない。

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

## 申請フォームの入力案

| 項目 | 内容 |
| --- | --- |
| Name / Plugin ID | CSP Inspector / `dev.cspinspector` |
| Vendor | 個人 `AkitoTsukahara`。公開版の記述子は `CSP Inspector contributors`。申請画面でプロフィールとの対応を確認する。 |
| Website | [English](https://akitotsukahara.github.io/csp-inspector/) · [日本語](https://akitotsukahara.github.io/csp-inspector/ja/) |
| Documentation | [User guide](https://github.com/AkitoTsukahara/csp-inspector/blob/main/docs/USER_GUIDE.md) · [利用ガイド](https://github.com/AkitoTsukahara/csp-inspector/blob/main/docs/USER_GUIDE.ja.md) |
| Support | [GitHub Issues](https://github.com/AkitoTsukahara/csp-inspector/issues) |
| License / Source code | [MIT](../LICENSE) · `Copyright (c) 2026 AkitoTsukahara` · [公開ソース](https://github.com/AkitoTsukahara/csp-inspector) |
| Distribution | 無料、一般公開。GitHub Releasesでの配布は継続。 |
| Tags | コード検査とWeb開発に該当するタグを申請時の候補から選択する。 |
| Privacy | 検査とレポート生成はローカルで実行。プラグインは解析対象を送信しない。利用者が外部へ共有する場合は、レポートの相対パスや診断内容を確認する。 |
| Logo | [ライト](../src/main/resources/META-INF/pluginIcon.svg) · [ダーク](../src/main/resources/META-INF/pluginIcon_dark.svg) の40×40 SVGを本体JARに収録。 |

## 申請までに残る作業

- [x] 個人名義、無料・一般公開、MIT、GitHub配布の継続を決定。
- [ ] **申請者の確認**　プロフィールと受信可能な連絡先を確認する。初回登録時に申請者がDeveloper Agreementを確認し、ライセンスとソースURLを登録する。メールアドレスは公開Issueに記載しない。[登録手順](https://plugins.jetbrains.com/docs/marketplace/uploading-a-new-plugin.html) · [審査基準](https://plugins.jetbrains.com/docs/marketplace/jetbrains-marketplace-approval-guidelines.html)
- [ ] **互換性**　対応宣言は261〜263系。Plugin Verifier 1.411はIntelliJ IDEA 261・262で互換。263系はPhpStorm・IntelliJ IDEAともにXML依存の解決失敗1件と互換性の指摘候補2件が残る。実行確認の記録とともに[Issue #12](https://github.com/AkitoTsukahara/csp-inspector/issues/12)で追跡し、修正版での再検証またはJetBrainsへの照会方針を決める。確認なく対応範囲を変更しない。
- [ ] **Blade**　PhpStormの画面とIntelliJ IDEAのfixtureは検証済み。IntelliJ IDEA Ultimateでの[画面確認 #34](https://github.com/AkitoTsukahara/csp-inspector/issues/34)は未完了。紹介文は対応する言語機能が必要なことを明記している。
- [ ] **申請の承認**　原稿、画像、対象バージョン、掲載先について所有者の最終確認を得る。候補はv0.1.6の署名済みプラグインZIP（SHA-256 `7654031e81b7001e8f42d0f56c96b53801bdc689eed61f289743a0c1e936cbe0`）。素材一式や秘密鍵はアップロード対象に含めない。

### 承認後にMarketplaceで確認すること

- [ ] 登録画面で対象製品、バージョン、ライセンス、ソース、タグ、サポート先を照合する。Mediaに画像を追加し、カードの冒頭、説明文の取得元、日英の改行とリンク、ギャラリーでの可読性を確認する。
- [ ] 審査結果を記録し、掲載後に両IDEでMarketplaceからの検索・インストールを確認する。GitHub Releasesの手動導入版との更新元の違いを確認し、[利用ガイド](USER_GUIDE.ja.md)に反映する。[署名の仕組み](https://plugins.jetbrains.com/docs/intellij/plugin-signing.html)
