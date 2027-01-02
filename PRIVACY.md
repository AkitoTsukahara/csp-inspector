# Privacy and data handling / プライバシーとデータの取り扱い

CSP Inspector · Last updated / 更新日: 2027-01-02

[日本語](#日本語) · [Security reporting](SECURITY.md) · [Support](SUPPORT.md)

## Product data and network use

- **IDE and CLI:** Read the selected project files, nearest CSP configuration and static observations locally. The Rust core (including JNI) and Kotlin fallback evaluate these inputs without contacting the application's servers. The Rust/Node.js library evaluates inputs supplied by the caller. It does not discover project files or request a deployed CSP.
- **Reports and settings:** HTML, JSON and SARIF reports are written locally at the user's request. Reports include relative file/configuration paths, positions, rule IDs, verdicts, directives and diagnostic messages. They omit raw source, policy values, nonce values and the inspected raw URLs. A relative path or finding can still reveal project information. Accepted findings use a file hash and location in the local configuration; those settings and exports remain under the holder's control.
- **Network and telemetry:** The documented inspection and reporting flow does not send project data or use telemetry. Installation and update checks may contact GitHub or JetBrains. Uploading SARIF to a CI platform, or giving reports/source to a coding agent, is a separate action controlled by the user.

The documented project tools do not submit analysis inputs to a project-operated collection service. This statement covers this project, not the behavior of the caller, hosting provider, IDE, registry, other plugins, CI platform or external service.

## Website, feedback and retention

The project's GitHub Pages site serves static guidance and a demo using fixed illustrative data. The site's own scripts do not send demo inputs or implement analytics tracking. Opening external links or downloading/installing/updating software can contact third-party services, whose data handling and access logging are governed by their own policies. See [GitHub's privacy statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement).

Local inputs, reports, configurations, caches and copies made by your environment remain under your control; this project has no central retention period for them. Delete or restrict access to those files and review caller/IDE/CI logging settings. GitHub Issues are public; submissions, account names and comments are processed and retained by GitHub, and copies may persist after removal. Contact the maintainers through [Issues](https://github.com/AkitoTsukahara/csp-inspector/issues/new/choose) without disclosing sensitive information. Changes to this policy are recorded in the repository history.

## 日本語

### 製品が扱う情報と通信

- **IDE・CLI:** 選択したプロジェクトのファイル、最寄りのCSP設定、静的に抽出した情報をローカルで読み取ります。Rustコア（JNIを含む）とKotlinフォールバックは対象アプリのサーバーへ問い合わせず判定します。Rust・Node.jsライブラリは呼び出し元から受け取った入力を判定し、ファイル探索や配信中CSPの取得は行いません。
- **レポート・設定:** HTML・JSON・SARIFは利用者の操作でローカルに保存されます。相対ファイル・設定パス、位置、ルールID、判定、ディレクティブ、診断文を含みますが、ソース本文、ポリシー値、nonce、検査対象の生URLは除外します。相対パスや診断でも機密情報になり得ます。受容済みの指摘にはローカル設定内のファイルハッシュと位置を使用します。
- **通信・テレメトリ:** 文書化された検査・レポート生成の経路ではプロジェクトデータを送信せず、テレメトリを利用しません。インストール、更新確認ではGitHubやJetBrainsへの通信が生じ得ます。CIへのSARIFアップロードやAIエージェントへのレポート・コードの共有は利用者が別途管理してください。

文書化された本プロジェクトのツールは解析入力を開発者が運営する収集サービスに送信しません。呼び出し元、ホスティング提供者、IDE、レジストリ、他プラグイン、CIや外部サービスの動作までは対象としません。

### 紹介サイト、問い合わせ、保存期間

GitHub Pagesの紹介サイトは静的な利用ガイドと固定の合成データによるデモを提供します。サイト独自のスクリプトはデモ入力の送信やアクセス解析用のトラッキングを行いません。外部リンクの閲覧、ダウンロード、導入、更新では第三者のサービスへ通信する場合があります。アクセスログ等の取り扱いはそのサービスの方針に従います。[GitHubのプライバシー方針](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement)も参照してください。

手元の入力、レポート、設定、キャッシュ、利用環境が作ったコピーは利用者が管理するため、本プロジェクトによる中央保管期間の設定はありません。ファイルの削除やアクセス制限、呼び出し元・IDE・CIのログ設定の確認を行ってください。GitHub Issuesは公開され、投稿内容・アカウント名・コメントはGitHub上で取り扱われ、削除後も複製が残り得ます。機密事項は記入せず[Issues](https://github.com/AkitoTsukahara/csp-inspector/issues/new/choose)からお問い合わせください。方針の変更はリポジトリ履歴で確認できます。

[Specification](docs/SPEC.md) · [Report format](docs/SCAN_REPORT.md) · [User guide](docs/USER_GUIDE.md)
