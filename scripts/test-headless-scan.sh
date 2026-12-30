#!/usr/bin/env bash
set -euo pipefail

launcher=$1
archive=$2
scan_script="$(dirname "$0")/run-headless-scan.sh"
work=$(mktemp -d "${TMPDIR:-/tmp}/csp-scan-test.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
project="$work/example project"
mkdir -p "$project"/{.idea,nested,vendor}
cat > "$project/.idea/modules.xml" <<'XML'
<project version="4">
  <component name="ProjectModuleManager">
    <modules><module fileurl="file://$PROJECT_DIR$/.idea/smoke.iml" filepath="$PROJECT_DIR$/.idea/smoke.iml"/></modules>
  </component>
</project>
XML
cat > "$project/.idea/smoke.iml" <<'XML'
<module type="WEB_MODULE" version="4">
  <component name="NewModuleRootManager">
    <content url="file://$MODULE_DIR$"/>
    <orderEntry type="sourceFolder" forTests="false"/>
  </component>
</module>
XML
cat > "$project/csp-inspector.json" <<'JSON'
{"policy":"script-src-attr 'none'","reportUnknown":true}
JSON
cat > "$project/nested/csp-inspector.json" <<'JSON'
{"policy":"script-src-attr 'unsafe-inline'"}
JSON
printf '%s\n' '<!doctype html>' '<button onclick="sampleAction()">Example</button>' > "$project/page space.html"
cp "$project/page space.html" "$project/nested/allowed.html"
cp "$project/page space.html" "$project/vendor/excluded.html"
report="$work/result.sarif"

status=0
"$scan_script" "$launcher" "$archive" "$project" "$report" --fail-on-blocked || status=$?
if [[ $status != 1 ]]; then
    echo "Expected a completed scan with a refusal (exit 1), got $status." >&2
    exit 1
fi

python3 - "$report" "$project" <<'PY'
import json
import sys
from pathlib import Path

report = Path(sys.argv[1]).read_text()
assert "sampleAction" not in report
assert sys.argv[2] not in report
data = json.loads(report)
assert data["version"] == "2.1.0"
run, = data["runs"]
assert run["invocations"][0]["executionSuccessful"]
summary = run["properties"]["scanSummary"]
assert (summary["inspected"], summary["excluded"], summary["findings"], summary["failed"]) == (2, 1, 1, 0)
statuses = {artifact["location"]["uri"]: artifact["properties"] for artifact in run["artifacts"]}
assert statuses["nested/allowed.html"]["configuration"] == "nested/csp-inspector.json"
assert statuses["vendor/excluded.html"]["status"] == "excluded"
finding, = run["results"]
assert finding["ruleId"] == "CSP002"
assert run["tool"]["driver"]["rules"][finding["ruleIndex"]]["id"] == "CSP002"
assert finding["kind"] == "fail" and finding["level"] == "warning"
location = finding["locations"][0]["physicalLocation"]
assert location["artifactLocation"]["uri"] == "page%20space.html"
assert location["region"] == {"startLine": 2, "startColumn": 9}
PY

cp "$report" "$work/original.sarif"
status=0
"$scan_script" "$launcher" "$archive" "$project" "$report" || status=$?
test "$status" = 2
cmp "$report" "$work/original.sarif"
