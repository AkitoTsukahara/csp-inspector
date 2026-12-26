#!/usr/bin/env bash

set -euo pipefail

readonly script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=install-local-plugin.sh
source "$script_dir/install-local-plugin.sh"

fail() {
    printf 'Installer self-test failed: %s\n' "$*" >&2
    exit 1
}

assert_equals() {
    local expected="$1"
    local actual="$2"
    local label="$3"
    [ "$expected" = "$actual" ] || fail "$label (expected '$expected', got '$actual')"
}

is_build_compatible "PS-263.9005.83" "261" "263.*" || fail "263 should be compatible"
is_build_compatible "IU-261.22158.277" "261" "263.*" || fail "261 should be compatible"
if is_build_compatible "IU-260.1" "261" "263.*"; then
    fail "260 should be rejected"
fi
if is_build_compatible "IU-264.1" "261" "263.*"; then
    fail "264 should be rejected"
fi

self_test_dir="$(mktemp -d "${TMPDIR:-/tmp}/csp-inspector-installer-test.XXXXXX")"
trap 'rm -rf "$self_test_dir"' EXIT

fixture_xml="$self_test_dir/plugin.xml"
cat >"$fixture_xml" <<'EOF'
<idea-plugin>
  <id>dev.cspinspector</id>
  <version>0.1.4-SNAPSHOT</version>
  <idea-version since-build="261" until-build="263.*"/>
</idea-plugin>
EOF

assert_equals "dev.cspinspector" "$(xml_element_value "$fixture_xml" id)" "plugin ID parser"
assert_equals "0.1.4-SNAPSHOT" "$(xml_element_value "$fixture_xml" version)" "version parser"
assert_equals "261" "$(xml_attribute_value "$fixture_xml" idea-version since-build)" "since-build parser"
assert_equals "263.*" "$(xml_attribute_value "$fixture_xml" idea-version until-build)" "until-build parser"

fixture_json="$self_test_dir/product-info.json"
cat >"$fixture_json" <<'EOF'
{
  "name": "PhpStorm",
  "buildNumber": "263.9005.83",
  "dataDirectoryName": "PhpStorm2026.3"
}
EOF

assert_equals "PhpStorm" "$(json_string_value "$fixture_json" name)" "product name parser"
assert_equals "263.9005.83" "$(json_string_value "$fixture_json" buildNumber)" "build parser"
assert_equals "$HOME/custom/plugins" \
    "$(expand_ide_path '${user.home}/custom/plugins' "$HOME/config")" "user.home expansion"
assert_equals "$HOME/config/plugins" \
    "$(expand_ide_path '${idea.config.path}/plugins' "$HOME/config")" "config path expansion"

fixture_log="$self_test_dir/idea.log"
printf '%s\n' 'INFO - Loaded custom plugins: CSP Inspector (dev.cspinspector, 0.1.4-SNAPSHOT)' >"$fixture_log"
log_identity="$(stat -f '%d:%i' "$fixture_log")"
if runtime_load_logged "$fixture_log" 0.1.4-SNAPSHOT 2 "$log_identity"; then
    fail "entries from before the restart cannot confirm a load"
fi
printf '%s\n' 'INFO - Loaded custom plugins: CSP Inspector (dev.cspinspector, 0.1.4-SNAPSHOT)' >>"$fixture_log"
runtime_load_logged "$fixture_log" 0.1.4-SNAPSHOT 2 "$log_identity" || fail "new load should be detected"
if runtime_load_logged "$fixture_log" 0.1.3-SNAPSHOT 2 "$log_identity"; then
    fail "unexpected loaded version was accepted"
fi

# The Apple event can return an error even though the process exited.
(
    running=1
    is_ide_running() { [ "$running" -eq 1 ]; }
    osascript() { running=0; return 1; }
    gracefully_stop_ide com.jetbrains.PhpStorm >/dev/null
) || fail "quit should succeed when the process has exited"

printf 'Installer self-tests passed.\n'
