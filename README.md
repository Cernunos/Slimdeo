# Slimdeo

Desktop video compression with quality verification for Windows and Linux.

Slimdeo aims to reduce file size while measuring the quality of the resulting video. It runs locally. Windows 11 and Ubuntu 24.04 are the first platforms targeted for installers.

## Current development build

- Inspect a local video with `ffprobe` to see its codec, dimensions, pixel format, duration and file size.
- Check the detected FFmpeg and ffprobe versions and the availability of the `libsvtav1` encoder and `libvmaf` quality filter.
- Convert a supported local video to AV1 in a Matroska (`.mkv`) file. Choose a target of **95**, **97** or **99** VMAF points. Slimdeo selects an encoder setting and publishes the output only if it is smaller, meets the selected target on the entire video and passes the media checks.
- Use the interface in English or French. A translation can be contributed as a single UTF-8 properties file.

## Convert one or more videos

1. Add one or more files, add a folder, or drop files and folders onto the list. Folder import finds MP4, MOV, Matroska and WebM files. Turn on subfolder scanning before adding a folder to include its descendants.
2. Select a **VMAF target**. The default is **95**. Files are saved beside their sources by default. You can choose a shared output folder and keep the subfolders of each imported folder. Slimdeo appends `-av1` to each base name by default and lets you change the suffix. The output extension is `.mkv`.
3. Optionally switch from a suffix to a naming template. For example, `{nom}-{codec}-{cible}-{index}` gives `Holidays-av1-97-1.mkv` at 97 VMAF points. The preview resolves the file names, including the fixed `.mkv` extension, before you approve them.
4. Review the proposed paths and resolve any names that collide. The preview creates no output folders or videos. Starting the batch processes the ready rows one at a time. Each row shows its own progress and result, with the score and file sizes when available. You can stop the batch and keep the results already published.

The folder scan skips links, Slimdeo's temporary folders, and a separate output folder located inside the imported folder. It works from the approved snapshot. Updating the import before approval can pick up new files.

## Resume a batch and export attempts

Slimdeo saves the approved batch, including its target, exact output paths and results. Reopen Slimdeo and select **Resume batch** to process the remaining entries. A video that was already published is preserved. If the app stopped at the publication boundary, Slimdeo compares the file at the destination with the fingerprint recorded for the verified candidate. It recognizes a match and reports a conflict when the name is occupied by a different file.

The local history records sampled and full-video attempts separately, with actual tool versions, settings, elapsed time and the evidence available for each attempt. **Attempt journal** lets you export a UTF-8 CSV without source or destination paths or fingerprints. Choose an export location on a volume that supports hard links, such as NTFS or ext4. You can also clear the local recorded batch and history from that menu. Your media and separate CSV exports remain on disk.

Slimdeo keeps local state under `%LOCALAPPDATA%\Slimdeo` on Windows and under `$XDG_STATE_HOME/slimdeo` or `~/.local/state/slimdeo` on Linux. A sudden process stop can leave its staging directory on the output volume. The resumed batch does not reuse an incomplete candidate.

The first profile accepts one progressive SDR 8-bit 4:2:0 video track at constant frame rate in an MP4, MOV, Matroska or WebM file, with up to one audio track copied as-is. Inputs with other tracks, chapters, HDR, interlacing or variable frame rate are out of scope. An audio track is accepted only when its encoded packets and timing can be preserved in the output container. This can rule out some MP4 files with AAC priming information that is changed during remuxing.

Slimdeo checks the FFmpeg tools at the start of the batch and validates each ready row before encoding. **Check AV1 tools** shows the versions and features detected. Slimdeo reads the original and stages its own files in the destination folder. Before encoding, it checks that the filename is free, that the destination accepts hard links and whether the file system reports no usable space. Space can run out later because the temporary output size and available capacity can change. Slimdeo publishes the verified result without replacing an existing file, even if another program creates that file during encoding. AV2 and the installers are upcoming milestones.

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
