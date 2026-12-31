# CSP Inspector User Guide

[日本語](USER_GUIDE.ja.md) · [Project README](../README.md)

Use CSP Inspector to find code worth reviewing before adopting a Content Security Policy, or check code against a policy you already use. The editor and batch scan share the same checks.

## Install and update

### Signed ZIP for 0.1.6

1. Download `csp-inspector-0.1.6.zip`, `csp-inspector-signing-cert.pem` and `SHA256SUMS` from [GitHub Releases v0.1.6](https://github.com/AkitoTsukahara/csp-inspector/releases/tag/v0.1.6). Keep the ZIP intact.
2. Verify both files against the checksums. Before trusting the self-signed certificate, compare its SHA-256 fingerprint with the value below from a trusted copy of this guide. Stop if either check fails. On macOS, run these commands in the download folder.

```sh
shasum -a 256 -c SHA256SUMS
openssl x509 -in csp-inspector-signing-cert.pem -noout -fingerprint -sha256
```

```text
16:CC:06:60:AB:42:4A:8F:3F:83:6C:26:BD:64:A0:64:24:C4:D2:58:46:02:04:D3:CD:E7:3E:00:EA:A7:9F:FB
```

3. In **Settings → Plugins → gear → Manage Plugin Certificates**, import `csp-inspector-signing-cert.pem`. [JetBrains certificate instructions](https://plugins.jetbrains.com/docs/intellij/plugin-signing.html#using-self-signed-certificates)
4. From the gear menu choose **Install Plugin from Disk**, select the ZIP, and restart if prompted.

For a [local development build](../README.md#run-locally), skip certificate registration and select your own ZIP in step 4.

### Compatibility and updates

The declared IDE build range is 261–263. HTML works with the IDE’s HTML support. JavaScript and TypeScript analysis requires the IDE’s JavaScript plugin. Blade analysis requires JetBrains Blade support. In IntelliJ IDEA it requires Ultimate with the PHP and Blade plugins. Check the [verification record](DEVELOPMENT.md#plugin-verifier-1411での互換性検証) for tested releases and known verifier limitations.

In **Settings → Plugins → gear → Manage Plugin Repositories**, click **+** and add this URL once.

`https://github.com/AkitoTsukahara/csp-inspector/releases/latest/download/updatePlugins.xml`

After a ZIP install the IDE may report an unknown update source. Select the registered repository under **Installed → CSP Inspector → Additional Info → Updates from**. Enable **Update Plugins Automatically** in the gear menu to download future compatible updates and apply them on restart. [JetBrains plugin management](https://www.jetbrains.com/help/idea/managing-plugins.html#update-plugins)

If you tested a build with the same 0.1.6 version number, reinstall the release ZIP using **Install Plugin from Disk**.

## Run your first scan

1. Open the [examples folder](../examples/) as a project and open `index.html` to see the inspections.
2. Choose **Tools → CSP Inspector Scan and Report**. Choose a file or directory, or leave the scope empty to scan the project.
3. Select a finding and press Enter or choose **Open Source**. Save an HTML report to read offline or JSON to compare with a later scan.
4. For a focused exercise, use [Fix one finding](#fix-one-finding) to replace an inline event handler.

## Fix one finding

With `script-src-attr 'none'` in the test policy, scan an HTML file containing a button like this one. Save the result as JSON.

```html
<button id="action" onclick="showMessage()">Show message</button>
```

Remove the `onclick` attribute. Register the handler from a same-origin external script that your existing policy allows. Load the script with `defer` after adding it to the test project.

```js
document.getElementById("action").addEventListener("click", showMessage);
```

Move the implementation of `showMessage` into the same permitted script if it was in the HTML. Check the behavior in a browser, then rescan and compare the saved JSON. The event attribute finding `CSP002` clears when the attribute is removed.

## Configure your policy

Create `csp-inspector.json` in the project root or an ancestor of the source file. The closest configuration within the project applies to that file. Child configurations use their own settings. Paste the single policy header value you want to check. You can optionally specify the application’s origin for checks that need to resolve `'self'`.

```json
{
  "policy": "default-src 'self'; script-src-attr 'none'",
  "origin": "https://example.test",
  "exclude": ["generated/**"],
  "reportUnknown": true
}
```

- `exclude` patterns are relative to the configuration directory. Patterns entered in the scan dialog are project-relative.
- The default exclusions include `vendor`, `node_modules`, and `dist`. Use the root configuration’s `includeDefaultExcluded` if a specific file set in those folders belongs in scans.
- Open the configuration in the editor to see validation errors and policy review suggestions. Fix configuration errors and save it, then rerun the batch scan. [Configuration reference](SPEC.md#設定探索)

## Read findings and compare changes

| Status | What to do |
| --- | --- |
| Blocked | Review the code and the directive named in the finding. |
| Adoption candidate | Review code that may need changes when introducing a strict CSP. |
| Unknown | Follow the diagnostic’s check, such as inspecting the rendered element or its runtime value. Set `reportUnknown` to show individual locations. |
| Accepted | Review the recorded acceptance in the nearest project configuration. A source edit prompts a new review. |
| Inspection failed | Follow the diagnostic for the affected file or configuration and rerun. |

Use **Settings → Tools → CSP Inspector** to follow the IDE language or choose English or Japanese.

Save the first scan as JSON. After making changes, use the same scope, extensions, and exclusions. Choose **Compare with JSON** and select the first report. Review the differences in scan conditions as well as the new, resolved, continued, and unconfirmed findings. Inspect affected code when findings may have moved or changed locations. [Comparison and acceptance reference](SCAN_REPORT.md)

## Review with a coding agent

Use the [read-only review prompt](../site/csp-review.md) with a coding agent that has access to the same project. Start by asking for explanations and proposed changes tied to the reported rule and location. Review the proposal before editing, then rescan with the same conditions to confirm the impact.

HTML, JSON, and SARIF are saved locally. Reports include project-relative file paths, positions, and diagnostic messages. Before sharing a report or granting an agent file access, confirm that those paths and files can be shared in your environment. Keep the agent's file and network permissions scoped to the review.

## Troubleshooting

- **No findings in the editor.** Check that the CSP inspection under **Settings → Editor → Inspections → Security** is enabled and that the corresponding IDE language support is active. For configured policies, open the nearest configuration and check its validity.
- **A file is missing from the scan.** Check the scope, selected extensions, and exclusions. The scan covers IDE content roots inside the project directory.
- **Hot changes to a policy are missing.** Save `csp-inspector.json` and rerun the scan. If the configuration was edited outside the IDE, refresh from disk.
- **The report cannot be saved.** Choose a new filename in a writable directory. Existing reports are preserved.

For rule details and known limits, see the [product specification](SPEC.md). To report a problem, include the IDE build, plugin version, relevant rule ID, and a small synthetic example. [GitHub Issues](https://github.com/AkitoTsukahara/csp-inspector/issues)
