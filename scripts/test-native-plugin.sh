#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 2 || ! -x "$1" || ! -f "$2" ]]; then
    echo "Usage: $0 <IDE launcher> <native validation plugin ZIP>" >&2
    exit 2
fi
ide=$1
archive=$2
case "${ide##*/}" in
    idea|idea.sh) properties=IDEA_PROPERTIES ;;
    phpstorm|phpstorm.sh) properties=PHPSTORM_PROPERTIES ;;
    *) echo "Use the IntelliJ IDEA or PhpStorm executable or its launcher script." >&2; exit 2 ;;
esac

work=$(mktemp -d "${TMPDIR:-/tmp}/csp-native-ide.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
project="$work/project"
mkdir -p "$project/.idea"
cat > "$project/.idea/modules.xml" <<'XML'
<project version="4"><component name="ProjectModuleManager"><modules><module fileurl="file://$PROJECT_DIR$/.idea/smoke.iml" filepath="$PROJECT_DIR$/.idea/smoke.iml"/></modules></component></project>
XML
cat > "$project/.idea/smoke.iml" <<'XML'
<module type="WEB_MODULE" version="4"><component name="NewModuleRootManager"><content url="file://$MODULE_DIR$"/><orderEntry type="sourceFolder" forTests="false"/></component></module>
XML
cat > "$project/csp-inspector.json" <<'JSON'
{"policy":"default-src 'none'; script-src 'none'","reportUnknown":true}
JSON
printf '%s\n' 'eval("1 + 1");' 'new Function("return 1");' 'setTimeout("work()", 1000);' \
    'window.fetch("https://example.test/api");' > "$project/source.ts"
printf '%s\n' 'window.fetch("https://example.test/api");' > "$project/classic.js"
printf '%s\n' '<button onclick="sample()">Example</button><img src="https://example.test/logo.svg">' > "$project/page.html"

for mode in jvm native invalid-library; do
    profile="$work/$mode"
    mkdir -p "$profile"/{config,system,plugins,log}
    unzip -q "$archive" -d "$profile/plugins"
    cat > "$profile/ide.properties" <<PROPERTIES
idea.config.path=$profile/config
idea.system.path=$profile/system
idea.plugins.path=$profile/plugins
idea.log.path=$profile/log
PROPERTIES
    jvm_flags=-Djava.awt.headless=true
    if [[ "$mode" == jvm ]]; then
        jvm_flags="$jvm_flags -Dcsp.inspector.native.enabled=false"
    fi
    if [[ "$properties" == PHPSTORM_PROPERTIES && -n "${CSP_TEST_PHPSTORM_LICENSE_FILE:-}" ]]; then
        install -m 600 "$CSP_TEST_PHPSTORM_LICENSE_FILE" "$profile/config/phpstorm.key"
    fi
    if [[ "$mode" == invalid-library ]]; then
        found=false
        while IFS= read -r -d '' library; do
            printf 'test fixture: invalid native binary\n' > "$library"
            found=true
        done < <(find "$profile/plugins" -type f -path '*/native/*' \
            \( -name 'libcsp_probe.*' -o -name 'csp_probe.dll' \) -print0)
        "$found"
    fi
    status=0
    env "$properties=$profile/ide.properties" JAVA_TOOL_OPTIONS="$jvm_flags" \
        "$ide" csp-scan "$project" "$work/$mode.sarif" --fail-on-blocked >"$work/$mode.log" 2>&1 || status=$?
    if [[ "$status" != 1 ]]; then tail -20 "$work/$mode.log"; exit 1; fi
done
grep -q 'CSP Inspector loaded the bundled Rust core' "$work/native/log/idea.log"
grep -q 'CSP Inspector evaluated an observation for string compilation through the Rust core' "$work/native/log/idea.log"
grep -q 'CSP Inspector evaluated an observation for inline through the Rust core' "$work/native/log/idea.log"
grep -q 'CSP Inspector evaluated an observation for external through the Rust core' "$work/native/log/idea.log"
grep -q 'CSP Inspector Rust core could not be loaded. Using Kotlin' "$work/invalid-library/log/idea.log"
if grep -Eq 'loaded the bundled Rust core|through the Rust core' \
    "$work/jvm/log/idea.log" "$work/invalid-library/log/idea.log"; then
    echo 'An IDE used Rust when Kotlin was expected.' >&2
    exit 1
fi
python3 - "$work" <<'PY'
import json
import sys
from pathlib import Path
work = Path(sys.argv[1])
runs = [json.loads((work / f"{mode}.sarif").read_text())["runs"][0] for mode in ("jvm", "native", "invalid-library")]
for run in runs[1:]:
    assert runs[0]["results"] == run["results"]
    assert runs[0]["properties"]["scanSummary"] == run["properties"]["scanSummary"]
ids = {result["ruleId"] for result in runs[0]["results"]}
assert {"CSP002", "CSP004", "CSP005", "CSP006", "CSP011"}.issubset(ids), ids
blocked_fetches = set()
for result in runs[0]["results"]:
    if result["ruleId"] == "CSP014" and result["properties"]["verdict"] == "blocked":
        location = result["locations"][0]["physicalLocation"]
        blocked_fetches.add((location["artifactLocation"]["uri"], location["region"]["startLine"]))
assert blocked_fetches == {("classic.js", 1), ("source.ts", 4)}, blocked_fetches
print(f"Native, Kotlin, and native load failure runs produced identical SARIF findings {sorted(ids)}.")
PY

if [[ -n "${CSP_TEST_SARIF_FILE:-}" ]]; then
    (set -o noclobber; cat "$work/native.sarif" > "$CSP_TEST_SARIF_FILE")
fi
