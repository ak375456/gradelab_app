#!/usr/bin/env bash
set -euo pipefail

ndk="$1"
download="$2"
jni="$3"
assets="$4"
sources="$(cd "$(dirname "$0")" && pwd)"
version=7.1.6
checksum=d1406dea139dba8b99409d78222272fe25fe30cc5dad7e11c70874f45e4ed17f
archive="$download/ffmpeg-$version.tar.xz"
upstream="https://ffmpeg.org/releases/ffmpeg-$version.tar.xz"
vpx_version=1.16.0
vpx_checksum=b19c48b6384c5f9352d4c861a9659e3e7041918aad23da63e84559674816adac
vpx_archive="$download/libvpx-$vpx_version.tar.gz"
vpx_upstream="https://storage.googleapis.com/downloads.webmproject.org/releases/webm/libvpx-$vpx_version.tar.gz"

case "$(uname -s)" in
    Darwin) host=darwin-x86_64 ;;
    Linux) host=linux-x86_64 ;;
    *) printf '%s\n' 'Building ProRes requires a macOS or x86-64 Linux Android NDK host.' >&2; exit 1 ;;
esac
tools="$ndk/toolchains/llvm/prebuilt/$host/bin"
test -x "$tools/clang"
mkdir -p "$download" "$jni" "$assets"

verify_archive() {
    if command -v shasum >/dev/null; then
        printf '%s  %s\n' "$1" "$2" | shasum -a 256 -c - >/dev/null
    else
        printf '%s  %s\n' "$1" "$2" | sha256sum -c - >/dev/null
    fi
}

fetch_archive() {
    local url="$1" destination="$2" expected="$3"
    if ! test -f "$destination" || ! verify_archive "$expected" "$destination"; then
        curl --fail --silent --show-error --location --retry 2 --connect-timeout 20 --max-time 600 "$url" -o "$destination.part"
        verify_archive "$expected" "$destination.part"
        mv "$destination.part" "$destination"
    fi
}
fetch_archive "$upstream" "$archive" "$checksum"
fetch_archive "$vpx_upstream" "$vpx_archive" "$vpx_checksum"

# FFmpeg's makefiles do not support spaces in their working directories.
work="$(mktemp -d /tmp/gradelab-prores.XXXXXXXX)"
trap 'rm -rf "$work"' EXIT
tar -xJf "$archive" -C "$work"
tar -xzf "$vpx_archive" -C "$work"
ffmpeg="$work/ffmpeg-$version"
vpx="$work/libvpx-$vpx_version"
make_jobs="${GRADELAB_NATIVE_JOBS:-$(getconf _NPROCESSORS_ONLN)}"

for abi in arm64-v8a x86_64; do
    case "$abi" in
        arm64-v8a) arch=aarch64; target=aarch64-linux-android; vpx_target=arm64-android-gcc ;;
        x86_64) arch=x86_64; target=x86_64-linux-android; vpx_target=generic-gnu ;;
    esac
    build="$work/build-$abi"
    prefix="$work/install-$abi"
    vpx_build="$work/vpx-build-$abi"
    vpx_prefix="$work/vpx-install-$abi"
    mkdir -p "$build" "$vpx_build" "$jni/$abi"
    (
        cd "$vpx_build"
        CC="$tools/${target}33-clang" CXX="$tools/${target}33-clang++" \
            AS="$tools/${target}33-clang" LD="$tools/${target}33-clang" \
            AR="$tools/llvm-ar" STRIP="$tools/llvm-strip" \
            "$vpx/configure" --target="$vpx_target" --prefix="$vpx_prefix" \
            --disable-examples --disable-tools --disable-docs --disable-unit-tests \
            --disable-vp8 --disable-vp9-decoder --disable-shared --enable-static --enable-pic --enable-vp9-highbitdepth
        make -s -j"$make_jobs"
        make -s install
    )
    (
        cd "$build"
        "$ffmpeg/configure" \
            --prefix="$prefix" --arch="$arch" --target-os=android --enable-cross-compile \
            --cc="$tools/clang --target=${target}33" --ar="$tools/llvm-ar" \
            --nm="$tools/llvm-nm" --ranlib="$tools/llvm-ranlib" --strip="$tools/llvm-strip" \
            --disable-autodetect --disable-everything --disable-network --disable-programs \
            --disable-doc --disable-debug --disable-avdevice --disable-avfilter \
            --disable-postproc --disable-x86asm --disable-static --enable-shared \
            --enable-decoder=h264,hevc,prores,alac,pcm_s16le,pcm_s16be,pcm_s24le,pcm_s24be,pcm_s32le,pcm_s32be,pcm_f32le,pcm_f32be,pcm_f64le,pcm_f64be \
            --enable-libvpx --enable-encoder=prores_ks,libvpx_vp9,aac \
            --enable-demuxer=mov --enable-muxer=mov,mp4 --enable-protocol=file \
            --extra-cflags="-I$vpx_prefix/include" \
            --extra-ldflags="-L$vpx_prefix/lib -Wl,-z,max-page-size=16384"
        make -s -j"$make_jobs"
        make -s install
    )
    for library in avcodec avformat avutil swscale swresample; do
        cp "$prefix/lib/lib$library.so" "$jni/$abi/"
    done
    "$tools/clang" --target="${target}33" -std=c11 -O2 -fPIC -fvisibility=hidden -shared \
        -Wl,-z,max-page-size=16384 -Wl,-z,defs -Wl,-soname,libgradelab_prores.so \
        -I"$prefix/include" -L"$prefix/lib" \
        "$sources/prores_export.c" "$sources/prores_jni.c" "$sources/prores_frames.c" \
        -lavformat -lavcodec -lswscale -lswresample -lavutil -lGLESv3 -lm -o "$jni/$abi/libgradelab_prores.so"
done

notices="$assets/third_party/ffmpeg"
mkdir -p "$notices"
cp "$ffmpeg/COPYING.LGPLv2.1" "$ffmpeg/LICENSE.md" "$archive" "$sources/build-android.sh" "$notices/"
printf 'FFmpeg %s is dynamically linked.\nSource: %s\nSHA-256: %s\n' "$version" "$upstream" "$checksum" > "$notices/SOURCE.txt"
vpx_notices="$assets/third_party/libvpx"
mkdir -p "$vpx_notices"
cp "$vpx/LICENSE" "$vpx/PATENTS" "$vpx/AUTHORS" "$vpx_notices/"
printf 'libvpx %s is linked into FFmpeg.\nSource: %s\nSHA-256: %s\n' "$vpx_version" "$vpx_upstream" "$vpx_checksum" > "$vpx_notices/SOURCE.txt"
