#!/usr/bin/env bash
# Build a slim libmpv-2.dll for the Windows desktop app, cross-compiled on Linux (or WSL) with llvm-mingw.
#
# The desktop player only uses mpv through its OpenGL / software render API (vo=libmpv), decodes with
# hwdec=auto-copy, plays through WASAPI, and writes JPEG/PNG screenshots and preview frames. So this build keeps
# FFmpeg's decoders, demuxers and network protocols (TLS through Windows' own Schannel), D3D11VA/DXVA2
# decoding (any GPU), dav1d, libass (DirectWrite fonts), libplacebo (OpenGL only), iconv and uchardet for subtitles in other
# encodings, and the filters the audio visualizer and preview frames use. It leaves out what the general-purpose
# builds carry for mpv's own window and scripting: Vulkan/D3D11 output and their shader compilers, Lua and
# JavaScript, Blu-ray/DVD/CD, VapourSynth, Rubber Band, libarchive and almost every encoder.
#
# Versions match scripts/build-android-libmpv.sh (mpv 0.42.0, FFmpeg 9.1, libplacebo, libass, ...).
# Everything is linked statically into the one DLL. No root needed: the toolchain is a downloaded llvm-mingw.
#
# Output: player-mpv-desktop/src/main/prebuilt-libmpv/windows-x86_64/libmpv-2.dll
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_DIR="${1:-$REPO_ROOT/player-mpv-desktop/src/main/prebuilt-libmpv/windows-x86_64}"
WORK="${LIBMPV_WIN_WORK_DIR:-$HOME/yarmiplaytv-libmpv-win}"
JOBS="${JOBS:-$(nproc)}"

LLVM_MINGW="20261104"
LLVM_MINGW_TAR="llvm-mingw-${LLVM_MINGW}-ucrt-ubuntu-22.04-x86_64.tar.xz"

V_ZLIB="1.3.1"
V_LIBICONV="1.18"
V_UCHARDET="0.0.8"
V_FREETYPE="2-15-0"
V_FRIBIDI="1.0.18"
V_HARFBUZZ="15.1.0"
V_LIBASS="0.17.5"
V_DAV1D="1.5.4"
V_NVCODEC="n13.0.19.0"
V_FFMPEG="9.1"
FFMPEG_SHA256="1a4d394ae63d190a526cd052eb4415c156b5c5e2df37efab41a7de0b8fde2433"
V_LIBPLACEBO="7.387.0"
V_MPV="0.42.0"

# Filters the app's lavfi graphs name (AudioVisualizer.kt, MpvFrameGrabber.kt), the plumbing lavfi adds, and the
# ones mpv inserts itself: bwdif (and yadif, its fallback) for the player's Deinterlace toggle.
FILTERS="asplit,showfreqs,showspectrum,scale,format,aformat,aresample,anull,null,anullsink,nullsink,afifo,fifo,buffer,buffersink,abuffer,abuffersink,bwdif,yadif"
# FFmpeg's stamp names its configuration, so changing the filters (or the version) rebuilds it.
FFMPEG_STAMP="ffmpeg-$V_FFMPEG-$(printf '%s' "$FILTERS" | md5sum | cut -c1-8)"

HOST=x86_64-w64-mingw32
SRC="$WORK/src"
PREFIX="$WORK/prefix"
mkdir -p "$SRC" "$PREFIX"

# 1. Toolchain
TOOLCHAIN="$WORK/llvm-mingw-$LLVM_MINGW"
if [ ! -x "$TOOLCHAIN/bin/$HOST-clang" ]; then
    echo "==> Downloading llvm-mingw $LLVM_MINGW..."
    curl -fsSL "https://github.com/mstorsjo/llvm-mingw/releases/download/$LLVM_MINGW/$LLVM_MINGW_TAR" -o "$WORK/llvm-mingw.tar.xz"
    rm -rf "$TOOLCHAIN" && mkdir -p "$TOOLCHAIN"
    tar -xJf "$WORK/llvm-mingw.tar.xz" -C "$TOOLCHAIN" --strip-components=1
    rm -f "$WORK/llvm-mingw.tar.xz"
fi
export PATH="$TOOLCHAIN/bin:$PATH"
export PKG_CONFIG_LIBDIR="$PREFIX/lib/pkgconfig"
export PKG_CONFIG_PATH=""
export CC="$HOST-clang" CXX="$HOST-clang++" AR="$HOST-ar" RANLIB="$HOST-ranlib" STRIP="$HOST-strip"
export CFLAGS="-O2 -I$PREFIX/include"
export CXXFLAGS="-O2 -I$PREFIX/include"
export LDFLAGS="-L$PREFIX/lib"

