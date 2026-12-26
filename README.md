# CSP Inspector

Experimental JetBrains plugin for identifying potential Content Security Policy conflicts while editing HTML. Framework-neutral by design; additional language and template integrations are optional.

> CSP Inspector is a conservative static-analysis aid, not a CSP compliance checker or a substitute for browser-level testing. An absence of warnings is not proof of CSP compliance or application security.

## Status: 0.1.5 development prototype

[日本語の検証手順](README.ja.md)

The compatibility range covers builds 261 through 263. The Gradle build targets IntelliJ IDEA 2026.1 (JDK 21) as the lower bound. PhpStorm 2026.3.2 is the primary manual test target. Production sources compiled directly against both SDKs. Class initialization and sample configuration parsing passed with both runtimes. For v0.1.1, the user confirmed the Gradle build and five baseline warnings in PhpStorm. The user also confirmed eight configured-policy warnings when opening examples/ as a standalone PhpStorm project. In v0.1.3, nested configuration lookup and 43 core tests pass; a clean execution of all 46 tests and `buildPlugin` succeeds on JDK 21. Plugin Verifier reports compatibility with IU 261 and 262, but Verifier 1.411 cannot resolve the documented `com.intellij.modules.xml` alias in IU/PhpStorm 263 even though the plugin loads in PhpStorm 263; this tooling discrepancy remains open. The in-IDE nested-config behavior and settings UI remain unverified. JavaScript/TypeScript analysis is planned; template-specific integrations such as Blade are optional.

## What it checks

| Rule | Target | Directive / fallback |
| --- | --- | --- |
| CSP001 | Inline classic/module script | script-src-elem → script-src → default-src |
| CSP002 | Common HTML event-handler attributes | script-src-attr → script-src → default-src |
| CSP003 | javascript: URL in a/area href | script-src-elem → script-src → default-src |
| CSP007 | Inline CSS style block | style-src-elem → style-src → default-src |
| CSP008 | Inline style attribute | style-src-attr → style-src → default-src |
| CSP009 | Script src | script-src-elem → script-src → default-src |
| CSP010 | Stylesheet link href | style-src-elem → style-src → default-src |
| CSP011 | Image src | img-src → default-src |
| CSP013 | Frame src (not srcdoc) | frame-src → child-src → default-src |

Unimplemented rule numbers are reserved for later versions. The core includes evaluator support for unsafe-eval and connect-src fallback, but the HTML inspection does not detect JavaScript calls or network requests yet.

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

## Diagnostic preferences

Open **Settings → Tools → CSP Inspector**. Diagnostics follow the IDE display language by default, with English as the fallback for unsupported languages. You can explicitly select English or Japanese. Enable "Emphasize adoption candidates" to highlight adoption candidates as warnings rather than weak warnings; these are not configured-policy violations. Unknown verdicts remain weak warnings. Preferences are local to the IDE, not stored with the project CSP.

Use **Tools → CSP Inspector Scan and Report** to scan the project, a folder, or a file. Select HTML extensions and optional exclusion globs, then browse findings, jump to source, or save an offline HTML report. See [scan and report](docs/SCAN_REPORT.md).

## Configure a project

Add `csp-inspector.json` at the project root or in a directory containing the HTML files to which it applies:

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
- `exclude` contains glob patterns relative to the selected configuration’s directory. The default vendor, node_modules and dist exclusions apply across the project.
- `reportUnknown` optionally shows weak warnings for cases that cannot be determined statically. Defaults to false.
- For each HTML file, the closest ancestor directory containing `csp-inspector.json` wins, searching up to and including the project root. Parent and child configurations are not merged. Configurations from sibling directories or ancestors above the project root are not searched.
- With no config, only strict-CSP inline adoption checks run, as weak warnings. No external allowlist is assumed.
- Invalid config, including duplicate or unknown fields, disables checks for the file and reports a configuration warning with a reason (without echoing policy or other raw values); it is not silently replaced by the baseline.
- After changing the config, reopen the HTML file or rerun Inspect Code if highlighting has not refreshed.

## Deliberate limitations

- This is analysis against the supplied single policy, not necessarily the policy deployed to browsers. Multiple policies, report-only policies, redirects, CSP meta tags, and framework/server-generated policies are not discovered.
- Exact HTTP(S) host, simple port, scheme, self and limited wildcard matching are supported. Path expressions, wildcard subdomains, object URLs, some scheme upgrades and unrecognized expressions may yield UNKNOWN.
- The core can match a known literal nonce/hash. The PSI adapter does not claim hash mismatch for raw HTML blocks or attributes, since rendered bytes may differ. It does not verify nonce randomness or generation.
- Script trust chains (strict-dynamic), integrity metadata, template output, unknown document base and runtime values may yield UNKNOWN. Attribute hashes require unsafe-hashes. Nonces do not authorize event/style attributes.
- Inline script types are limited to classic/module; import maps, speculation rules, data blocks, SVG, srcset, inline CSS URL loading, dynamic JavaScript, and other CSP directives are out of scope. The event handler list is representative, not exhaustive.
- Configuration search uses normalized local paths within the project base directory; linked directories, symlinks and external content roots have not been validated.
- HTML only. Blade/JS/TS support and automatic reanalysis on config changes need additional integration work.
- The project does not send code, URLs or policy data to a remote service. Initial development dependencies are downloaded by Gradle.

Reference: [CSP Level 3](https://www.w3.org/TR/CSP3/) and [IntelliJ Platform SDK: Code Inspections](https://plugins.jetbrains.com/docs/intellij/code-inspections.html).

## Development

`core/` owns parsing, fallback, evaluation and config without IDE APIs.
`ide/` maps PSI nodes to core resource inputs and creates inspection highlights.
JUnit core tests and IntelliJ fixture tests are separate. See [development notes](docs/DEVELOPMENT.md).

License proposal: MIT. Confirm the license and project identity before publishing.

## Planning and collaboration

- [製品仕様](docs/SPEC.md)
- [ロードマップ・タスクの受け入れ条件](docs/ROADMAP.md)
- [エージェント共通の開発ルール](AGENTS.md)
