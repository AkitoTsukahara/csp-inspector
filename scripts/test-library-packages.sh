#!/usr/bin/env bash
# Exercise actual archives as independent consumers. No registry writes or lifecycle scripts.
set -euo pipefail
shopt -s nullglob
cd "$(dirname "$0")/.."
root="$PWD"
node scripts/render-user-docs.cjs --check
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
out="$root/target/library-packages"
mkdir -p "$out" "$work/npm" "$work/consumer"
export CARGO_TARGET_DIR="$root/target"
export npm_config_offline=true npm_config_audit=false npm_config_fund=false npm_config_ignore_scripts=true
version=$(node -p "require('./packages/csp-inspector/package.json').version")
crate="csp-inspector-core-$version"
cmp LICENSE crates/csp-core/LICENSE
cargo package -p csp-inspector-core --offline --locked
tar -xzf "target/package/$crate.crate" -C "$work"
cmp LICENSE "$work/$crate/LICENSE"
diff -r crates/csp-core/src "$work/$crate/src"
for entry in "$work/$crate"/* "$work/$crate"/.[!.]*; do
  case "$(basename "$entry")" in
    src|LICENSE|README.md|Cargo.toml|Cargo.toml.orig|Cargo.lock|.cargo_vcs_info.json) ;;
    *) echo "Unexpected crate entry: $entry" >&2; exit 1 ;;
  esac
done
(cd "$work/$crate" && cargo test --offline --locked --doc)
mkdir -p "$work/rust/src"
cat > "$work/rust/Cargo.toml" <<EOF
[package]
name = "consumer"
version = "0.0.0"
edition = "2021"
[dependencies]
csp-inspector-core = { path = "../$crate", version = "=$version" }
EOF
cat > "$work/rust/src/main.rs" <<'EOF'
use csp_inspector_core::{evaluate_string_compilation, Policy, Verdict};
fn main() {
    let policy = Policy::parse("default-src 'self'").unwrap();
    assert_eq!(evaluate_string_compilation(&policy, false).verdict, Verdict::Blocked);
}
EOF
cargo run --offline --manifest-path "$work/rust/Cargo.toml"
cargo build --locked --offline -p csp-wasm --target wasm32-unknown-unknown --release
cp packages/csp-inspector/{package.json,index.js,index.d.ts,README.md} LICENSE "$work/npm/"
cp target/wasm32-unknown-unknown/release/csp_wasm.wasm "$work/npm/csp.wasm"
cp scripts/test-npm-consumer.{mjs,mts} "$work/consumer/"
(
  cd "$work/npm"
  # Only this isolated copy is publishable. The source tree never contains a complete package.
  node --input-type=module <<'EOF'
import { readFileSync, writeFileSync } from 'node:fs'
const manifest = JSON.parse(readFileSync('package.json'))
if (!manifest.private || manifest.name !== '@akito_tsukahara/csp-inspector') throw Error('Check package identity')
delete manifest.private
manifest.publishConfig = { access: 'public', registry: 'https://registry.npmjs.org/' }
writeFileSync('package.json', JSON.stringify(manifest, null, 2) + '\n')
EOF
  npm pack --silent
  archive=("$PWD"/*.tgz)
  test "${#archive[@]}" = 1
  tar -tzf "$archive" | LC_ALL=C sort > "$work/contents"
  printf 'package/%s\n' LICENSE README.md csp.wasm index.d.ts index.js package.json | diff - "$work/contents"
  npm publish "$archive" --dry-run --access public --registry=https://registry.npmjs.org/
  cd "$work/consumer"
  echo '{"private":true}' > package.json
  npm install --no-save "$archive"
  node test-npm-consumer.mjs "$root/fixtures/core"
  "${TSC:-tsc}" --module nodenext --target es2022 --strict test-npm-consumer.mts --outDir dist
  node dist/test-npm-consumer.mjs
  cp "$archive" "$root/target/package/$crate.crate" "$out/"
  cd "$out"
  shasum -a 256 "$(basename "$archive")" "$crate.crate" > SHA256SUMS
  cat SHA256SUMS
)
