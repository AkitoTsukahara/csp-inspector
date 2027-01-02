# Security reporting / セキュリティ報告

[日本語](#日本語)

## Report through GitHub Issues

Use the [security report form](https://github.com/AkitoTsukahara/csp-inspector/issues/new?template=security.yml) in GitHub Issues as the single entry point. **Issues are public.** The initial issue should contain only a safe summary, affected component/version, environment and whether private follow-up is needed. Do not post exploit steps or undisclosed vulnerability details. Never attach source code, real CSP headers or policy values, nonces, raw URLs, private paths or project archives, credentials or other identifiable data.

The maintainer may arrange a suitable private follow-up if needed; use only synthetic data and do not disclose the details until the channel is agreed. Do not test against systems without authorization. We investigate and coordinate fixes and disclosure as capacity permits. Fixes target current main; no supported older release line or guaranteed response/fix time is promised.

Static findings do not prove runtime CSP behavior or the absence of vulnerabilities. UNKNOWN and failed/skipped files are not successful checks. Test the deployed policy in a browser. See [privacy](PRIVACY.md) and the supported scope.

## 日本語

[セキュリティ報告フォーム](https://github.com/AkitoTsukahara/csp-inspector/issues/new?template=security.yml)（GitHub Issues）を統一窓口とします。**Issueは公開されます。** 初回の投稿には公開して差し支えない概要、対象・バージョン、利用環境と、非公開の追加連絡が必要かどうかのみを記入してください。未修正の脆弱性の詳細や悪用手順は記載しないでください。ソースコード、実際のCSPヘッダー・設定値、nonce、生URL、非公開パス、プロジェクト一式、認証情報、個人を特定できる情報は添付しないでください。

必要に応じてメンテナーと非公開の連絡方法を調整します。連絡方法が決まるまで詳細は共有せず、再現には合成データを使用してください。許可のないシステムでの検証は行わないでください。調査、修正と公開時期は対応可能な範囲で調整します。修正は現在のmainが対象で、旧版のサポートや応答・修正期限は保証しません。

静的な指摘は実行時のCSP挙動や脆弱性がないことを保証しません。UNKNOWN、検査失敗・除外は合格ではありません。配信されたポリシーをブラウザーで確認してください。 [プライバシー方針](PRIVACY.md)と対応範囲もご確認ください。
