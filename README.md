# CSP Inspector

Find the code you need to review when introducing or maintaining Content Security Policy in PhpStorm and IntelliJ IDEA. See findings while editing, scan a whole project, and compare the results after a change.

**[Documentation (installation, quickstart, configuration and usage)](https://akitotsukahara.github.io/csp-inspector/docs/)** · [Website](https://akitotsukahara.github.io/csp-inspector/) · [User guide](docs/USER_GUIDE.md) · [日本語](README.ja.md) · [Release notes](docs/releases/0.1.6.md)

| What do you want to do? | Get started |
| --- | --- |
| Find issues as you edit | [Download the signed plugin](https://github.com/AkitoTsukahara/csp-inspector/releases/tag/v0.1.6) · [Fix your first finding](https://akitotsukahara.github.io/csp-inspector/first-scan/) |
| Run checks in CI | [Rust CLI and SARIF output](docs/NATIVE_CLI.md) |
| Evaluate CSP in your own tools | [crates.io](https://crates.io/crates/csp-inspector-core/0.1.6) · [npm](https://www.npmjs.com/package/@akito_tsukahara/csp-inspector/v/0.1.6) · [Rust API](https://docs.rs/csp-inspector-core/0.1.6/csp_inspector_core/) · [Rust and Node.js examples](docs/LIBRARIES.md) · [Distribution status](https://github.com/AkitoTsukahara/csp-inspector/issues/173) |

[![PhpStorm scan results with the rule, source location and directive for each finding](docs/marketplace/scan-en.png)](https://akitotsukahara.github.io/csp-inspector/#screens)

## Try CSP Inspector

1. Download [CSP Inspector 0.1.6](https://github.com/AkitoTsukahara/csp-inspector/releases/tag/v0.1.6) and [verify the files and add the signing certificate](docs/USER_GUIDE.md#install-and-update). Open **Settings → Plugins → gear → Install Plugin from Disk**, choose the ZIP, and restart if prompted.
2. Open [examples](examples/) as a project. In `index.html`, check the highlights under **Security → Content Security Policy**.
3. Run **Tools → CSP Inspector Scan and Report**. Jump to a finding, save an offline HTML report or [fix one finding](docs/USER_GUIDE.md#fix-one-finding) and compare the results using JSON.

The signed ZIP uses the [Rust core](docs/RUST_CORE.md) on supported platforms and falls back to Kotlin if loading fails. To try the Kotlin implementation from source, run `./gradlew buildPlugin` with JDK 21 and install the ZIP from `build/distributions/`.

## Supported IDEs and files

CSP Inspector declares compatibility with IDE builds 261–263. It checks HTML, JavaScript and TypeScript when the IDE’s JavaScript support is available, and Blade when the corresponding JetBrains plugins are enabled. The Gradle build targets IntelliJ IDEA 2026.1. PhpStorm and IntelliJ IDEA 2026.3.2 were used for installation, scan and HTML export verification.

JetBrains Marketplace’s Plugin Verifier 1.411 rated v0.1.6 compatible with PhpStorm 2026.3.2 and IntelliJ IDEA 2026.3.2, 2026.2.7 and 2026.1.5.3. Local checks still report an unresolved `com.intellij.modules.xml` dependency on build 263. The [verification record](docs/DEVELOPMENT.md#plugin-verifier-1411での互換性検証) lists the IDE builds, results and cause.

## What it checks

| Rule | Target | Directive / fallback |
| --- | --- | --- |
| CSP001 | Inline classic/module script | script-src-elem → script-src → default-src |
| CSP002 | HTML event-handler attributes, including window handlers on `body` and `frameset` | script-src-attr → script-src → default-src |
| CSP003 | `javascript:` navigation in links, frames, and form submissions | script-src-elem → script-src → default-src |
| CSP004 | String argument to the built-in `eval` | script-src → default-src |
| CSP005 | Direct built-in `Function` call or construction | script-src → default-src |
| CSP006 | String argument to the built-in `setTimeout` or `setInterval` | script-src → default-src |
| CSP007 | Inline CSS style block | style-src-elem → style-src → default-src |
| CSP008 | Inline style attribute | style-src-attr → style-src → default-src |
| CSP009 | Script src | script-src-elem → script-src → default-src |
| CSP010 | Stylesheet link href | style-src-elem → style-src → default-src |
| CSP011 | Image src | img-src → default-src |
| CSP013 | Frame src (not srcdoc) | frame-src → child-src → default-src |
| CSP014 | Static absolute HTTP(S) destination of browser `fetch` | connect-src → default-src |

Rules CSP004–006 inspect string compilation in direct calls in `.js`, `.mjs`, `.cjs`, `.jsx`, `.ts`, and `.tsx` files. Calls through browser globals such as `self.setTimeout` are inspected when the IDE resolves them to the built-in. Calls to shadowing definitions are skipped, while ambiguous references or arguments that may be strings are reported as unknown according to `reportUnknown`. [CSP Level 3 string compilation](https://www.w3.org/TR/CSP3/#can-compile-strings)

The HTML inspection also checks calls inside inline scripts and standard event attributes in HTML and Blade when JavaScript support is enabled. Editor diagnostics and batch reports use positions in the original file. [Embedded JavaScript coverage](docs/SPEC.md#テンプレート内のjavascript)

CSP014 inspects the initial destination of direct calls to the browser's built-in `fetch` with a quoted absolute HTTP(S) URL. Relative URLs and dynamic arguments are unknown when a connection directive applies. Calls such as `window.fetch` are included when the IDE resolves them to the browser declaration. Aliases, XHR, WebSocket and redirect destinations are outside this scope. The editor, batch scan and all report formats share the same decision. [CSP Level 3 connect-src](https://www.w3.org/TR/CSP3/#directive-connect-src) · [Fetch Standard](https://fetch.spec.whatwg.org/#dom-request)

## Review the policy

Open `csp-inspector.json` to review it in the editor. The **Content Security Policy: policy configuration** inspection highlights invalid configuration keys and values, ignored duplicate directives, and CSP settings to review. Message language follows CSP Inspector preferences. [Policy review rules](docs/SPEC.md#ポリシー自体の診断)

## Run locally

Prerequisites: JDK 21, network access for first dependency download, Git (optional).

```sh
./gradlew test
./gradlew runIde
```

Open the development IDE (a new isolated instance) and open either the repository root or the **examples** directory as a project. Open `examples/index.html` (or `index.html` in the examples project) to see expected warnings. The example deliberately includes policy-conflicting code; it is a static test fixture, not a deployable web app.

To inspect a project, use **Code → Inspect Code** and select the Content Security Policy inspection under Security. Enable/disable it in Settings → Editor → Inspections.

```sh
./gradlew buildPlugin
./gradlew verifyPlugin
```

The plugin archive is produced in `build/distributions/`. It can be installed from disk through Settings → Plugins → gear icon → Install Plugin from Disk. Verify compatibility for each IDE before claiming support.

### Automated local installation (macOS)

From Terminal.app or another terminal that is not hosted by the target IDE, run:

```sh
scripts/install-local-plugin.sh
```

The script runs tests and `buildPlugin`, validates the generated archive's plugin ID, version and IDE build range, asks a running PhpStorm to quit normally, backs up the existing CSP Inspector plugin under `.local-plugin-backups/`, installs the new files, restarts PhpStorm and confirms the loaded version in `idea.log`. If a save dialog keeps PhpStorm open, the script stops before changing plugin files. Use `--dry-run` to perform build and validation only. To restore a backup, quit the IDE, move the current CSP Inspector folder out of the plugins directory, move the printed backup folder back to its original location, then launch the IDE.

IntelliJ IDEA can be selected with `--ide idea`; use `--app PATH` or `--plugins-dir PATH` for nonstandard installations. Run `scripts/install-local-plugin.sh --help` for all options. The plugins directory follows JetBrains' [documented macOS location](https://www.jetbrains.com/help/phpstorm/directories-used-by-the-ide-to-store-settings-caches-plugins-and-logs.html) and honors `idea.plugins.path` when it is set in the application or IDE configuration properties.

## Install and update in the IDE

In **Settings → Plugins → gear → Manage Plugin Repositories**, click **+** and add this URL once.

`https://github.com/AkitoTsukahara/csp-inspector/releases/latest/download/updatePlugins.xml`

After a ZIP install the IDE may report an unknown update source. Select the registered repository under **Installed → CSP Inspector → Additional Info → Updates from**.

Enable **Update Plugins Automatically** in the Plugins gear menu to have the IDE download compatible updates and apply them on the next restart. Use **Check for Updates** from the IDE menu on macOS to check immediately. If the repository is unavailable, use **Settings → Plugins → gear → Install Plugin from Disk** with the newer compatible ZIP from your distributor, then restart. Installing an update over the existing plugin preserves its preferences.

[JetBrains plugin update settings](https://www.jetbrains.com/help/idea/managing-plugins.html#update-plugins) · [Preparing a custom repository](docs/DEVELOPMENT.md#配布版の更新リポジトリ)

## Diagnostic preferences

Open **Settings → Tools → CSP Inspector**. Diagnostics follow the IDE display language by default, with English as the fallback for unsupported languages. You can explicitly select English or Japanese. Enable "Emphasize adoption candidates" to highlight adoption candidates as warnings rather than weak warnings; these are not configured-policy violations. Unknown verdicts remain weak warnings. Preferences are local to the IDE, not stored with the project CSP.

Use **Tools → CSP Inspector Scan and Report** to scan the project, a folder, or a file. Select supported file extensions and optional exclusion globs, then browse findings, jump to source, or save an HTML, JSON, or SARIF report locally. Suggested filenames include the scan start time in UTC and receive a number when the name is already in use. The IDE offers HTML extensions and adds JavaScript and TypeScript extensions when the bundled language plugin is enabled. [Scan and report](docs/SCAN_REPORT.md)

For CI, the [Rust CLI](docs/NATIVE_CLI.md) scans UTF-8 HTML, JavaScript and TypeScript with file-level name resolution. Use a headless IDE with the relevant language plugins for Blade or project-wide type resolution. Both options read accepted findings from the nearest configuration and save SARIF locally. [Headless SARIF setup](docs/SCAN_REPORT.md#ciでsarifを生成する)

Record reviewed findings in `acceptedFindings` in the nearest `csp-inspector.json`. Accepted findings remain visible in the editor and reports. Editing the source invalidates the acceptance, and the CI gate counts only unaccepted blocks. [Accepted findings](docs/SCAN_REPORT.md#受容済みの指摘を記録する)

To compare two scans, save the first as JSON and choose **Compare with JSON** from the next scan's results. The comparison shows new, resolved, continued and unconfirmed findings, with totals by file and rule and a separate view for differences in scan conditions. [Comparison behavior](docs/SCAN_REPORT.md#差分比較)

To try a focused example, [fix your first CSP finding](docs/SCAN_REPORT.md#最初の指摘を修正する). For a read-only review, use the [coding agent prompt](site/csp-review.md).

## Configure a project

Add `csp-inspector.json` at the project root or in a directory containing the files to which it applies:

```json
{
  "origin": "https://example.test",
  "policy": "default-src 'self'; script-src 'self'; style-src 'self'",
  "exclude": ["generated/**"],
  "reportUnknown": false
}
```

- `policy` is a single CSP header **value**, not the full header line.
- `origin` is optional; it is the protected document's HTTP(S) origin, without a path, credentials, query or fragment.
- `exclude` contains glob patterns relative to the selected configuration’s directory.
- CSP Inspector excludes `vendor`, `node_modules`, and `dist` by default. To scan files your project maintains in these directories, add `"includeDefaultExcluded": ["dist/maintained/**"]` to the project-root `csp-inspector.json`. These globs are project-relative and apply to the editor and batch scan. Explicit exclusions and the IDE's project content boundaries still apply.
- `reportUnknown` optionally shows weak warnings for cases that cannot be determined statically. Defaults to false.
- For each file, the closest ancestor directory containing `csp-inspector.json` wins, searching up to and including the project root. Parent and child configurations are not merged. Configurations from sibling directories or ancestors above the project root are not searched.
- With no config, inline code and supported string evaluation are checked as strict-CSP adoption candidates, shown as weak warnings by default. No external allowlist is assumed.
- Invalid config, including duplicate or unknown fields, disables checks for the file and reports a configuration warning with a reason (without echoing policy or other raw values); it is not silently replaced by the baseline.
- The development build refreshes open editor diagnostics when `csp-inspector.json` is saved. If a change made outside the IDE has not appeared, use File → Reload All from Disk. Run the batch scan again to get updated results.

## Deliberate limitations

- This is analysis against the supplied single policy, not necessarily the policy deployed to browsers. Multiple policies, report-only policies, redirects, CSP meta tags, and framework/server-generated policies are not discovered.
- Static HTTP(S) URLs are checked against exact and wildcard hosts, ports, and literal path expressions. A path ending in `/` matches a directory prefix. The check uses the starting URL. Browser-dependent path normalization, object URLs, some scheme upgrades, and unrecognized expressions may yield UNKNOWN. [CSP host and path matching](https://www.w3.org/TR/CSP3/#host-part-match)
- The core can match a known literal nonce/hash. The PSI adapter does not claim hash mismatch for raw HTML blocks or attributes, since rendered bytes may differ. It does not verify nonce randomness or generation.
- Under `'strict-dynamic'`, CSP009 can flag a static, parser-inserted classic script without nonce or integrity authorization. Module loading, integrity metadata, template output, an unknown document base and runtime values may yield UNKNOWN. Attribute hashes require unsafe-hashes. Nonces do not authorize event/style attributes.
- Inline script types are limited to classic/module; import maps, speculation rules, data blocks, SVG, srcset, inline CSS URL loading, dynamic JavaScript, and other CSP directives are out of scope. The event handler list is representative, not exhaustive.
- Configuration search uses normalized local paths within the project directory. Batch scans cover IDE content roots inside that directory. Symlink behavior is pending verification.
- The development build supports `.html` and `.htm` in the batch scan and adds `.js`, `.mjs`, `.cjs`, `.jsx`, `.ts`, and `.tsx` when the IDE's JavaScript plugin is enabled. With JetBrains Blade support enabled, the editor and batch scan also check static HTML in `.blade.php` templates. IntelliJ IDEA requires Ultimate with the PHP and Blade plugins. See the [Blade scope](docs/SPEC.md#bladeテンプレート).
- The project does not send code, URLs or policy data to a remote service. Initial development dependencies are downloaded by Gradle.

Reference: [CSP Level 3](https://www.w3.org/TR/CSP3/) and [IntelliJ Platform SDK: Code Inspections](https://plugins.jetbrains.com/docs/intellij/code-inspections.html).

## Development

The plugin separates policy evaluation, scan models, reports, and IntelliJ integration. [Architecture](docs/ARCHITECTURE.md) · [Development notes](docs/DEVELOPMENT.md)

## License

CSP Inspector is licensed under the [MIT License](LICENSE). The distribution includes the [license notices for bundled third-party components](licenses/THIRD_PARTY_NOTICES.md).

## Feedback

Please [open an issue](https://github.com/AkitoTsukahara/csp-inspector/issues/new/choose) for bugs and suggestions. Only collaborators can open pull requests. [Reporting guide](CONTRIBUTING.md)

Include the IDE name and build number from **About**, the CSP Inspector version, the rule ID if shown, and the steps with the expected and actual outcomes. For scan performance, include the selected scope, file types, approximate file count, and elapsed time. Use a small synthetic example and remove private paths, URLs, policy values, and nonces from any attached logs or reports. [GitHub Issues](https://github.com/AkitoTsukahara/csp-inspector/issues)

## Planning and collaboration

- [製品仕様](docs/SPEC.md)
- [ロードマップ・タスクの受け入れ条件](docs/ROADMAP.md)
- [エージェント共通の開発ルール](AGENTS.md)

## Privacy, security and support

[Privacy and data handling](PRIVACY.md) · [Security reporting](SECURITY.md) · [Support](SUPPORT.md) · [Contributing](CONTRIBUTING.md) · [Code of conduct](CODE_OF_CONDUCT.md)
