# 配布手順

[利用者向けの導入例](LIBRARIES.md) · [Marketplace掲載手順](MARKETPLACE.md) · [署名付きプラグイン](RUST_CORE.md#署名付き配布候補の作成)

## 公開前

1. 変更はブランチからPRにし、対象コミット、公開者、公開名、バージョン、ライセンス、配布先を記録する。外部からの報告は[Issue](../CONTRIBUTING.md)で受け付け、添付コードをビルドや配布に取り込まない。
2. 共通のbuild、rust-core、installerと、変更に応じて走るJNI・Linux・配布物のテストを確認する。中止や未実行は成功と区別する。公開用認証はPRのテストに渡さない。
3. mainのクリーンな作業ツリーで、Rust 1.100.0とwasm32-unknown-unknown、Node.js 22以降、npm、TypeScript 5.9.3を用意する。依存取得後はオフラインで導入試験を行う。TypeScriptがPATHにない場合はTSCに実行ファイルの絶対パスを指定する。

```sh
git status --short
git rev-parse HEAD
export RUSTUP_TOOLCHAIN=1.100.0
rustup target add wasm32-unknown-unknown
cargo fetch --locked
cargo test --workspace --all-features --locked --offline
scripts/test-library-packages.sh
cargo publish -p csp-inspector-core --locked --dry-run
(cd target/library-packages && shasum -a 256 -c SHA256SUMS)
```

## 公開先ごとの判定

| 経路 | 提出対象 | 公開後の確認 |
| --- | --- | --- |
| [crates.io](https://doc.rust-lang.org/cargo/reference/publishing.html) | csp-inspector-core のみ。承認済みコミットでCargoが再生成するcrateを照合 | owner、版、配布物のSHA-256、docs.rsの表示、パス指定なしの新規プロジェクトで利用例を実行 |
| [npm](https://docs.npmjs.com/creating-and-publishing-scoped-public-packages/) | @akito_tsukahara/csp-inspector の検証済みtgz。ソースフォルダーはprivateを維持 | 配布元、版、dist.integrity、取得したtgz、JSとTypeScriptの利用例を確認 |
| GitHub Releases | 署名済みプラグインZIP、証明書、SHA256SUMS、更新一覧 | 再取得してハッシュ、署名、両IDEの導入と更新元を確認 |
| [Marketplace](https://plugins.jetbrains.com/docs/marketplace/uploading-a-new-plugin.html) | 同じ署名済みZIP。掲載資料は説明文と画像の入力に使う | 審査結果を記録し、掲載後に両IDEから検索・導入して配布元を確認 |

- Rustは同梱するソース、README、MITライセンスを確認する。リポジトリ外の共通fixtureが必要な統合テストは配布物から除外し、ワークスペースで実行する。CLI・JNI・Wasmのcrateは公開しない。
- npmではtgzの6ファイルを照合し、展開先からJSとTSを実行する。Wasmは同梱し、インストールスクリプトや実行時ダウンロードを使わない。公開権限と二要素認証を確認する。
- 各経路で公開と取得試験が完了した時点で、対応するREADME・サイトの導線とIssueを更新する。GitHub Pagesはmainで「Publish CSP Inspector site」を実行し、日英の導線と画像を確認する。未確認の経路を公開済みにしない。
- 認証情報、署名鍵、ワンタイムコード、利用者の設定や検証用の生ログを公開記録に残さない。

## 問題が見つかった場合

配布をいったん止め、影響範囲と回避策をIssueやリリースノートで知らせる。公開済みの版は差し替えず、修正版を新しいバージョンで出す。必要に応じて所有者が[Cargoのyank](https://doc.rust-lang.org/cargo/commands/cargo-yank.html)や[npmのdeprecate](https://docs.npmjs.com/deprecating-and-undeprecating-packages-or-package-versions/)を判断する。既存のロックファイルは自動で修正されない。IDE利用者には正常な署名済みZIPへの復帰手順を案内する。
