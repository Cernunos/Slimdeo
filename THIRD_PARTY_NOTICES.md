# Third-party notices

Slimdeo source is licensed under [AGPL-3.0-only](LICENSE). The following files and dependencies retain their respective licenses.

| Component | Use and license |
| --- | --- |
| Apache Maven Wrapper 3.3.4 | `mvnw` and `mvnw.cmd` are upstream scripts under [Apache-2.0](LICENSES/Apache-2.0.txt). See the [upstream notice](LICENSES/Maven-Wrapper-NOTICE.txt). |
| OpenJFX | JavaFX dependency obtained through Maven. [OpenJFX license](https://github.com/openjdk/jfx/blob/master/LICENSE) |
| OpenJDK | An installer includes a runtime built from the JDK identified in the packaging workflow. The runtime includes its legal notices. The CI packages use Eclipse Temurin. [Eclipse Temurin release sources](https://github.com/adoptium/temurin25-binaries/releases) · [OpenJDK 25 updates](https://github.com/openjdk/jdk25u) |
| JUnit and ArchUnit | Test-scope dependencies obtained through Maven. [JUnit license](https://github.com/junit-team/junit-framework/blob/main/LICENSE.md) · [ArchUnit license](https://github.com/TNG/ArchUnit/blob/main/LICENSE) |
| FFmpeg and ffprobe | Private executables in the installed application, built under LGPL-2.1-or-later with replaceable shared FFmpeg libraries. See the [media build instructions](packaging/media/README.md) and [FFmpeg licensing](https://ffmpeg.org/legal.html). |
| SVT-AV1, libaom, libvmaf, dav1d and zlib | AV1 encoding, quality measurement, software decoding and PNG compression in the private media build. The payload includes the upstream licenses and applicable patent notices. [Pinned source archives](packaging/media/sources.lock) |
| GCC and MinGW-w64 runtime components | The Windows media build carries the toolchain runtime notices in its license directory. |

The installer contains the Slimdeo app, OpenJFX, the embedded Java runtime and its private media tools. The `app/media` directory of the image contains the media licenses, build configuration and file checksums. The distribution includes `sources.tar.xz` with the corresponding media sources and build instructions. The separate GPL FFmpeg build used to generate some development test inputs stays in the test workflow.
