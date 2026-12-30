#!/usr/bin/env bash
set -euo pipefail

probe_dir="$(cd "$(dirname "$0")" && pwd)"
repo_dir="$(cd "$probe_dir/../.." && pwd)"
build_dir="$(mktemp -d "${TMPDIR:-/tmp}/csp-bridge.XXXXXXXX")"
trap 'rm -rf "$build_dir"' EXIT

cargo_command="${CARGO:-cargo}"
rustc_command="${RUSTC:-rustc}"
: "${JAVA_HOME:?Set JAVA_HOME to JDK 21}"

case "$(uname -s)" in
  Darwin) jni_platform=darwin; jni_flags=(-dynamiclib); jni_libraries=(); jni_suffix=dylib ;;
  Linux) jni_platform=linux; jni_flags=(-shared -fPIC); jni_libraries=(-ldl -lpthread -lm); jni_suffix=so ;;
  *) echo 'Supported bridge probe hosts: macOS and Linux.' >&2; exit 2 ;;
esac

"$cargo_command" build --manifest-path "$repo_dir/Cargo.toml" --release --offline --locked --target-dir "$build_dir" -p csp-core
rust_dependencies=(-L "dependency=$build_dir/release/deps" --extern "csp_core=$build_dir/release/libcsp_core.rlib")
"$rustc_command" --edition=2021 -O "${rust_dependencies[@]}" "$probe_dir/worker.rs" -o "$build_dir/worker"
"$rustc_command" --edition=2021 -O "${rust_dependencies[@]}" --crate-type staticlib "$probe_dir/probe.rs" -o "$build_dir/libprobe.a"
cc "${jni_flags[@]}" -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/$jni_platform" \
  "$probe_dir/probe_jni.c" "$build_dir/libprobe.a" ${jni_libraries[@]+"${jni_libraries[@]}"} -o "$build_dir/libcsp_probe.$jni_suffix"
"$JAVA_HOME/bin/javac" -d "$build_dir" "$probe_dir/BridgeProbe.java"
"$JAVA_HOME/bin/java" -cp "$build_dir" BridgeProbe "$build_dir/libcsp_probe.$jni_suffix" "$build_dir/worker" "$repo_dir/fixtures/core/string-compilation.tsv"

if [[ "${1-}" == --wasm ]]; then
  wasm_target=wasm32-unknown-unknown
  "$cargo_command" build --manifest-path "$repo_dir/Cargo.toml" --release --offline --locked --target-dir "$build_dir" --target "$wasm_target" -p csp-core
  "$rustc_command" --edition=2021 -O --target "$wasm_target" --crate-type cdylib \
    -L "dependency=$build_dir/$wasm_target/release/deps" \
    --extern "csp_core=$build_dir/$wasm_target/release/libcsp_core.rlib" \
    "$probe_dir/probe.rs" -o "$build_dir/probe.wasm"
  node "$probe_dir/wasm.mjs" "$build_dir/probe.wasm"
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
