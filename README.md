# Slimdeo

Desktop video compression with quality verification for Windows and Linux.

Slimdeo aims to reduce file size while measuring the quality of the resulting video. It runs locally. Windows 11 and Ubuntu 24.04 are the first platforms targeted for installers.

[Feuille de route](docs/feuille-de-route.md) · [Audit du dépôt du 12 décembre 2026](docs/audit-2026-12-12.md) · [Architecture](docs/architecture.md)

## Télécharger et installer

| Système | Comment installer Slimdeo |
| --- | --- |
| **Windows 11 x64** | [Installer Slimdeo depuis le Microsoft Store](https://apps.microsoft.com/detail/9NVKMW8DTQ3N?hl=fr-FR&gl=FR). L’EXE non signé de la [bêta GitHub 0.1.6](https://github.com/Cernunos/Slimdeo/releases/tag/v0.1.6-beta.1) reste disponible. [Installation et vérification](docs/distribution-windows.md) |
| **Ubuntu 24.04 LTS, PC Intel ou AMD 64 bits** | [Télécharge le paquet bêta .deb](https://github.com/Cernunos/Slimdeo/releases/download/v0.1.6-beta.1/slimdeo_0.1.6_amd64.deb). Ouvre-le avec le **Centre d’applications**, clique sur **Installer**, puis cherche **Slimdeo** dans tes applications. [Aide à l’installation et à la désinstallation](docs/distribution-linux.md) |

Java, FFmpeg et ffprobe sont inclus dans les deux installateurs. La bêta publique 0.1.6 précède l’option de maintien éveillé. La release contient les empreintes des fichiers et les sources correspondantes. [Versions GitHub](https://github.com/Cernunos/Slimdeo/releases) · [Confidentialité](docs/confidentialite.md) · [État des paquets](docs/qualification-distribution.md)

## Download and install

- **Windows 11 x64.** [Install Slimdeo from the Microsoft Store](https://apps.microsoft.com/detail/9NVKMW8DTQ3N?hl=en-US&gl=US). The unsigned EXE from the [0.1.6 GitHub beta](https://github.com/Cernunos/Slimdeo/releases/tag/v0.1.6-beta.1) remains available. [Installation and file verification](docs/distribution-windows.md#english)
- **Ubuntu 24.04 LTS, 64-bit Intel or AMD PC.** [Download the beta .deb package](https://github.com/Cernunos/Slimdeo/releases/download/v0.1.6-beta.1/slimdeo_0.1.6_amd64.deb). Open it with **App Center**, click **Install**, then launch **Slimdeo** from the app menu. [Installation and removal help](docs/distribution-linux.md#english)

Both installers include Java, FFmpeg and ffprobe. Slimdeo converts offline. The public 0.1.6 beta predates the keep-awake option. [GitHub Releases](https://github.com/Cernunos/Slimdeo/releases) · [Privacy](docs/confidentialite.md) · [Package qualification](docs/qualification-distribution.md)

Before removing Slimdeo, you can clear its saved data from **Help → Clear all local data…**. In the public 0.1.6 beta, use **Attempt journal → Clear local data…**. Videos and any reports you exported are separate files. The app keeps a small lock file in the local state folder for coordination. [Packaging and upgrade checks](docs/qualification.md)

## Current development build

- Inspect a local video with `ffprobe` to see its codec, dimensions, pixel format, duration and file size.
- Check the detected FFmpeg and ffprobe versions and the availability of the `libsvtav1` encoder and `libvmaf` quality filter.
- Convert a supported local video to AV1 in a Matroska (`.mkv`) file. Choose a target of **95**, **97** or **99** VMAF points. Slimdeo selects an encoder setting and publishes the output only if it is smaller, meets the selected target on the entire video and passes the media checks.
- Use the interface in English, German, French, Italian, Spanish, Polish, Dutch, Romanian, Hungarian, Czech, Simplified Chinese or Hindi. Choose **Help → Language** or use the system preference. [Contribute a translation](docs/traductions.md)

## Convert one or more videos

1. Add one or more files, add a folder, or drop files and folders onto the list. Folder import finds MP4, MOV, Matroska, WebM, AVI, ASF and WMV files by extension. Turn on **Include subfolders** to scan the entire tree. Use **Search by content** to find renamed files and videos without an extension and see what the preview can establish about them. [Search limits and statuses](docs/qualification-decouverte-contenu.md)
2. Select a **VMAF target** and an **Audio** policy. The default target is **95**. Files are saved beside their sources by default. You can choose a shared output folder and keep the subfolders of each imported folder. Slimdeo appends `-av1` to each base name by default and lets you change the suffix. The output extension is `.mkv`.
3. Optionally switch from a suffix to a naming template. For example, `{nom}-{codec}-{cible}-{index}` gives `Holidays-av1-97-1.mkv` at 97 VMAF points. The preview resolves the file names, including the fixed `.mkv` extension, before you approve them.
4. To change only some videos, select them and open **Settings for selected videos…**. Choose their quality, audio, look, destination, suffix or naming template and review the updated paths. The detailed row view shows its approved settings.
5. Review the proposed paths and resolve any names that collide. The preview creates no output folders or videos. Starting the batch processes the ready rows one at a time. Select a waiting row and use the queue controls to move it earlier or later. The order shown in the queue is saved as each move is applied.

The progress bar shows the current stage. Encoding and the full-video VMAF comparison report a percentage based on video frames processed. During stages with no measured fraction, the bar shows activity. The counter reports completed videos in the batch.

After conversion, **Batch results** shows how many outputs are present, unavailable, rejected, in conflict, failed, incomplete or blocked in the preview. The outcome bar shows their proportions. The reported size reduction includes verified outputs that are still present. Select a row to see the current output status, the reason for the original decision and the measurements available.

The folder scan skips links, Slimdeo's temporary folders, and the shared output folder when it is nested inside the imported folder. It shows progress, keeps files found in readable branches and explains exclusions under **Show details…**. Editing settings reuses the inventory while the discovery scope stays the same. Use **Refresh preview** to discover additions, removals, renames and replacements before approval. Press **F1** for keyboard shortcuts and help with the quality report.

Use **Collections…** to save the draft’s ordered folders, subfolder setting and search mode under a name. You can rename, remove or reopen these definitions after restarting Slimdeo. Opening a collection discovers the files again and uses the batch settings currently shown in the draft. Removing a collection leaves its folders, videos and batch history intact. [Collections qualification](docs/qualification-collections.md)

## Estimate a batch before conversion

In a draft, select **Analyze batch** (`Ctrl+Shift+A`). The **Excerpt analysis** column shows whether each video reaches the target, falls below it, or cannot be measured. **Output status** shows whether its destination is available. Select a row to see the sampled VMAF score, the estimated video size without audio, the measured costs or the reason for the refusal. A source can be analyzed when its destination is blocked. Slimdeo uses the system temporary directory for this action. Changing the draft settings clears the estimates.

The final size depends on the full video, audio and container. Publication requires a separate complete conversion and verification. The report for a completed conversion shows time by stage and the highest logical staging size observed in each stage. The reported disk observations come from periodic measurements. Peaks between samples can be missed.

## Resume a batch and export attempts

Use **Stop after this video** to let it reach its decision and pause the queue. Use **Stop now** to interrupt processing. Slimdeo saves the approved batch, including each video's settings, exact output path, execution order and result. Reopen Slimdeo and select **Resume batch** to process the remaining entries. A video that was already published is preserved. If the app stopped at the publication boundary, Slimdeo compares the file at the destination with the fingerprint recorded for the verified candidate. It recognizes a match and reports a conflict when the name is occupied by a different file.

On reopening, Slimdeo checks whether published files still match their recorded fingerprints. A missing, changed or inaccessible file keeps its original conversion report. Select **Refresh status** after reconnecting a drive or returning a file to its original location.

Use **Actions** on a selected row to open its source or verified output, show the output folder or copy an approved path. To retry files that need attention, select the rows and choose **Prepare retry**. Slimdeo opens a new preview with the recorded settings and suggests the editable suffix `-av1-2`. Review the paths and adjust the suffix or destination if a name is taken, then start the conversion.

Open **Batch history** to find previous reports by file name or outcome. Starting a new batch archives the previous report. An archived report shows its original decisions and rechecks the files when you open it. A retry links to the report it came from. You can remove an individual archived report from the history.

The batch summary shows the percentage and megabytes you could save by keeping the MKVs alone. **By file type…** displays the same measures by source codec and display orientation, with verified output counts and full-video VMAF. The result also shows measured processing time per file and the batch total, including how many files were measured when timing is missing. Archived reports offer the same summary. [Savings and processing time](docs/qualification-bilan-et-archivage.md)

In a completed batch, **Actions → Archive originals…** asks for a destination and confirmation. Slimdeo checks the original and its published MKV, verifies the archive copy and records how to restore the original. Choose a directory on another volume to free space on the source volume. [Archiving and restoration](docs/qualification-bilan-et-archivage.md#archiver-après-une-conversion-réussie)

**Actions → Delete original files…** asks for confirmation before moving verified originals to the system Recycle Bin or Trash. You can restore them using the system. Space becomes available when the bin is emptied. Locations without recoverable Trash support keep the original in place. [Recoverable deletion](docs/qualification-bilan-et-archivage.md#mettre-les-originaux-à-la-corbeille)

The attempt journal records sampled and full-video attempts separately, with actual tool versions, settings, elapsed time and the evidence available for each attempt. **Attempt journal → Export technical log (CSV)** exports this history to UTF-8 without source or destination paths or fingerprints. An empty journal displays a status message. Choose an export location on a volume that supports hard links, such as NTFS or ext4. The **Attempt journal** menu can clear only the technical journal. Clearing all local data is a separate action in **Help**. Your media and separate CSV exports remain on disk.

In a batch result, **Actions → Export anonymized report…** writes one JSON report for the entire batch. The report includes recorded outcomes and reasons, approved settings, available measures and a filtered technical description of each source. Source and destination paths, file names and media fingerprints are excluded. The same action is available in archived results. [Report contents and qualification](docs/qualification-diagnostic-lot.md)

**Attempt journal → Observed settings** shows how many distinct source files were measured across their full duration for each recorded setting, how many qualify at the displayed VMAF target and the median size reduction for the qualifying results. The view separates source profiles, audio policies, encoder recipes, tool versions and VMAF models. It uses full measurements from the original rendering with recorded recipe provenance. Earlier journal entries remain available in the CSV. Different settings may have been measured on different files. The view leaves automatic setting selection to the existing converter.

Slimdeo keeps local state under `%LOCALAPPDATA%\Slimdeo` on Windows and under `$XDG_STATE_HOME/slimdeo` or `~/.local/state/slimdeo` on Linux. After a sudden process stop, Slimdeo removes staging space when it can establish ownership and confirm that the media worker has stopped. The resumed batch starts incomplete entries from their verified original. [Recovery qualification](docs/qualification-reprise.md)

For a separate or portable state folder, launch the app with `--state-dir=<absolute-path-to-a-dedicated-folder>`. Close Slimdeo before copying its state. Approved batches use absolute media paths. Those paths must still be valid when you reopen the state.

## Supported media and quality report

Slimdeo accepts one progressive video track in qualified MP4, MOV, Matroska and WebM profiles, with at most one audio track. Variable frame rate, rotation and timed metadata support depend on the qualified recording profile. [MP4 portrait and timing](docs/qualification-portrait-telephones.md) · [Pixel MP4 metadata](docs/qualification-pixel-mett.md)

The first archival profiles cover AVI MPEG-4 Part 2 and ASF/WMV2 in SDR 4:2:0 8-bit, including the PCM and WMA 2 combinations in the [qualification matrix](docs/qualification-decouverte-contenu.md#premiers-profils-avi-et-wmv). SVT-AV1 encodes the qualified 8-bit and 10-bit 4:2:0 SDR profiles. libaom encodes 4:2:2 10-bit video as AV1 Professional, preserving the sampling, bit depth and signal range. The full-video measure uses the native bit depth. HDR, interlacing, multiple audio tracks, subtitles and chapters need separate qualification.

**Inspect a video** shows declared frame rate, color properties and tracks. For a refused conversion, the row shows the first compatibility check that failed. A supported camera timecode is carried as a video tag in MKV. Slimdeo verifies a ZIP archive containing the original `tmcd` and `rtmd` track data and timestamps. For Sony sources with `rtmd`, it also includes the `nrtm` metadata box if present. The box can contain the camera's embedded LUT. A large ZIP is kept in numbered attachments. Editors can read the original camera file for workflows that require the native track.

For qualified MP4 sources with H.264 and an `rtmd` track, Slimdeo checks H.264 Picture Timing throughout the video. It can accept a specific incomplete clock marker while still refusing a frame timecode whose preservation cannot be proved. The camera track and its supported timecode keep their separate preservation checks. [Qualification](docs/qualification-timecode-h264-sony.md)

Qualified portrait HEVC slow-motion MP4 sources can carry one `mett` track. Slimdeo checks that every metadata sample matches the original video timeline and verifies the preserved archive in the MKV. [Qualification](docs/qualification-pixel-mett.md#ralenti-hevc-portrait-à-une-piste-mett)

**Color rendering** keeps the recorded signal by default. For qualified 4:2:2 10-bit input with a declared BT.709 matrix and signal range, choose a 3D `.cube` that matches the recorded gamut and converts to full-range Rec.709 RGB. The output is limited-range Rec.709 YUV. Slimdeo verifies the LUT fingerprint and compares the output with a reference processed with the same LUT. Preserve the camera file and use an exported `.cube` for a LUT embedded by the camera. [Sony guide to LUTs](https://helpguide.sony.net/di/pp/v1/en/contents/TP1000756721.html)

| Audio | Behaviour |
| --- | --- |
| **Automatic** | Decode supported AAC tracks to FLAC and copy other tracks when verified. On qualified Pixel videos with zero-duration `mett` samples, preserve the verified AAC packets and their timing. This is the default for new batches. |
| **Copy original track** | Preserve encoded packets, properties and timing when the source track can be remuxed into MKV. |
| **PCM** | Write uncompressed signed 24-bit mono or stereo audio. |
| **FLAC** | Write lossless compression of signed 24-bit samples, with known and preserved channel layouts up to 7.1. |

For PCM and FLAC output, Slimdeo compares the decoded 24-bit samples, sample count, sample rate, channel order and audio timing relative to the video. It accounts for AAC decoder priming and the final padding exposed by some MP4/MOV files. The 24-bit reference is derived from the AAC decoder. Integer PCM with up to 24 meaningful bits remains sample-equivalent. A saved batch from before the audio selector retains its original copy policy.

Full-video verification reports the aggregate VMAF score, the 5th percentile of per-frame scores, and the weakest rolling window of about one second. On a published result, **Compare passage** opens the same decoded frame from the source and output at the middle of that window. Slimdeo checks both files against the recorded fingerprints before extracting their images. Extraction decodes from the beginning with a time limit, so a late passage in a long video can exceed the comparison budget.

VMAF points estimate perceptual fidelity under the selected model. The acceptance threshold applies to the whole-video score. Slimdeo also compares both colour planes on every frame and rejects strong colour differences. A weak VMAF passage is flagged separately. [Colour verification](docs/qualification-chrominance.md) · [Video fidelity audit](docs/qualite-video.md)

Slimdeo checks the media engine at the start of the batch and validates each ready row before encoding. It reads the original and stages its own files in the destination folder. Before encoding, it checks that the filename is free, that the destination accepts hard links and whether the file system reports no usable space. Space can run out later because the temporary output size and available capacity can change. Slimdeo publishes the verified result without replacing an existing file, even if another program creates that file during encoding.

The target output choices keep MKV as the container, with AV1 or AV2 for video and PCM or FLAC for audio. AV2 muxing, playback and verification will be qualified separately before exposing those combinations.

## Run from source

Install JDK 25 and add the folder containing `ffmpeg` and `ffprobe` to the `PATH` using an absolute path. Restart Slimdeo after changing the `PATH`. The wrapper downloads Maven 3.10.3. On Ubuntu, the UI requires a graphical session with GTK 3.

```bash
./mvnw verify
./mvnw verify -Dmedia.integration=true
./mvnw verify -Dmedia.integration=true -Dav1.integration=true
./mvnw javafx:run
```

On Windows, use `.\mvnw.cmd` in place of `./mvnw`. The first command runs unit and architecture tests. The second adds inspection tests. The third also runs full AV1 conversion tests on synthetic media and requires FFmpeg with `libsvtav1` and `libvmaf`. The last command opens the desktop application.

Build the [private media payload](packaging/media/README.md) for your target. With JDK 25 and Python 3, run `python3 packaging/package.py --type deb --media-dir target/private-media-linux/payload` on Ubuntu or `python packaging/package.py --type exe --media-dir target/private-media-windows/payload` with WiX, MSVC x64 and the Windows SDK on Windows. The Windows wizard selects French or English from the display language, with English as the fallback. The installer and application image are placed in `target/package` by default.

## Project structure

The Java sources share the `cernunos.slimdeo` namespace.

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
