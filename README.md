# Slimdeo

Desktop video compression with quality verification for Windows and Linux.

Slimdeo aims to reduce file size while measuring the quality of the resulting video. It runs locally. Windows 11 and Ubuntu 24.04 are the first platforms targeted for installers.

## Current development build

- Inspect a local video with `ffprobe` to see its codec, dimensions, pixel format, duration and file size.
- Check the detected FFmpeg and ffprobe versions and the availability of the `libsvtav1` encoder and `libvmaf` quality filter.
- Convert a supported local video to AV1 in a Matroska (`.mkv`) file. Choose a target of **95**, **97** or **99** VMAF points. Slimdeo selects an encoder setting and publishes the output only if it is smaller, meets the selected target on the entire video and passes the media checks.
- Use the interface in English or French. A translation can be contributed as a single UTF-8 properties file.

## Convert a video

1. Select a **VMAF target**. The default is **95**. A higher target can require more encoding work and leave less room for file size savings.
2. Select **Convert to AV1**, choose the source, then choose a new `.mkv` filename. Slimdeo checks the tools and output location before encoding. You can also run **Check AV1 tools** at any time to see the version and features detected.
3. Wait for Slimdeo to test settings, encode and verify the full output. The result shows the chosen target, the measured score when available, the file sizes and the outcome.

The first profile accepts one progressive SDR 8-bit 4:2:0 video track at constant frame rate in an MP4, MOV, Matroska or WebM file, with up to one audio track copied as-is. Inputs with other tracks, chapters, HDR, interlacing or variable frame rate are out of scope. An audio track is accepted only when its encoded packets and timing can be preserved in the output container. This can rule out some MP4 files with AAC priming information that is changed during remuxing.

Slimdeo reads the original and stages its own files in the destination folder. Before encoding, it checks that the filename is free, that the destination accepts hard links and whether the file system reports no usable space. Space can run out later because the temporary output size and available capacity can change. Slimdeo publishes the verified result without replacing an existing file, even if another program creates that file during encoding. AV2 and the installers are upcoming milestones.

## Run from source

Install JDK 25 and add the folder containing `ffmpeg` and `ffprobe` to the `PATH` using an absolute path. Restart Slimdeo after changing the `PATH`. The wrapper downloads Maven 3.10.3. On Ubuntu, the UI requires a graphical session with GTK 3.

```bash
./mvnw verify
./mvnw verify -Dmedia.integration=true
./mvnw verify -Dmedia.integration=true -Dav1.integration=true
./mvnw javafx:run
```

On Windows, use `.\mvnw.cmd` in place of `./mvnw`. The first command runs unit and architecture tests. The second adds inspection tests. The third also runs full AV1 conversion tests on synthetic media and requires FFmpeg with `libsvtav1` and `libvmaf`. The last command opens the desktop application.

## Project structure

The Java sources share the `io.github.cernunos.slimdeo` namespace.

| Package | Responsibility |
| --- | --- |
| `bootstrap` | Assembles the application and starts JavaFX |
| `exposition.javafx` | Video selection, progress, results and translations |
| `application` | Inspection and tool diagnostics contracts, AV1 conversion use case |
| `domain` | Policy and evidence for accepting a conversion |
| `infrastructure` | FFmpeg and ffprobe adapters and safe file publication |

Develop in focused changes that include tests and relevant documentation. The architecture and current roadmap are documented in French. [Architecture](docs/architecture.md) · [Domain model](docs/modele-metier.md) · [Translations](docs/traductions.md) · [Installer qualification](docs/qualification.md)

## License

[AGPL-3.0-only](LICENSE). See [third-party notices](THIRD_PARTY_NOTICES.md) for the Maven Wrapper and external dependencies.
