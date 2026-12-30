#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 2 || ! -d "$1" || -e "$2" || -L "$2" ]]; then
    echo "Usage: $0 <downloaded CI artifacts directory> <new native staging directory>" >&2
    exit 2
fi
source_dir=$1
destination=$2
check_notices() {
    local directory=$1
    test -s "$directory/COPYRIGHT-library.html"
    test -s "$directory/rustc-version.txt"
    test -s "$directory/licenses/Apache-2.0.txt"
    test -s "$directory/licenses/MIT.txt"
}

for arch in x64 arm64; do
    test -s "$source_dir/csp-native-linux-$arch/libcsp_probe.so"
    test -s "$source_dir/csp-native-macos/$arch/libcsp_probe.dylib"
    check_notices "$source_dir/csp-native-linux-$arch/rust-notices"
done
test -s "$source_dir/csp-native-windows-x64/csp_probe.dll"
check_notices "$source_dir/csp-native-macos/rust-notices"
check_notices "$source_dir/csp-native-windows-x64/rust-notices"

mkdir -p "$destination/rust-notices/linux" "$destination/rust-notices/windows"
for arch in x64 arm64; do
    mkdir -p "$destination/linux/$arch" "$destination/macos/$arch"
    cp "$source_dir/csp-native-linux-$arch/libcsp_probe.so" "$destination/linux/$arch/"
    cp "$source_dir/csp-native-macos/$arch/libcsp_probe.dylib" "$destination/macos/$arch/"
    cp -R "$source_dir/csp-native-linux-$arch/rust-notices" "$destination/rust-notices/linux/$arch"
done
mkdir -p "$destination/windows/x64"
cp "$source_dir/csp-native-windows-x64/csp_probe.dll" "$destination/windows/x64/"
cp -R "$source_dir/csp-native-macos/rust-notices" "$destination/rust-notices/macos"
cp -R "$source_dir/csp-native-windows-x64/rust-notices" "$destination/rust-notices/windows/x64"
