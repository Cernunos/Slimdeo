#!/usr/bin/env bash
# SPDX-License-Identifier: AGPL-3.0-only

set -euo pipefail
export LC_ALL=C

die() {
    echo "$*" >&2
    exit 1
}

if [[ $# != 3 || $2 != --output || ( $1 != linux && $1 != windows ) ]]; then
    die "Usage: bash packaging/media/build.sh linux|windows --output NEW_DIRECTORY"
fi
target=$1
output=$(realpath -m -- "$3")
script_dir=$(cd -- "$(dirname -- "$0")" && pwd)
[[ $(uname -s) == Linux && $(uname -m) == x86_64 ]] || die "An x86-64 Linux build host is required."
[[ ! -e $output && ! -L $output ]] || die "The output path already exists: $output"

required_tools=(curl sha256sum tar xz make cmake meson ninja nasm xxd pkg-config)
if [[ $target == linux ]]; then
    required_tools+=(gcc g++ readelf patchelf)
else
    required_tools+=(x86_64-w64-mingw32-gcc-posix x86_64-w64-mingw32-g++-posix x86_64-w64-mingw32-objdump)
fi
for tool in "${required_tools[@]}"; do
    command -v "$tool" >/dev/null || die "Missing build tool: $tool"
done

jobs=${SLIMDEO_MEDIA_JOBS:-$(nproc)}
[[ $jobs =~ ^[1-9][0-9]*$ ]] || die "SLIMDEO_MEDIA_JOBS must be a positive number."
mkdir -p -- "$(dirname -- "$output")"
stage=$(mktemp -d -- "$(dirname -- "$output")/.slimdeo-media.XXXXXXXX")
trap 'rm -rf -- "$stage"' EXIT
source_archive=$stage/corresponding-source
distribution=$stage/distribution
payload=$distribution/payload
libraries=$stage/libraries
programs=$stage/programs
mkdir -p -- "$source_archive/sources" "$payload/LICENSES" "$stage/upstream"

while read -r archive expected url; do
    [[ -n $archive && $archive != \#* ]] || continue
    source_file=$source_archive/sources/$archive
    if [[ -n ${SLIMDEO_MEDIA_SOURCE_CACHE:-} && -f $SLIMDEO_MEDIA_SOURCE_CACHE/$archive ]]; then
        cp -- "$SLIMDEO_MEDIA_SOURCE_CACHE/$archive" "$source_file"
    else
        curl --fail --silent --show-error --location --retry 3 --max-time 180 --output "$source_file" "$url"
    fi
    printf '%s  %s\n' "$expected" "$source_file" | sha256sum --check
    tar -xaf "$source_file" -C "$stage/upstream" --no-same-owner
done < "$script_dir/sources.lock"

svt_source=$stage/upstream/SVT-AV1-v3.1.2
aom_source=$stage/upstream/libaom-3.15.3
vmaf_source=$stage/upstream/vmaf-3.0.0
dav1d_source=$stage/upstream/dav1d-1.5.3
zlib_source=$stage/upstream/zlib-1.4
ffmpeg_source=$stage/upstream/ffmpeg-8.1.4
cmake_target=()
meson_target=()
ffmpeg_target=()
ffmpeg_cxx_runtime=-lstdc++

if [[ $target == windows ]]; then
    cross=x86_64-w64-mingw32
    toolchain_docs=$(dirname -- "$(command -v "$cross-gcc-posix")")/../share/doc
    ffmpeg_cxx_runtime=$("$cross-g++-posix" -print-file-name=libstdc++.a)
    winpthread=$("$cross-gcc-posix" -print-file-name=libwinpthread-1.dll)
    [[ -f $ffmpeg_cxx_runtime && -f $winpthread ]] || die "Missing the MinGW-w64 C++ or thread runtime."
    cat > "$stage/mingw.ini" <<'EOF'
[binaries]
c = 'x86_64-w64-mingw32-gcc-posix'
cpp = 'x86_64-w64-mingw32-g++-posix'
ar = 'x86_64-w64-mingw32-ar'
strip = 'x86_64-w64-mingw32-strip'
windres = 'x86_64-w64-mingw32-windres'
pkg-config = 'pkg-config'

[host_machine]
system = 'windows'
cpu_family = 'x86_64'
cpu = 'x86_64'
endian = 'little'
EOF
    cmake_target=(-DCMAKE_SYSTEM_NAME=Windows -DCMAKE_C_COMPILER="$cross-gcc-posix"
        -DCMAKE_CXX_COMPILER="$cross-g++-posix" -DCMAKE_RC_COMPILER="$cross-windres")
    meson_target=(--cross-file "$stage/mingw.ini")
    ffmpeg_target=(--enable-cross-compile --target-os=mingw32 --arch=x86_64 --cross-prefix="$cross-"
        --cc="$cross-gcc-posix" --cxx="$cross-g++-posix"
        '--extra-ldflags=-static-libgcc')
fi

cmake -S "$svt_source" -B "$stage/svt-build" -G Ninja "${cmake_target[@]}" \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$libraries" -DCMAKE_INSTALL_LIBDIR=lib \
    -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DBUILD_SHARED_LIBS=OFF -DBUILD_APPS=OFF -DBUILD_TESTING=OFF \
    -DSVT_AV1_LTO=OFF -DEXCLUDE_HASH=ON
cmake --build "$stage/svt-build" --parallel "$jobs"
cmake --install "$stage/svt-build"

cmake -S "$aom_source" -B "$stage/aom-build" -G Ninja "${cmake_target[@]}" \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$libraries" -DCMAKE_INSTALL_LIBDIR=lib \
    -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DBUILD_SHARED_LIBS=OFF -DAOM_TARGET_CPU=x86_64 \
    -DCONFIG_AV1_ENCODER=1 -DCONFIG_AV1_HIGHBITDEPTH=1 -DCONFIG_AV1_DECODER=0 \
    -DENABLE_APPS=OFF -DENABLE_DOCS=OFF -DENABLE_EXAMPLES=OFF -DENABLE_TESTDATA=OFF \
    -DENABLE_TESTS=OFF -DENABLE_TOOLS=OFF
cmake --build "$stage/aom-build" --parallel "$jobs"
cmake --install "$stage/aom-build"

cmake -S "$zlib_source" -B "$stage/zlib-build" -G Ninja "${cmake_target[@]}" \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$libraries" -DCMAKE_INSTALL_LIBDIR=lib \
    -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DZLIB_BUILD_SHARED=OFF -DZLIB_BUILD_STATIC=ON -DZLIB_BUILD_TESTING=OFF
cmake --build "$stage/zlib-build" --parallel "$jobs"
cmake --install "$stage/zlib-build"
if [[ $target == windows ]]; then
    # zlib's static-only MinGW build installs libzs.a while its pkg-config file names libz.
    sed -i 's/-lz$/-lzs/' "$libraries/lib/pkgconfig/zlib.pc"
fi

build_library() {
    local name=$1 source=$2
    shift 2
    local build=$stage/$name-build
    meson setup "$build" "$source" "${meson_target[@]}" --buildtype=release --prefix "$libraries" \
        --libdir lib -Ddefault_library=static -Db_staticpic=true "$@"
    meson compile -C "$build" --jobs "$jobs"
    meson install -C "$build" --no-rebuild
}

build_library vmaf "$vmaf_source/libvmaf" -Denable_tests=false -Denable_docs=false -Dbuilt_in_models=true
build_library dav1d "$dav1d_source" -Denable_tools=false -Denable_examples=false -Denable_tests=false

ffmpeg_settings=(--prefix="$programs" --disable-autodetect --enable-shared --disable-static
    --disable-gpl --disable-nonfree --disable-version3 --disable-network --disable-ffplay --disable-doc --disable-debug
    --disable-encoders --enable-encoder=ffv1,flac,libaom_av1,libsvtav1,pcm_f32le,pcm_s16le,pcm_s24le,png,rawvideo,wrapped_avframe
    --disable-decoder=libaom_av1 --enable-filter=lut3d
    --enable-libaom --enable-libsvtav1 --enable-libvmaf --enable-libdav1d --enable-zlib
    --pkg-config=pkg-config --pkg-config-flags=--static
    --extra-libs="$ffmpeg_cxx_runtime")
mkdir -- "$stage/ffmpeg-build"
(
    cd -- "$stage/ffmpeg-build"
    export PKG_CONFIG_PATH= PKG_CONFIG_LIBDIR="$libraries/lib/pkgconfig"
    "$ffmpeg_source/configure" "${ffmpeg_settings[@]}" "${ffmpeg_target[@]}"
    make -j "$jobs"
    make install
)

if [[ $target == linux ]]; then
    install -m 755 -- "$programs/bin/ffmpeg" "$programs/bin/ffprobe" "$payload/"
    for lib in "$programs"/lib/lib*.so.*; do
        [[ ! -L $lib ]] || continue
        soname=$(readelf -d "$lib" | awk '$2 == "(SONAME)" {gsub(/[][]/, "", $5); print $5}')
        [[ -n $soname ]] || die "Missing shared-library name: $lib"
        install -m 755 -- "$lib" "$payload/$soname"
    done
    patchelf --set-rpath '$ORIGIN' "$payload/ffmpeg"
    patchelf --set-rpath '$ORIGIN' "$payload/ffprobe"
    for lib in "$payload"/lib*.so.*; do
        patchelf --set-rpath '$ORIGIN' "$lib"
    done
else
    install -m 755 -- "$programs/bin/ffmpeg.exe" "$programs/bin/ffprobe.exe" "$programs"/bin/*.dll "$payload/"
    install -m 755 -- "$winpthread" "$payload/libwinpthread-1.dll"
    # C++ and GCC support are linked into our DLLs. Winpthreads is the one additional
    # DLL provided beside them. Other toolchain imports would prevent a stock Windows launch.
    for binary in "$payload"/*.exe "$payload"/*.dll; do
        imports=$(x86_64-w64-mingw32-objdump -p "$binary")
        if grep -Eiq 'DLL Name: (libgcc|libstdc\+\+|libgomp|zlib1)' <<< "$imports"; then
            die "Unexpected external compiler runtime dependency: $binary"
        fi
    done
fi

install -m 644 -- "$ffmpeg_source/COPYING.LGPLv2.1" "$payload/LICENSES/FFmpeg-LGPL-2.1.txt"
install -m 644 -- "$ffmpeg_source/LICENSE.md" "$payload/LICENSES/FFmpeg-notices.txt"
install -m 644 -- "$svt_source/LICENSE.md" "$payload/LICENSES/SVT-AV1-license.txt"
install -m 644 -- "$svt_source/LICENSE-BSD2.md" "$payload/LICENSES/SVT-AV1-BSD2.txt"
install -m 644 -- "$svt_source/PATENTS.md" "$payload/LICENSES/SVT-AV1-patents.txt"
install -m 644 -- "$aom_source/LICENSE" "$payload/LICENSES/libaom-BSD2.txt"
install -m 644 -- "$aom_source/PATENTS" "$payload/LICENSES/libaom-patents.txt"
install -m 644 -- "$aom_source/AUTHORS" "$payload/LICENSES/libaom-authors.txt"
install -m 644 -- "$vmaf_source/LICENSE" "$payload/LICENSES/VMAF-license.txt"
install -m 644 -- "$dav1d_source/COPYING" "$payload/LICENSES/dav1d-license.txt"
install -m 644 -- "$zlib_source/LICENSE" "$payload/LICENSES/zlib-license.txt"
install -m 644 -- "$script_dir/NOTICE.txt" "$payload/LICENSES/"
if [[ $target == windows ]]; then
    install -m 644 -- "$toolchain_docs/mingw-w64-x86-64-dev/copyright" "$payload/LICENSES/MinGW-w64-notices.txt"
    install -m 644 -- "$toolchain_docs/gcc-mingw-w64-base/copyright" "$payload/LICENSES/GCC-runtime-notices.txt"
fi

{
    printf 'Slimdeo private media tools (%s x86-64)\n\n' "$target"
    printf 'Components: FFmpeg 8.1.4, SVT-AV1 3.1.2, libaom 3.15.3, VMAF 3.0.0, dav1d 1.5.3, zlib 1.4\n'
    printf 'Source and instructions: sources.tar.xz from the same Slimdeo distribution.\n\n'
    printf 'FFmpeg configure arguments:\n'
    printf '%s\n' "${ffmpeg_settings[@]}" "${ffmpeg_target[@]}"
    printf '\nToolchain:\n'
    if [[ $target == linux ]]; then gcc --version; else x86_64-w64-mingw32-gcc-posix --version; fi
    nasm --version
    cmake --version
    meson --version
} > "$payload/BUILD-INFO.txt"
(
    cd -- "$payload"
    find . -type f ! -name SHA256SUMS -printf '%P\0' | sort -z | xargs -0 sha256sum > SHA256SUMS
)

install -m 644 -- "$script_dir/build.sh" "$script_dir/sources.lock" "$script_dir/NOTICE.txt" \
    "$script_dir/README.md" "$source_archive/"
if [[ -f $script_dir/COPYING-SLIMDEO ]]; then
    install -m 644 -- "$script_dir/COPYING-SLIMDEO" "$source_archive/"
else
    install -m 644 -- "$script_dir/../../LICENSE" "$source_archive/COPYING-SLIMDEO"
fi
cp -- "$payload/BUILD-INFO.txt" "$source_archive/"
XZ_OPT='-T2 -1' tar -cJf "$distribution/sources.tar.xz" -C "$source_archive" .
mv -T -- "$distribution" "$output"
printf 'Media payload: %s/payload\nCorresponding source: %s/sources.tar.xz\n' "$output" "$output"
