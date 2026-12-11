# Rebuilding the private media tools

These commands run on an x86-64 Ubuntu 24.04 host. Use a location with enough space for the source trees and build files. The Windows build uses MinGW-w64 and produces native x64 binaries.

```bash
sudo apt-get install build-essential cmake meson ninja-build nasm pkg-config xxd patchelf curl xz-utils
sudo apt-get install gcc-mingw-w64-x86-64-posix g++-mingw-w64-x86-64-posix binutils-mingw-w64-x86-64
bash packaging/media/build.sh linux --output target/private-media-linux
bash packaging/media/build.sh windows --output target/private-media-windows
```

`SLIMDEO_MEDIA_JOBS` controls build concurrency. The build downloads and checks the exact source archives listed in `sources.lock`. To rebuild without downloads, extract `sources.tar.xz` and run the enclosed script with the enclosed source archives.

```bash
mkdir media-sources
tar -xf sources.tar.xz -C media-sources
SLIMDEO_MEDIA_SOURCE_CACHE="$PWD/media-sources/sources" \
  bash media-sources/build.sh linux --output rebuilt-media
```

The selected output directory will contain `payload`, with the executables and their shared libraries, an inventory of the build, SHA-256 checksums, and license texts. `sources.tar.xz` in the same directory contains the corresponding sources and build scripts. Publish this archive alongside the installer and portable image from the same build. The Windows target uses the same archives and includes its own recorded build configuration.

The FFmpeg build disables GPL, nonfree and network features. It uses shared FFmpeg libraries that can be replaced with compatible versions. SVT-AV1 provides 4:2:0 encoding and libaom provides 4:2:2 10-bit encoding. dav1d provides AV1 decoding, and libvmaf provides the full-video comparison and its built-in models. Native FFmpeg decoders and filters, including `lut3d`, are retained for the media Slimdeo accepts and the processing it performs. The private tools execute locally and do not require a separate installation or `PATH` entry. [FFmpeg licensing](https://ffmpeg.org/legal.html) · [libaom release sources](https://aomedia.googlesource.com/aom/+/refs/tags/v3.15.3)
