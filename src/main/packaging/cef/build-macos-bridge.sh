#!/bin/sh
set -eu

if [ "$#" -ne 4 ]; then
    echo "Expected extracted CEF directory, CEF version, patch and output path." >&2
    exit 2
fi

distribution=$1
cef_version=$2
main_thread_patch=$3
library=$4
ceffx_revision=d8341945cbecf2e73ba9b9e050ad32dce49b5206
source_dir="$distribution/ceffx-source"
build_dir="$source_dir/native/build"

git clone --quiet --filter=blob:none --no-checkout https://github.com/techsenger/ceffx.git "$source_dir"
git -C "$source_dir" checkout --quiet --detach "$ceffx_revision"
git -C "$source_dir" apply "$main_thread_patch"

# Upstream looks for the standard archive directory name. Its minimal archive
# contains the same native headers, wrapper sources and release framework.
mkdir -p "$source_dir/native/cef"
ln -s "$distribution" "$source_dir/native/cef/cef_binary_${cef_version}_macosarm64"

# This native target never invokes Ant. The upstream configure check is unused.
cmake -G Ninja -B "$build_dir" -S "$source_dir/native" \
    -DPROJECT_ARCH=arm64 -DCMAKE_BUILD_TYPE=Release -DANT_EXECUTABLE=/usr/bin/true
cmake --build "$build_dir" --target ceffx --parallel 4
cp "$build_dir/Release/mac-aarch64/libceffx.dylib" "$library"
codesign --force --sign - --timestamp=none "$library"
