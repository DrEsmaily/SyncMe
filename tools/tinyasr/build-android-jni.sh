#!/usr/bin/env bash
# Cross-compile vendored TinyASR (Rust staticlib) + C JNI bridge into arm64-v8a/libtinyasr_jni.so
# with 16 KB ELF page alignment.
set -euo pipefail

if [[ $# -ne 1 ]]; then
    echo "Usage: $0 OUTPUT_JNILIBS_DIR" >&2
    exit 64
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
TINYASR_DIR="$REPO_ROOT/third_party/tinyasr"
OUT_DIR="$1"
ABI_DIR="$OUT_DIR/arm64-v8a"
BUILD_WORK="$OUT_DIR/.build"

mkdir -p "$ABI_DIR" "$BUILD_WORK"

find_ndk() {
    if [[ -n "${ANDROID_NDK_HOME:-}" && -d "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt" ]]; then
        echo "$ANDROID_NDK_HOME"
        return 0
    fi
    if [[ -n "${ANDROID_NDK_ROOT:-}" && -d "$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt" ]]; then
        echo "$ANDROID_NDK_ROOT"
        return 0
    fi
    local sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
    if [[ -d "$sdk/ndk" ]]; then
        local latest
        latest="$(find "$sdk/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1 || true)"
        if [[ -n "$latest" && -d "$latest/toolchains/llvm/prebuilt" ]]; then
            echo "$latest"
            return 0
        fi
    fi
    return 1
}

NDK_DIR="$(find_ndk)" || {
    echo "Android NDK not found. Install ndk;28.2.13676358 or set ANDROID_NDK_HOME." >&2
    exit 1
}

HOST_TAG="linux-x86_64"
if [[ ! -d "$NDK_DIR/toolchains/llvm/prebuilt/$HOST_TAG" ]]; then
    HOST_TAG="$(ls -1 "$NDK_DIR/toolchains/llvm/prebuilt" | head -n 1)"
fi
TOOLCHAIN="$NDK_DIR/toolchains/llvm/prebuilt/$HOST_TAG/bin"
CLANG="$TOOLCHAIN/aarch64-linux-android24-clang"
STRIP="$TOOLCHAIN/llvm-strip"
READELF="$TOOLCHAIN/llvm-readelf"
NM="$TOOLCHAIN/llvm-nm"
AR="$TOOLCHAIN/llvm-ar"

for tool in "$CLANG" "$STRIP" "$READELF" "$NM" "$AR"; do
    [[ -x "$tool" ]] || { echo "Missing NDK tool: $tool" >&2; exit 1; }
done

CARGO_TARGET_DIR="$BUILD_WORK/cargo-target"
mkdir -p "$CARGO_TARGET_DIR"

export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CLANG"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_AR="$AR"
export RUSTFLAGS="-C target-feature=+neon"

echo "Building libtinyasr.a for aarch64-linux-android (NDK: $NDK_DIR)..."
cargo build \
    --manifest-path "$TINYASR_DIR/Cargo.toml" \
    --release \
    --offline \
    --features std,c-api \
    --target aarch64-linux-android \
    --target-dir "$CARGO_TARGET_DIR"

STATIC_LIB="$CARGO_TARGET_DIR/aarch64-linux-android/release/libtinyasr.a"
[[ -f "$STATIC_LIB" ]] || { echo "Expected static library missing: $STATIC_LIB" >&2; exit 1; }

SO_OUT="$ABI_DIR/libtinyasr_jni.so"
echo "Linking $SO_OUT with 16 KB page alignment..."
"$CLANG" \
    -shared -O3 -fPIC -fvisibility=hidden -Wall -Wextra \
    -I"$TINYASR_DIR/include" \
    -Wl,-z,max-page-size=16384 \
    -Wl,-z,common-page-size=16384 \
    -Wl,--gc-sections \
    -Wl,--exclude-libs,ALL \
    -Wl,-soname,libtinyasr_jni.so \
    "$TINYASR_DIR/jni/tinyasr_jni.c" \
    -Wl,--whole-archive "$STATIC_LIB" -Wl,--no-whole-archive \
    -lm -llog \
    -o "$SO_OUT"

"$STRIP" --strip-unneeded "$SO_OUT"

echo "Verifying 16 KB PT_LOAD alignment..."
ALIGN_CHECK="$("$READELF" -l "$SO_OUT" | awk '/LOAD/{print $NF}')"
while read -r align; do
    [[ -z "$align" ]] && continue
    val=$((align))
    if (( val < 16384 )); then
        echo "ERROR: PT_LOAD segment alignment $align is smaller than 16 KB (0x4000)!" >&2
        exit 1
    fi
done <<< "$ALIGN_CHECK"

echo "Verifying exported JNI entrypoints..."
for sym in \
    Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeVersion \
    Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeLoadModels \
    Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeFreeModels \
    Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeDetectLanguage \
    Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeFileNew \
    Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeFilePush \
    Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeFileFinish \
    Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeFileNext \
    Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeFileProgress \
    Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeFileFree
do
    "$NM" -D --defined-only "$SO_OUT" | grep -q " $sym$" || {
        echo "ERROR: Missing exported JNI symbol: $sym" >&2
        exit 1
    }
done

rm -rf "$BUILD_WORK"
ls -lh "$SO_OUT"
