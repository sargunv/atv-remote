#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUST_DIR="$ROOT_DIR/rust"
JNI_DIR="$ROOT_DIR/app/src/main/jniLibs"
OUT_KT_DIR="$ROOT_DIR/app/src/main/java"

mkdir -p "$JNI_DIR" "$OUT_KT_DIR"

cd "$RUST_DIR"

# Build stripped release Android shared libraries for arm64 (phones / Apple Silicon emulators)
# and x86_64 (Intel emulators).
cargo ndk \
  -t arm64-v8a \
  -t x86_64 \
  -o "$JNI_DIR" \
  --platform 28 \
  build --release --lib -p atv-ffi

# Build unstripped host cdylib so uniffi-bindgen can inspect UniFFI metadata while keeping
# the shipped Android .so libraries stripped and compact.
cargo build --lib -p atv-ffi

if [[ "$(uname -s)" == "Darwin" ]]; then
  HOST_LIB="$RUST_DIR/target/debug/libatv_ffi.dylib"
else
  HOST_LIB="$RUST_DIR/target/debug/libatv_ffi.so"
fi

cargo run \
  -p atv-ffi \
  --features bindgen-cli \
  --bin uniffi-bindgen \
  -- generate \
  --library "$HOST_LIB" \
  --language kotlin \
  --out-dir "$OUT_KT_DIR"
