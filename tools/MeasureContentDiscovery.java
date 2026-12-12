// SPDX-License-Identifier: AGPL-3.0-only

import io.github.cernunos.slimdeo.application.BatchFiles.ScanProgress;
import io.github.cernunos.slimdeo.application.BatchFiles.ScanIssue.Reason;
import io.github.cernunos.slimdeo.application.BatchRequest;
import io.github.cernunos.slimdeo.application.PlanAv1Batch;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.MediaExecutables;
import io.github.cernunos.slimdeo.infrastructure.ffprobe.FfprobeDiscovery;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchFiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

/** Local volume recipe for recursive import, using the same planner as the desktop. */
class MeasureContentDiscovery {
    private static final int FILES_PER_FOLDER = 160;
    private static final int EXPECTED_FILES = 8 * 8 * FILES_PER_FOLDER;
    private static final int CANCEL_AFTER_FILES = 1_024;
    private static final List<String> DOCUMENT_TYPES = List.of("csv", "txt", "md", "json");

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 2) {
            throw new IllegalArgumentException("Supply a new corpus directory, or an existing corpus and rapide|approfondie");
        }
        var workspace = Path.of(args[0]).toAbsolutePath();
        if (args.length == 2) {
            repeatOnExistingTree(workspace.resolve("arborescence"), args[1]);
            return;
        }
        var tools = MediaExecutables.installed();
        var ffprobe = tools.ffprobe().orElseThrow(() -> new IllegalStateException("ffprobe is missing"));
        // The qualification FFmpeg on PATH creates formats the distributed build only decodes.
        var ffmpeg = Path.of("ffmpeg");
        var root = prepareTree(Files.createDirectory(workspace), ffmpeg);
        var planner = new PlanAv1Batch(new LocalBatchFiles(), new FfprobeDiscovery());
        var request = requestFor(root);

        System.out.printf("Générateur FFmpeg du PATH%nffprobe %s%nJDK %s%n", ffprobe, Runtime.version());
        System.out.printf("Fichiers %d, branches avec médias %d/64, sorties exclues 2%n", EXPECTED_FILES, 24);
        var fast = new ArrayList<Double>();
        var deep = new ArrayList<Double>();
        for (int pass = 0; pass <= 5; pass++) {
            boolean fastFirst = pass % 2 == 0;
            measure(planner, request, !fastFirst, pass, fastFirst ? fast : deep);
            measure(planner, request, fastFirst, pass, fastFirst ? deep : fast);
        }
        System.out.printf("Médianes rapides %.3f ms, approfondies %.3f ms%n", median(fast), median(deep));
        for (int attempt = 1; attempt <= 3; attempt++) {
            measureCancellation(progress -> planner.plan(request.withContentSearch(true), progress), attempt);
        }
    }

    private static void repeatOnExistingTree(Path root, String mode) throws InterruptedException {
        boolean thorough = switch (mode) {
            case "rapide" -> false;
            case "approfondie" -> true;
            default -> throw new IllegalArgumentException("Expected rapide or approfondie");
        };
        var probe = new FfprobeDiscovery();
        var nativeNanos = new LongAdder();
        var headerNanos = new LongAdder();
        var planner = new PlanAv1Batch(new LocalBatchFiles(), path -> {
            long start = System.nanoTime();
            var observation = probe.probe(path);
            (observation.processStarted() ? nativeNanos : headerNanos).add(System.nanoTime() - start);
            return observation;
        });
        var request = requestFor(root);
        var times = new ArrayList<Double>();
        for (int pass = 1; pass <= 8; pass++) {
            measure(planner, request, thorough, pass, times);
        }
        System.out.printf("Huit aperçus %.3f ms, appels avec sonde %.3f ms, lecture d’en-tête seule %.3f ms%n",
                times.stream().mapToDouble(Double::doubleValue).sum(), nativeNanos.sum() / 1_000_000.0,
                headerNanos.sum() / 1_000_000.0);
    }

    private static BatchRequest requestFor(Path root) {
        return new BatchRequest(List.of(), List.of(new BatchRequest.Folder(root, true)),
                Optional.of(root.resolve("sorties")), true, BatchRequest.DEFAULT_SUFFIX);
    }

    private static void measure(PlanAv1Batch planner, BatchRequest request, boolean thorough, int pass,
                                List<Double> times) throws InterruptedException {
        var progress = new AtomicReference<ScanProgress>();
        long start = System.nanoTime();
        var result = planner.plan(request.withContentSearch(thorough), progress::set);
        double duration = elapsedMillis(start, System.nanoTime());
        if (progress.get().filesVisited() != EXPECTED_FILES || result.issues().stream().filter(issue ->
                issue.reason() == Reason.OUTPUT_DIRECTORY || issue.reason() == Reason.WORK_DIRECTORY).count() != 2) {
            throw new AssertionError("Le nombre de fichiers ou les exclusions du parcours ont changé");
        }
        if (pass > 0) {
            times.add(duration);
        }
        var discovery = result.discovery();
        long ready = result.plan().readyCount();
        System.out.printf("%s %s %.3f ms, %s, lignes %d, prêtes %d, reconnues %d, sondes %d, limite %s, indisponible %s%n",
                pass == 0 ? "Chauffe" : "Mesure " + pass, thorough ? "approfondie" : "rapide", duration,
                progress.get(), result.plan().entries().size(), ready, discovery.recognized().size(),
                discovery.probesStarted(), discovery.limited(), discovery.unavailable());
    }

    @FunctionalInterface
    interface ScanAction {
        void scan(Consumer<ScanProgress> progress) throws InterruptedException;
    }

    record Cancellation(double plannerMillis, double probeMillis) {
    }

    static Cancellation measureCancellation(ScanAction scan, int attempt) throws Exception {
        var visitedEnough = new CountDownLatch(1);
        var progress = new AtomicReference<ScanProgress>();
        var ended = new AtomicLong();
        var cause = new AtomicReference<Throwable>();
        var worker = Thread.ofPlatform().daemon().start(() -> {
            try {
                scan.scan(update -> {
                    progress.set(update);
                    if (update.filesVisited() >= CANCEL_AFTER_FILES) {
                        visitedEnough.countDown();
                    }
                });
            } catch (Exception failure) {
                cause.set(failure);
            } finally {
                ended.set(System.nanoTime());
            }
        });
        try {
            if (!visitedEnough.await(30, TimeUnit.SECONDS)) {
                throw new AssertionError("Le scan n’a pas atteint le point de mesure", cause.get());
            }
            var nativeProbe = waitForChild(worker);
            var reaped = nativeProbe.onExit().thenApply(ignored -> System.nanoTime());
            var partial = progress.get();
            long start = System.nanoTime();
            worker.interrupt();
            if (!worker.join(Duration.ofSeconds(5)) || !(cause.get() instanceof InterruptedException)) {
                throw new AssertionError("L’annulation n’a pas arrêté le scan", cause.get());
            }
            long reapedAt = reaped.get(5, TimeUnit.SECONDS);
            if (nativeProbe.isAlive()) {
                throw new AssertionError("Une sonde est restée en cours après l’annulation");
            }
            var measured = new Cancellation(elapsedMillis(start, ended.get()), Math.max(0, elapsedMillis(start, reapedAt)));
            System.out.printf("Annulation %d %.3f ms, sonde arrêtée en %.3f ms, dernier progrès partiel %s%n",
                    attempt, measured.plannerMillis(), measured.probeMillis(), partial);
            return measured;
        } finally {
            worker.interrupt();
        }
    }

    private static ProcessHandle waitForChild(Thread worker) {
        long start = System.nanoTime();
        while (worker.isAlive() && elapsedMillis(start, System.nanoTime()) < 5_000) {
            try (var children = ProcessHandle.current().children()) {
                var active = children.filter(ProcessHandle::isAlive).findFirst();
                if (active.isPresent()) {
                    return active.orElseThrow();
                }
            }
            LockSupport.parkNanos(200_000);
        }
        throw new AssertionError("Aucune sonde active après le point de mesure");
    }

    private static Path prepareTree(Path workspace, Path ffmpeg) throws Exception {
        var media = Files.createDirectory(workspace.resolve("médias"));
        var reference = media.resolve("reference.mp4");
        var avi = media.resolve("reference.avi");
        var wmv = media.resolve("reference.wmv");
        var cover = media.resolve("pochette.jpg");
        var audio = media.resolve("audio.mp3");
        encode(ffmpeg, reference, "libx264", "-movflags", "+faststart");
        encode(ffmpeg, avi, "mpeg4");
        encode(ffmpeg, wmv, "wmv2");
        run(ffmpeg, "-f", "lavfi", "-i", "color=size=32x32:color=red", "-frames:v", "1", cover.toString());
        run(ffmpeg, "-f", "lavfi", "-i", "sine=frequency=880:sample_rate=48000:duration=1", "-i", cover.toString(),
                "-map", "0:a", "-map", "1:v", "-c:a", "libmp3lame", "-c:v", "copy", "-disposition:v", "attached_pic",
                audio.toString());

        var root = Files.createDirectory(workspace.resolve("arborescence"));
        byte[] truncated = Arrays.copyOf(Files.readAllBytes(reference), 96);
        for (int album = 0; album < 8; album++) {
            for (int session = 0; session < 8; session++) {
                var folder = Files.createDirectories(root.resolve("Album " + album).resolve("Séance " + session));
                int firstDocument = 0;
                if (session % 3 == 0) {
                    prepareMediaFolder(folder, reference, avi, wmv, audio, truncated);
                    firstDocument = 11;
                }
                for (int entry = firstDocument; entry < FILES_PER_FOLDER; entry++) {
                    if (entry % 7 == 0) {
                        Files.copy(cover, folder.resolve("pochette-" + entry + ".jpg"));
                    } else {
                        String extension = DOCUMENT_TYPES.get(entry % DOCUMENT_TYPES.size());
                        Files.writeString(folder.resolve("document-" + entry + "." + extension),
                                ("Document %d/%d/%d.%n".formatted(album, session, entry)).repeat(1 + entry % 29));
                    }
                }
            }
        }
        for (String folder : List.of("sorties", ".slimdeo-temporary")) {
            Files.copy(reference, Files.createDirectory(root.resolve(folder)).resolve("candidat.mp4"));
        }
        return root;
    }

    private static void prepareMediaFolder(Path folder, Path reference, Path avi, Path wmv, Path audio,
                                           byte[] truncated) throws IOException {
        Files.copy(reference, folder.resolve("00-vidéo.mp4"));
        Files.copy(reference, folder.resolve("01-classique.MOV"));
        Files.copy(reference, folder.resolve("02-sans-extension"));
        Files.copy(reference, folder.resolve("03-vidéo-renommée.dat"));
        Files.copy(avi, folder.resolve("04-archive.avi"));
        Files.copy(wmv, folder.resolve("05-archive.wmv"));
        Files.write(folder.resolve("06-vidéo-tronquée.mp4"), truncated);
        Files.writeString(folder.resolve("07-texte.mp4"), "Document court\n");
        Files.copy(audio, folder.resolve("08-audio-pochette.mp4"));
        Files.writeString(folder.resolve("09-liste.m3u8"), "#EXTM3U\n#EXTINF:1,Clip\n00-vidéo.mp4\n");
        Files.write(folder.resolve("10-archive-corrompue.avi"), "RIFF\0\0\0\0AVI ".getBytes(StandardCharsets.US_ASCII));
    }

    private static void encode(Path ffmpeg, Path output, String codec, String... options) throws Exception {
        var arguments = new ArrayList<>(List.of("-f", "lavfi", "-i", "testsrc2=size=128x96:rate=24", "-t", "1",
                "-c:v", codec, "-pix_fmt", "yuv420p", "-threads", "1"));
        arguments.addAll(List.of(options));
        arguments.add(output.toString());
        run(ffmpeg, arguments.toArray(String[]::new));
    }

    private static void run(Path ffmpeg, String... arguments) throws Exception {
        var command = new ArrayList<>(List.of(ffmpeg.toString(), "-nostdin", "-hide_banner", "-loglevel", "error"));
        command.addAll(List.of(arguments));
        var process = new ProcessBuilder(command).inheritIO().start();
        try {
            if (!process.waitFor(15, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new IOException("Échec de la génération du corpus avec FFmpeg " + command);
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private static double elapsedMillis(long start, long stop) {
        return (stop - start) / 1_000_000.0;
    }

    private static double median(List<Double> values) {
        values.sort(Double::compareTo);
        return values.get(values.size() / 2);
    }
}
