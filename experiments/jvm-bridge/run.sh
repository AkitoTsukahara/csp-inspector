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

"$cargo_command" build --manifest-path "$repo_dir/Cargo.toml" --release --offline --locked --target-dir "$build_dir" -p csp-jni --features probe
cc "${jni_flags[@]}" -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/$jni_platform" \
  "$probe_dir/probe_jni.c" "$build_dir/release/libcsp_jni.a" ${jni_libraries[@]+"${jni_libraries[@]}"} -o "$build_dir/libcsp_probe.$jni_suffix"
"$JAVA_HOME/bin/javac" -d "$build_dir" "$probe_dir/BridgeProbe.java"
"$JAVA_HOME/bin/java" -cp "$build_dir" BridgeProbe "$build_dir/libcsp_probe.$jni_suffix" "$build_dir/release/csp-jni-probe-worker" "$repo_dir/fixtures/core/string-compilation.tsv"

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
