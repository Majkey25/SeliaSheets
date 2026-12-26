#!/usr/bin/env bash
# Use the same LLVM toolchain for the PR check and Pages deployment.
set -euo pipefail
cd "$(dirname "$0")/../web/eraser"
llvm="$ANDROID_HOME/ndk/28.2.13676358/toolchains/llvm/prebuilt/linux-x86_64/bin"
export BLOOD_CC="$llvm/clang" BLOOD_WASM_LD="$llvm/wasm-ld" BLOOD_CPU=generic
blood test --engine vm
blood build eraser --target wasm32-unknown --release --emit cdylib -o ../eraser.wasm
node --test ../../tools/test-eraser.mjs