CROSS="$WORK/cross.ini"
cat > "$CROSS" <<EOF
[binaries]
c = '$HOST-clang'
cpp = '$HOST-clang++'
ar = '$HOST-ar'
strip = '$HOST-strip'
windres = '$HOST-windres'
pkg-config = 'pkg-config'

[built-in options]
c_args = ['-O2', '-I$PREFIX/include']
cpp_args = ['-O2', '-I$PREFIX/include']
c_link_args = ['-L$PREFIX/lib']
cpp_link_args = ['-L$PREFIX/lib']

[properties]
pkg_config_libdir = '$PREFIX/lib/pkgconfig'

[host_machine]
system = 'windows'
cpu_family = 'x86_64'
cpu = 'x86_64'
endian = 'little'
EOF

CMAKE_TOOLCHAIN="$WORK/toolchain.cmake"
cat > "$CMAKE_TOOLCHAIN" <<EOF
set(CMAKE_SYSTEM_NAME Windows)
set(CMAKE_SYSTEM_PROCESSOR x86_64)
set(CMAKE_C_COMPILER $HOST-clang)
set(CMAKE_CXX_COMPILER $HOST-clang++)
set(CMAKE_RC_COMPILER $HOST-windres)
set(CMAKE_FIND_ROOT_PATH $PREFIX $TOOLCHAIN/$HOST)
set(CMAKE_FIND_ROOT_PATH_MODE_PROGRAM NEVER)
set(CMAKE_FIND_ROOT_PATH_MODE_LIBRARY ONLY)
set(CMAKE_FIND_ROOT_PATH_MODE_INCLUDE ONLY)
EOF

die() { echo "FAILED: $*" >&2; exit 1; }

meson_static() { # <source dir> [meson options...]
    local dir="$1"; shift
    rm -rf "$dir/_win"
    meson setup "$dir/_win" "$dir" --cross-file "$CROSS" --prefix "$PREFIX" --libdir lib \
        --buildtype release --default-library static --prefer-static "$@"
    ninja -C "$dir/_win" -j "$JOBS" || die "$dir"
    ninja -C "$dir/_win" install || die "$dir install"
}

fetch_tar() { # <url> <dir>
    [ -d "$2" ] && return
    mkdir -p "$2"
    curl -fsSL "$1" | tar -xz -C "$2" --strip-components=1
}
fetch_git() { # <url> <ref> <dir> [--recurse-submodules]
    [ -d "$3" ] && return
    git clone --depth 1 --branch "$2" ${4:-} "$1" "$3"
}

# 2. Sources (pinned)
echo "==> Fetching sources..."
cd "$SRC"
fetch_tar "https://github.com/madler/zlib/releases/download/v$V_ZLIB/zlib-$V_ZLIB.tar.gz" zlib
fetch_tar "https://ftp.gnu.org/pub/gnu/libiconv/libiconv-$V_LIBICONV.tar.gz" libiconv
if [ ! -d uchardet ]; then
    mkdir uchardet
    curl -fsSL "https://www.freedesktop.org/software/uchardet/releases/uchardet-$V_UCHARDET.tar.xz" | tar -xJ -C uchardet --strip-components=1
fi
fetch_git https://gitlab.freedesktop.org/freetype/freetype.git "VER-$V_FREETYPE" freetype
fetch_git https://github.com/fribidi/fribidi.git "v$V_FRIBIDI" fribidi
fetch_git https://github.com/harfbuzz/harfbuzz.git "$V_HARFBUZZ" harfbuzz
fetch_git https://github.com/libass/libass.git "$V_LIBASS" libass
fetch_git https://code.videolan.org/videolan/dav1d.git "$V_DAV1D" dav1d
fetch_git https://github.com/FFmpeg/nv-codec-headers.git "$V_NVCODEC" nv-codec-headers
if [ ! -d ffmpeg ]; then
    curl -fsSL "https://ffmpeg.org/releases/ffmpeg-$V_FFMPEG.tar.xz" -o "$WORK/ffmpeg.tar.xz"
    echo "$FFMPEG_SHA256  $WORK/ffmpeg.tar.xz" | sha256sum -c -
    mkdir ffmpeg && tar -xJf "$WORK/ffmpeg.tar.xz" -C ffmpeg --strip-components=1
fi
fetch_git https://code.videolan.org/videolan/libplacebo.git "v$V_LIBPLACEBO" libplacebo --recurse-submodules
fetch_git https://github.com/mpv-player/mpv.git "v$V_MPV" mpv

# 3. Libraries. Each finished step leaves a stamp, so a rerun after a failure resumes where it stopped
# (delete $WORK/stamps to build them all again).
step() { if [ -f "$WORK/stamps/$1" ]; then echo "==> $1 (built before)"; return 1; fi; echo "==> $1"; }
stamp() { mkdir -p "$WORK/stamps"; touch "$WORK/stamps/$1"; }

