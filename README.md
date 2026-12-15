# Slimdeo

**Make your videos smaller with verified visual quality.** Free and open-source desktop video compression for Windows and Linux.

Slimdeo converts qualified media to AV1 in Matroska (MKV), measures full-video quality, and publishes only smaller, verified outputs. Original files are preserved by default. Processing runs locally and offline.

## Download

- **Windows 11 x64:** [Microsoft Store](https://apps.microsoft.com/detail/9NVKMW8DTQ3N?hl=en-US&gl=US). The [GitHub 0.1.6 beta EXE](https://github.com/Cernunos/Slimdeo/releases/tag/v0.1.6-beta.1) is unsigned.
- **Ubuntu 24.04 LTS amd64:** [GitHub beta DEB](https://github.com/Cernunos/Slimdeo/releases/tag/v0.1.6-beta.1).

Both include Java, FFmpeg and ffprobe. The currently published beta is not the upcoming 0.2.0 release. See [installation and distribution](docs/distribution.md), the [user guide](docs/user-guide.md) and [privacy](docs/confidentialite.md).

## Project documentation

Start with the [documentation index](docs/README.md). The [0.2.0 release plan](docs/release-0.2.0.md) defines the current scope and gates; the [post-release roadmap](docs/roadmap.md) defines deferred work.

## Build from source

Use JDK 25, the Maven Wrapper and qualified FFmpeg/ffprobe with SVT-AV1 and libvmaf. On Ubuntu, JavaFX needs a graphical session with GTK 3.

```bash
./mvnw verify
./mvnw verify -Dmedia.integration=true -Dav1.integration=true
./mvnw javafx:run
```

On Windows use `mvnw.cmd`. See [qualification](docs/qualification.md), [architecture](docs/architecture.md) and [packaging](docs/distribution.md) before changing or distributing code.

## License

[AGPL-3.0-only](LICENSE). See [third-party notices](THIRD_PARTY_NOTICES.md) and [media build instructions](packaging/media/README.md).
