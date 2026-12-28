# JetBrains Marketplace 掲載案

表示名は **CSP Inspector**、プラグインIDは `dev.cspinspector`。概要は英語を先に掲載し、日本語の案内を添える。IDEと掲載ページの説明文は [plugin.xml](../src/main/resources/META-INF/plugin.xml) を使用する。

## Getting Started

1. Install CSP Inspector and open an HTML file. Start with the first-scan example for a single finding you can reproduce.
2. Add `csp-inspector.json` in the project root or the directory you want to check. Open an editor finding to see the applicable CSP directive.
3. Choose **Tools → CSP Inspector Scan and Report**. Scan a project, folder, or file and save an HTML, JSON, or SARIF report.
4. After a change, use the same scan conditions and select **Compare with JSON** to check which findings were resolved.

日本語の掲載案。HTMLを開いて診断を確認し、`csp-inspector.json` に検査したいポリシーを設定します。**Tools → CSP Inspector スキャンとレポート**から検査範囲を選び、結果を保存できます。修正後に同じ条件で再スキャンし、**JSONと比較**を選ぶと、解消した指摘を確認できます。

## メディア

合成サンプルの同じHTMLを使い、実IDEで以下の3画面を収録する。解像度は掲載ガイドの推奨を確認し、診断IDと状態が読める幅を確保する。

| 画面 | キャプション |
| --- | --- |
| エディタに表示した `CSP002` と適用ディレクティブ | Find the code that needs attention. |
| 一括スキャンの対象ファイルと結果一覧 | Scan the scope you choose and save the findings locally. |
| 修正前のJSONとの比較で `CSP002` が「解消」 | Rescan and see which findings were resolved. |

## 公開前の確認

- 作者・連絡先・本体ライセンス・公開範囲を確認する。OSSとして掲載する場合は一般利用者がアクセスできるソースコードへのリンクを用意する。 [公開準備 #2](https://github.com/AkitoTsukahara/csp-inspector/issues/2)
- サイトと不具合報告先のリンクは公開範囲に応じて設定する。 [案内サイト #35](https://github.com/AkitoTsukahara/csp-inspector/issues/35)
- 配布ZIPのバージョン・ライセンス収録・対象IDEを確認し、公式Plugin Verifierの263系XML依存の状況を再確認する。 [互換性 #12](https://github.com/AkitoTsukahara/csp-inspector/issues/12)
- スクリーンショット、掲載文、承認済みZIPをそろえ、ユーザーが確認した版を申請する。 [審査基準](https://plugins.jetbrains.com/docs/marketplace/jetbrains-marketplace-approval-guidelines.html) [掲載ガイド](https://plugins.jetbrains.com/docs/marketplace/best-practices-for-listing.html)
