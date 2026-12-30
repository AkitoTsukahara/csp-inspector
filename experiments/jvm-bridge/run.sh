#!/usr/bin/env bash
set -euo pipefail

probe_dir="$(cd "$(dirname "$0")" && pwd)"
repo_dir="$(cd "$probe_dir/../.." && pwd)"
build_dir="$(mktemp -d "${TMPDIR:-/tmp}/csp-bridge.XXXXXXXX")"
trap 'rm -rf "$build_dir"' EXIT

cargo_command="${CARGO:-cargo}"
: "${JAVA_HOME:?Set JAVA_HOME to JDK 21}"

case "$(uname -s)" in
  Darwin) jni_platform=darwin; jni_flags=(-dynamiclib); jni_libraries=(); jni_suffix=dylib ;;
  Linux) jni_platform=linux; jni_flags=(-shared -fPIC); jni_libraries=(-ldl -lpthread -lm); jni_suffix=so ;;
  *) echo 'Supported bridge probe hosts: macOS and Linux.' >&2; exit 2 ;;
esac

link_library() {
  local rust_library=$1
  local destination=$2
  shift 2
  cc "$@" "${jni_flags[@]}" -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/$jni_platform" \
    "$probe_dir/probe_jni.c" "$rust_library" ${jni_libraries[@]+"${jni_libraries[@]}"} -o "$destination"
}

compile=("$cargo_command" build --manifest-path "$repo_dir/Cargo.toml" --release --offline --locked --target-dir "$build_dir" -p csp-jni)
library="$build_dir/libcsp_probe.$jni_suffix"
fixture="$repo_dir/fixtures/core/string-compilation.tsv"
"$JAVA_HOME/bin/javac" -d "$build_dir" "$probe_dir/BridgeProbe.java" \
  "$repo_dir/src/main/java/dev/cspinspector/adapter/nativecore/RustBindings.java"

if [[ "${1-}" == --emit-linux-runtime ]]; then
  [[ $# -eq 2 && -d "$2" && "$jni_platform" == linux ]] || {
    echo 'Choose an existing destination directory on a Linux host.' >&2
    exit 2
  }
  "${compile[@]}" --lib
  link_library "$build_dir/release/libcsp_jni.a" "$library" -DCSP_BRIDGE_RUNTIME_ONLY
  bash "$repo_dir/scripts/check-linux-native-abi.sh" "$library"
  "$JAVA_HOME/bin/java" -cp "$build_dir" BridgeProbe "$library" "$fixture"
  (set -o noclobber; cat "$library" > "$2/libcsp_probe.so")
  exit
fi

"${compile[@]}" --features probe
link_library "$build_dir/release/libcsp_jni.a" "$library"
"$JAVA_HOME/bin/java" -cp "$build_dir" BridgeProbe "$library" "$build_dir/release/csp-jni-probe-worker" "$fixture"

if [[ "${1-}" == --wasm ]]; then
  wasm_target=wasm32-unknown-unknown
  "$cargo_command" build --manifest-path "$repo_dir/Cargo.toml" --release --offline --locked --target-dir "$build_dir" --target "$wasm_target" -p csp-jni --features probe --example csp_wasm_probe
  node "$probe_dir/wasm.mjs" "$build_dir/$wasm_target/release/examples/csp_wasm_probe.wasm"
fi

if [[ "${1-}" == --ide-fixture ]]; then
  shift
  (
    cd "$repo_dir"
    ./gradlew --offline --init-script "$probe_dir/pipeline/init.gradle" \
      "-PjniProbeLibrary=$build_dir/libcsp_probe.$jni_suffix" \
      test --tests '*JniFindingPipelineTest' "$@"
  )
fi

if [[ "${1-}" == --emit-library ]]; then
  [[ $# -eq 2 && -d "$2" ]] || { echo 'Choose an existing destination directory.' >&2; exit 2; }
  destination="$2/libcsp_probe.$jni_suffix"
  (set -o noclobber; cat "$build_dir/libcsp_probe.$jni_suffix" > "$destination")
fi

if [[ "${1-}" == --emit-macos-variants ]]; then
  [[ $# -eq 2 && -d "$2" && "$jni_platform" == darwin ]] || {
    echo 'Choose an existing destination directory on a macOS host.' >&2
    exit 2
  }
  case "$(uname -m)" in
    x86_64) host_arch=x64; other_arch=arm64; other_target=aarch64-apple-darwin ;;
    arm64) host_arch=arm64; other_arch=x64; other_target=x86_64-apple-darwin ;;
    *) echo 'Unsupported macOS host architecture.' >&2; exit 2 ;;
  esac
  for arch in x64 arm64; do
    if [[ -e "$2/macos/$arch/libcsp_probe.dylib" || -L "$2/macos/$arch/libcsp_probe.dylib" ]]; then
      echo 'Choose a directory with no existing macOS validation libraries.' >&2
      exit 2
    fi
  done
  "$cargo_command" build --manifest-path "$repo_dir/Cargo.toml" --release --offline --locked \
    --target-dir "$build_dir" --target "$other_target" -p csp-jni --features probe --lib
  clang_arch=$other_arch
  if [[ "$other_arch" == x64 ]]; then clang_arch=x86_64; fi
  link_library "$build_dir/$other_target/release/libcsp_jni.a" "$build_dir/cross.dylib" -arch "$clang_arch"
  if [[ "$(lipo -archs "$build_dir/libcsp_probe.dylib")" != "$(uname -m)" ||
        "$(lipo -archs "$build_dir/cross.dylib")" != "$clang_arch" ]]; then
    echo 'The built libraries do not match their expected macOS architectures.' >&2
    exit 2
  fi
  mkdir -p "$2/macos/$host_arch" "$2/macos/$other_arch"
  (set -o noclobber; cat "$build_dir/libcsp_probe.dylib" > "$2/macos/$host_arch/libcsp_probe.dylib")
  (set -o noclobber; cat "$build_dir/cross.dylib" > "$2/macos/$other_arch/libcsp_probe.dylib")
fi
