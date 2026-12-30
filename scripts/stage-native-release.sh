#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 2 || ! -d "$1" || -e "$2" || -L "$2" ]]; then
    echo "Usage: $0 <downloaded CI artifacts directory> <new native staging directory>" >&2
    exit 2
fi
source_dir=$1
destination=$2
for arch in x64 arm64; do
    test -s "$source_dir/csp-native-linux-$arch/libcsp_probe.so"
    test -s "$source_dir/csp-native-macos/$arch/libcsp_probe.dylib"
done
test -s "$source_dir/csp-native-windows-x64/csp_probe.dll"

for arch in x64 arm64; do
    mkdir -p "$destination/linux/$arch" "$destination/macos/$arch"
    cp "$source_dir/csp-native-linux-$arch/libcsp_probe.so" "$destination/linux/$arch/"
    cp "$source_dir/csp-native-macos/$arch/libcsp_probe.dylib" "$destination/macos/$arch/"
done
mkdir -p "$destination/windows/x64"
cp "$source_dir/csp-native-windows-x64/csp_probe.dll" "$destination/windows/x64/"
