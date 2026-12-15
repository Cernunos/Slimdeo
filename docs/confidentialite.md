# Privacy

Slimdeo is a free and open-source desktop application for video compression. Video decoding, conversion and quality measurements take place on your computer. These features are available offline.

The optional content search reads a sample of up to 4 MiB from each candidate file. Slimdeo puts it in a local temporary file while the probe runs, then removes it. Terminating the application abruptly can leave that file in the operating system’s temporary folder.

Slimdeo stores the current batch, archived reports and the attempt journal on your computer. Batches and their reports include the paths and fingerprints of the files you select, settings and results. The journal includes technical media properties and conversion measurements. You can choose to export a CSV copy of it. The export excludes file paths and fingerprints.

Slimdeo stores your language and keep-awake preferences on your computer. **Help → Clear all local data…** also clears these preferences.

When you save a collection, Slimdeo keeps its name, ordered folder paths and discovery settings in its local state directory. Use **Collections…** to remove a definition or **Help → Clear all local data…** to remove all of them. The folders and their media stay where they are.

At the start of a conversion, retry or resume, Slimdeo replaces one bounded local execution diagnostic. It contains only anonymous run states, timing, numeric read and encoding observations, and known technical reason codes; no paths, names, media fingerprints or raw exception messages. It is not uploaded automatically. **Help → Latest execution diagnostic…** shows its location; **Clear all local data…** removes it.

During a conversion, a private registry keeps the staging directory path and the identity of the process using it. Slimdeo uses it to recognize staging files left after an abrupt stop.

You can remove an individual report from the history. **Attempt journal** offers a restricted action for the technical journal and **Help** offers an action to clear all local data. Original videos, converted videos and CSV copies you exported are separate files that you manage in your operating system.

Questions about Slimdeo can be directed to its maintainer through the [project repository](https://github.com/Cernunos/Slimdeo).

The optional, separate hardware qualification kit downloads a pinned test FFmpeg binary and measures local videos. Its private manifests and logs stay on the computer; share only its anonymous summary and checkpoint files, including the launcher checkpoint, voluntarily. No telemetry is sent automatically.
