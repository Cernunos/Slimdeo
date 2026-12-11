# Slimdeo

Desktop video compression with quality verification for Windows and Linux.

Slimdeo aims to reduce file size while measuring the quality of the resulting video. It runs locally. Windows 11 and Ubuntu 24.04 are the first platforms targeted for installers.

## Current development build

- Inspect a local video with `ffprobe` to see its codec, dimensions, pixel format, duration and file size.
- Check whether the installed FFmpeg provides the `libsvtav1` encoder and the `libvmaf` quality filter.
- The tested domain policy requires full-file VMAF evidence, successful media checks and a strictly smaller output. The conversion workflow will apply this policy.
- Use the interface in English or French. A translation can be contributed as a single UTF-8 properties file.

Video inspection leaves the source file untouched. Encoding, publishing a converted file, AV2 and installers are upcoming milestones.

## Run from source

Install JDK 25 and make `ffmpeg` and `ffprobe` available on the `PATH`. The wrapper downloads Maven 3.10.3. On Ubuntu, the UI requires a graphical session with GTK 3.

```bash
./mvnw verify
./mvnw verify -Dmedia.integration=true
./mvnw javafx:run
```

On Windows, use `.\mvnw.cmd` in place of `./mvnw`. The first command runs unit and architecture tests. The second also runs integration tests using external tools and synthetic video. The third opens the desktop application.

## Project structure

The Java sources share the `io.github.cernunos.slimdeo` namespace.

| Package | Responsibility |
| --- | --- |
| `bootstrap` | Assembles the application and starts JavaFX |
| `exposition.javafx` | Video selection, progress, results and translations |
| `application` | Contracts for inspection and tool diagnostics |
| `domain` | Policy and evidence for accepting a conversion |
| `infrastructure` | FFmpeg and ffprobe adapters |

Develop in focused changes that include tests and relevant documentation. The architecture and current roadmap are documented in French. [Architecture](docs/architecture.md) · [Domain model](docs/modele-metier.md) · [Translations](docs/traductions.md) · [Installer qualification](docs/qualification.md)

## License

[AGPL-3.0-only](LICENSE). See [third-party notices](THIRD_PARTY_NOTICES.md) for the Maven Wrapper and external dependencies.
