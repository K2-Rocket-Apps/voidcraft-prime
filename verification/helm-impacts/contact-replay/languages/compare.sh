#!/usr/bin/env bash
# Linux benchmark only. The JNI library stays in the temporary build directory.
set -euo pipefail
cd "$(dirname "$0")"
: "${JAVA_HOME:?Set JAVA_HOME to a JDK 17 installation}"
out=$(mktemp -d)
trap 'rm -f -- "$out/probe.so" "$out/libplate.a" "$out"/dev/voidcraft/adapter/vs/{Stroke,Compare}.class; rmdir "$out/dev/voidcraft/adapter/vs" "$out/dev/voidcraft/adapter" "$out/dev/voidcraft" "$out/dev" "$out"' EXIT
"$JAVA_HOME/bin/javac" -proc:none -d "$out" Stroke.java Compare.java
rustc --edition 2021 --crate-type=staticlib -C opt-level=3 -C panic=abort bench.rs -o "$out/libplate.a"
g++ -std=c++17 -fPIC -O3 -ffp-contract=off -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
    -shared bench.cpp "$out/libplate.a" -o "$out/probe.so" -ldl -lpthread
"$JAVA_HOME/bin/java" -cp "$out" dev.voidcraft.adapter.vs.Compare "$out/probe.so"
