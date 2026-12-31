# JetBrains Marketplace 掲載案

表示名は **CSP Inspector**、プラグインIDは `dev.cspinspector`。概要は英語を先に掲載し、日本語の案内を添える。IDEと掲載ページの説明文は [plugin.xml](../src/main/resources/META-INF/plugin.xml) を使用する。

## 申請フォームの入力案

| 項目 | 内容 |
| --- | --- |
| Name / Plugin ID | CSP Inspector / `dev.cspinspector` |
| License / Source code | [MIT](../LICENSE) / [公開リポジトリ](https://github.com/AkitoTsukahara/csp-inspector) |
| Documentation | [English](https://github.com/AkitoTsukahara/csp-inspector/blob/main/docs/USER_GUIDE.md) · [日本語](https://github.com/AkitoTsukahara/csp-inspector/blob/main/docs/USER_GUIDE.ja.md) |
| Support | [GitHub Issues](https://github.com/AkitoTsukahara/csp-inspector/issues) |
| Vendor | 記述子は `CSP Inspector contributors`。申請アカウントの表示名、サイト、受信可能なメールアドレスは申請者の確認が必要。 |
| Privacy | コード解析とレポート生成はローカルで実行。プラグインは解析対象を外部送信しない。利用者がレポートを外部に共有するときの注意は[利用ガイド](USER_GUIDE.ja.md#aiエージェントに調査を依頼する)を参照。 |

[登録手順](https://plugins.jetbrains.com/docs/marketplace/uploading-a-new-plugin.html)に沿って、申請時にライセンス欄、公開リポジトリへのリンク、サポート窓口を再確認する。GitHub Releases用の証明書登録手順はMarketplaceの説明文に含めない。

## ロゴ

[ライトテーマ](../src/main/resources/META-INF/pluginIcon.svg) と [ダークテーマ](../src/main/resources/META-INF/pluginIcon_dark.svg) は40×40のSVG。案内サイトに合わせて、紺とミントの配色でCとチェックマークを組み合わせた。[JetBrainsのロゴ仕様](https://plugins.jetbrains.com/docs/intellij/plugin-icon-file.html) に従い、配布ZIP内の本体JARの `META-INF/` に両ファイルがあること、プラグイン一覧の40pxと詳細の80pxの両方で識別できることを確認する。

## Getting Started

1. Install CSP Inspector and open an HTML file. Start with the first-scan example for a single finding you can reproduce.
2. Add `csp-inspector.json` in the project root or the directory you want to check. Open an editor finding to see the applicable CSP directive.
3. Choose **Tools → CSP Inspector Scan and Report**. Scan a project, folder, or file and save an HTML, JSON, or SARIF report.
4. After a change, use the same scan conditions and select **Compare with JSON** to check which findings were resolved.

日本語の掲載案。HTMLを開いて診断を確認し、`csp-inspector.json` に検査したいポリシーを設定します。**Tools → CSP Inspector スキャンとレポート**から検査範囲を選び、結果を保存できます。修正後に同じ条件で再スキャンし、**JSONと比較**を選ぶと、解消した指摘を確認できます。

## メディア

PhpStorm 2026.3.2（PS-263.9005.83）で、合成サンプルの同じHTMLを使用した。最初に `onclick` が `script-src-attr 'none'` で拒否されることを確認し、JSONを保存した。イベント登録を既存の外部スクリプトの `addEventListener` に移してから、同じ条件で再スキャンし、解消1件を確認した。

| 画面 | キャプション |
| --- | --- |
| [エディタの `CSP002` と適用ディレクティブ](marketplace/editor.jpg) | Find the code that needs attention. |
| [一括スキャンで対象ファイルの判定と適用ディレクティブを確認](marketplace/scan.jpg) | Scan the scope you choose and save the findings locally. |
| [修正前のJSONとの比較で `CSP002` が解消](marketplace/comparison.jpg) | Rescan and see which findings were resolved. |

JPEGの原寸はエディタ2800×2000、一括スキャン1848×1172、差分1968×1046。推奨の1280×800に縦横比を合わせる際は、診断が読めるように切り出し範囲を確認する。比較画面にはスキャン時刻、エディタ画面には合成サンプルの一時ディレクトリ名が表示される。掲載時はギャラリーのプレビューで診断IDと判定の読みやすさを確認する。

## 公開前の確認

- 初回配布先はGitHub Releases。本体は[MIT](../LICENSE)（`Copyright (c) 2026 AkitoTsukahara`）。プラグインIDは `dev.cspinspector`、記述子のvendorは `CSP Inspector contributors`。Marketplace申請時に掲載名とサポート連絡先を確認する。 [公開準備 #2](https://github.com/AkitoTsukahara/csp-inspector/issues/2)
- [ソースコード](https://github.com/AkitoTsukahara/csp-inspector)と[不具合報告先](https://github.com/AkitoTsukahara/csp-inspector/issues)をログインせずに開けることを申請前に確認する。案内サイトのリンクはPages公開後に設定する。 [案内サイト #35](https://github.com/AkitoTsukahara/csp-inspector/issues/35)
- IntelliJ IDEA UltimateのBlade画面検証（[#34](https://github.com/AkitoTsukahara/csp-inspector/issues/34)）の状況と配布ZIPのバージョン・ライセンス収録・対象ビルド（261〜263）を確認し、公式Plugin Verifierの263系XML依存の状況を再確認する。 [互換性 #12](https://github.com/AkitoTsukahara/csp-inspector/issues/12)
- スクリーンショット、掲載文、承認済みZIPをそろえ、ユーザーが確認した版を申請する。 [審査基準](https://plugins.jetbrains.com/docs/marketplace/jetbrains-marketplace-approval-guidelines.html) [掲載ガイド](https://plugins.jetbrains.com/docs/marketplace/best-practices-for-listing.html)
