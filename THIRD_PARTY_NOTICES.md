# Third-party notices

Slimdeo source is licensed under [AGPL-3.0-only](LICENSE). The following files and dependencies retain their respective licenses.

| Component | Use and license |
| --- | --- |
| Apache Maven Wrapper 3.3.4 | `mvnw` and `mvnw.cmd` are upstream scripts under [Apache-2.0](LICENSES/Apache-2.0.txt). See the [upstream notice](LICENSES/Maven-Wrapper-NOTICE.txt). |
| OpenJFX | JavaFX dependency obtained through Maven. [OpenJFX license](https://github.com/openjdk/jfx/blob/master/LICENSE) |
| JUnit and ArchUnit | Test-scope dependencies obtained through Maven. [JUnit license](https://github.com/junit-team/junit-framework/blob/main/LICENSE.md) · [ArchUnit license](https://github.com/TNG/ArchUnit/blob/main/LICENSE) |
| FFmpeg and ffprobe | External executables resolved on the `PATH`. Redistribution terms depend on the exact build. [FFmpeg licensing](https://ffmpeg.org/legal.html) |

The repository ships Java source, resources, documentation and build scripts. Native video executables and Java runtimes are provisioned separately during development. Any future installer must record and qualify the exact third-party files it distributes.