if step zlib; then
    (cd zlib && rm -rf _win && mkdir _win && cd _win &&
        cmake .. -G Ninja -DCMAKE_TOOLCHAIN_FILE="$CMAKE_TOOLCHAIN" -DCMAKE_BUILD_TYPE=Release \
            -DCMAKE_INSTALL_PREFIX="$PREFIX" -DINSTALL_PKGCONFIG_DIR="$PREFIX/lib/pkgconfig" \
            -DZLIB_BUILD_EXAMPLES=OFF -DBUILD_SHARED_LIBS=OFF &&
        ninja -j "$JOBS" && ninja install) || die zlib
    # zlib's CMake installs zlibstatic.a beside a DLL import library; make -lz the static one.
    rm -f "$PREFIX/lib/libzlib.dll.a" "$PREFIX/bin/libzlib.dll"
    if [ -f "$PREFIX/lib/libzlibstatic.a" ]; then cp "$PREFIX/lib/libzlibstatic.a" "$PREFIX/lib/libz.a"; fi
    test -f "$PREFIX/lib/pkgconfig/zlib.pc" || die "zlib.pc"
    stamp zlib
fi

if step libiconv; then
    (cd libiconv && ./configure --host=$HOST --prefix="$PREFIX" --enable-static --disable-shared --disable-nls >/dev/null &&
        make -j "$JOBS" >/dev/null && make install >/dev/null) || die libiconv
    stamp libiconv
fi

if step uchardet; then
    (cd uchardet && rm -rf _win && mkdir _win && cd _win &&
        cmake .. -G Ninja -DCMAKE_TOOLCHAIN_FILE="$CMAKE_TOOLCHAIN" -DCMAKE_BUILD_TYPE=Release \
            -DCMAKE_INSTALL_PREFIX="$PREFIX" -DBUILD_SHARED_LIBS=OFF -DBUILD_BINARY=OFF -DBUILD_STATIC=ON &&
        ninja -j "$JOBS" && ninja install) || die uchardet
    stamp uchardet
fi

if step freetype; then
    meson_static freetype -Dbrotli=disabled -Dbzip2=disabled -Dharfbuzz=disabled -Dpng=disabled -Dzlib=system
    stamp freetype
fi
if step fribidi; then
    meson_static fribidi -Ddocs=false -Dbin=false -Dtests=false
    stamp fribidi
fi
if step harfbuzz; then
    meson_static harfbuzz -Dtests=disabled -Ddocs=disabled -Dutilities=disabled -Dglib=disabled -Dgobject=disabled \
        -Dcairo=disabled -Dicu=disabled -Dfreetype=enabled -Dintrospection=disabled
    stamp harfbuzz
fi
if step libass; then
    meson_static libass -Dfontconfig=disabled -Ddirectwrite=enabled -Dlibunibreak=disabled -Dasm=enabled \
        -Dtest=disabled -Dcompare=disabled -Dprofile=disabled -Dfuzz=disabled -Dcheckasm=disabled
    stamp libass
fi
if step dav1d; then
    meson_static dav1d -Denable_tools=false -Denable_tests=false
    stamp dav1d
fi
if step nv-codec-headers; then
    make -C nv-codec-headers PREFIX="$PREFIX" install >/dev/null || die nv-codec-headers
    stamp nv-codec-headers
fi

if step "$FFMPEG_STAMP"; then
    (cd ffmpeg && rm -rf _win && mkdir _win && cd _win &&
        ../configure --prefix="$PREFIX" --target-os=mingw32 --arch=x86_64 --cross-prefix=$HOST- \
            --cc="$HOST-clang" --cxx="$HOST-clang++" --pkg-config=pkg-config --pkg-config-flags=--static \
            --enable-static --disable-shared --disable-programs --disable-doc --disable-debug \
            --disable-autodetect --enable-w32threads --enable-schannel --enable-zlib --enable-iconv \
            --enable-d3d11va --enable-dxva2 --enable-ffnvcodec --enable-nvdec --enable-libdav1d \
            --disable-encoders --enable-encoder=mjpeg,png \
            --disable-muxers --disable-devices --disable-filters --enable-filter="$FILTERS" \
            --disable-vulkan --disable-amf --disable-cuda-llvm \
            --extra-cflags="-I$PREFIX/include" --extra-ldflags="-L$PREFIX/lib" &&
        make -j "$JOBS" && make install >/dev/null) || die FFmpeg
    stamp "$FFMPEG_STAMP"
fi

if step libplacebo; then
    meson_static libplacebo -Dvulkan=disabled -Dopengl=enabled -Dd3d11=disabled -Dglslang=disabled -Dshaderc=disabled \
        -Dlcms=disabled -Ddovi=enabled -Dlibdovi=disabled -Ddemos=false -Dtests=false -Dbench=false -Dfuzz=false \
        -Dunwind=disabled -Dxxhash=disabled
    stamp libplacebo
