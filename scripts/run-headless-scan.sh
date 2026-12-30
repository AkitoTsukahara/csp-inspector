#!/usr/bin/env bash
set -euo pipefail

if [[ $# -lt 4 || $# -gt 5 || ( $# -eq 5 && $5 != --fail-on-blocked ) ]]; then
    echo "Usage: $0 <IDE launcher> <plugin.zip> <project-directory> <output.sarif> [--fail-on-blocked]" >&2
    exit 2
fi
launcher=$1
archive=$2
project=$3
output=$4
shift 4
case "${launcher##*/}" in
    idea|idea.sh) properties=IDEA_PROPERTIES ;;
    phpstorm|phpstorm.sh) properties=PHPSTORM_PROPERTIES ;;
    *) echo "Use the IntelliJ IDEA or PhpStorm executable or its .sh launcher." >&2; exit 2 ;;
esac
if [[ ! -x "$launcher" || ! -f "$archive" || ! -d "$project/.idea" ]]; then
    echo "An executable IDE launcher, plugin ZIP and existing directory-based IDE project are required." >&2
    exit 2
fi
if [[ "$output" != *.sarif || ! -d "$(dirname "$output")" || -e "$output" || -L "$output" ]]; then
    echo "Choose a new .sarif file in an existing directory." >&2
    exit 2
fi

sandbox=$(mktemp -d "${TMPDIR:-/tmp}/csp-scan.XXXXXXXX")
trap 'rm -rf -- "$sandbox"' EXIT
mkdir "$sandbox"/{config,system,plugins,log}
unzip -q "$archive" -d "$sandbox/plugins"
cat > "$sandbox/ide.properties" <<PROPERTIES
idea.config.path=$sandbox/config
idea.system.path=$sandbox/system
idea.plugins.path=$sandbox/plugins
idea.log.path=$sandbox/log
PROPERTIES

env "$properties=$sandbox/ide.properties" \
    "JAVA_TOOL_OPTIONS=${JAVA_TOOL_OPTIONS:+$JAVA_TOOL_OPTIONS }-Djava.awt.headless=true" \
    "$launcher" csp-scan "$project" "$output" "$@"
