#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 1 || ! -f "$1" ]]; then
    echo "Usage: $0 <Linux JNI shared library>" >&2
    exit 2
fi

library=$1
versions=$(LC_ALL=C readelf --wide --version-info "$library")
glibc=$(sed -nE 's/.*Name: GLIBC_([0-9]+(\.[0-9]+)+) .*/\1/p' <<< "$versions" | sort -V | tail -n 1)
if [[ -z "$glibc" ]] || grep -Eq 'Name: GLIBC_(PRIVATE|ABI_)' <<< "$versions"; then
    echo "The library does not have a supported public glibc ABI." >&2
    exit 1
fi
printf 'Linux JNI library requires glibc %s based on ELF symbol versions.\n' "$glibc"
if [[ "$(printf '2.28\n%s\n' "$glibc" | sort -V | tail -n 1)" != 2.28 ]]; then
    echo "The glibc requirement exceeds the distribution baseline of 2.28." >&2
    exit 1
fi

symbols=$(nm --dynamic --defined-only "$library")
if grep -Eq 'Java_BridgeProbe_|csp_bridge_probe' <<< "$symbols"; then
    echo "The distribution library contains experimental probe entry points." >&2
    exit 1
fi