fi

# 4. mpv as one DLL with everything above linked in. -liconv in the link flags: mpv's iconv check finds
# GNU libiconv's header, which renames iconv_open to libiconv_open, but doesn't link the library for it. -lc++:
# uchardet, HarfBuzz and libplacebo are C++, and mpv links with the C driver. No CUDA decoding: mpv 0.42.0 can't
# build it without CUDA-GL interop, and auto-copy decodes with D3D11VA on NVIDIA cards as well.
echo "==> mpv $V_MPV"
# mpv 0.42.0 compiles d3d11_helpers.c (and checks the headers for DXGI_DEBUG_D3D11) only with its D3D11, ANGLE or
# Vulkan output, but its D3D11 video filter, built with d3d-hwaccel, needs it too. Build it on Windows always.
git -C mpv checkout -- meson.build video/out/gpu/d3d11_helpers.h
sed -i 's/^if features\[.d3d11.\] or features\[.egl-angle-win32.\] or (features\[.vulkan.\] and win32)$/if true # yarmiplaytv: d3d11_helpers.c for vf_d3d11vpp/' mpv/meson.build
grep -q "^if true # yarmiplaytv" mpv/meson.build || die "mpv meson.build patch"
rm -rf mpv/_win
meson setup mpv/_win mpv --cross-file "$CROSS" --prefix "$PREFIX" --libdir lib --buildtype release \
    --default-library shared \
    -Dlibmpv=true -Dcplayer=false -Dtests=false -Dgpl=true \
    -Dc_link_args="-L$PREFIX/lib -static -static-libgcc -static-libstdc++ -Wl,--gc-sections -liconv -lc++" \
    -Dcpp_link_args="-L$PREFIX/lib -static -static-libgcc -static-libstdc++ -Wl,--gc-sections -liconv -lc++" \
    -Dlua=disabled -Djavascript=disabled -Dcplugins=disabled -Dlibarchive=disabled -Dlibbluray=disabled \
    -Ddvdnav=disabled -Dcdda=disabled -Drubberband=disabled -Dvapoursynth=disabled -Dlcms2=disabled \
    -Dzimg=disabled -Dlibcurl=disabled -Djpeg=disabled -Dsdl2-audio=disabled -Dsdl2-video=disabled \
    -Dsdl2-gamepad=disabled -Dopenal=disabled -Dcaca=disabled -Dsixel=disabled -Dvulkan=disabled \
    -Dshaderc=disabled -Dspirv-cross=disabled -Dd3d11=disabled -Ddirect3d=disabled -Damf=disabled \
    -Degl-angle=disabled -Degl-angle-lib=disabled -Degl-angle-win32=disabled -Dgl-dxinterop=disabled \
    -Dgl=enabled -Dgl-win32=enabled -Dplain-gl=enabled -Dd3d-hwaccel=enabled -Dcuda-hwaccel=disabled \
    -Dcuda-interop=disabled -Dwasapi=enabled -Diconv=enabled -Duchardet=enabled -Dzlib=enabled \
    -Dwin32-smtc=disabled
ninja -C mpv/_win -j "$JOBS" || die mpv

DLL="mpv/_win/libmpv-2.dll"
test -f "$DLL"
$HOST-strip --strip-unneeded "$DLL"

# 5. Check: one self-contained DLL exporting the client and render APIs, importing only Windows' own DLLs.
echo "==> Verifying $DLL"
IMPORTS=$($HOST-objdump -p "$DLL" | sed -n 's/^\s*DLL Name: //p' | tr 'A-Z' 'a-z' | sort -u)
echo "$IMPORTS" | sed 's/^/    imports /'
if echo "$IMPORTS" | grep -Eqv '^(api-ms-win-|kernel32|user32|gdi32|advapi32|shell32|ole32|oleaut32|ws2_32|bcrypt|crypt32|secur32|winmm|avrt|opengl32|dwrite|mfplat|shlwapi|uuid|version|ncrypt|ntdll|imm32|winmm|psapi|d3d11|dxgi|d3d9|dxva2|setupapi|userenv|propsys|mmdevapi|dwmapi|shcore|uxtheme)'; then
    echo "Unexpected DLL import above: the build isn't self-contained" >&2
    exit 1
fi
for sym in mpv_create mpv_initialize mpv_command mpv_render_context_create mpv_render_context_render; do
    $HOST-objdump -p "$DLL" | grep -q "\b$sym\b" || { echo "missing export $sym" >&2; exit 1; }
done

mkdir -p "$OUT_DIR"
cp "$DLL" "$OUT_DIR/libmpv-2.dll"
ls -lh "$OUT_DIR/libmpv-2.dll"
echo "==> DONE: $OUT_DIR/libmpv-2.dll"
