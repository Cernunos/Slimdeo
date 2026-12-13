// SPDX-License-Identifier: AGPL-3.0-only

import io.github.cernunos.slimdeo.application.Av1ConversionResult;
import io.github.cernunos.slimdeo.application.BatchPlan;
import io.github.cernunos.slimdeo.application.BatchPlan.Problem;
import io.github.cernunos.slimdeo.application.BatchRequest;
import io.github.cernunos.slimdeo.application.PlanAv1Batch;
import io.github.cernunos.slimdeo.application.PlanAv1Batch.ImportResult;
import io.github.cernunos.slimdeo.application.StoredBatch;
import io.github.cernunos.slimdeo.application.StoredRow;
import io.github.cernunos.slimdeo.application.StoredRow.Phase;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.MediaExecutables;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchFiles;
import io.github.cernunos.slimdeo.infrastructure.files.LocalBatchStore;
import io.github.cernunos.slimdeo.infrastructure.files.LocalFolderCollections;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Measures matching historical publication proofs while opening a collection on the 08b corpus. */
class MeasureVerifiedOutputs {
    private static final int RUNS = 5;

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            throw new IllegalArgumentException("Supply the existing corpus directory from MeasureContentDiscovery");
        }
        var corpus = Path.of(args[0]).toRealPath();
        var temporary = Files.createTempDirectory("slimdeo-mesure-sorties-");
        try {
            run(corpus, temporary);
        } finally {
            List<Path> paths;
            try (var temporaryPaths = Files.walk(temporary)) {
                paths = temporaryPaths.sorted(Comparator.reverseOrder()).toList();
            }
            for (Path path : paths) {
                Files.delete(path);
            }
        }
    }

    private static void run(Path corpus, Path temporary) throws Exception {
        var root = corpus.resolve("arborescence");
        System.out.printf("Arbre %s%nffprobe %s%nJDK %s%n", root,
                MediaExecutables.installed().ffprobe().orElseThrow(), Runtime.version());
        var state = temporary.resolve("état");
        var fixture = seed(state, root);
        var collection = new LocalFolderCollections(Optional.of(state)).create("Archives 08b", List.of(root), true, true);
        var requests = MeasureDraftInventory.edits(root, temporary);
        var startupTimes = new ArrayList<Double>();
        var openingTimes = new ArrayList<Double>();
        var editingTimes = new ArrayList<Double>();
        for (int pass = 0; pass <= RUNS; pass++) {
            long start = System.nanoTime();
            var bench = benchmark(fixture.store());
            var saved = new LocalFolderCollections(Optional.of(state)).list();
            double startup = elapsedMillis(start);
            if (!saved.equals(List.of(collection)) || bench.scansStarted() != 0 || bench.probesStarted() != 0
                    || bench.fingerprintChecks() != 0) {
                throw new AssertionError("Le démarrage a modifié la définition enregistrée ou lu ses médias");
            }
            start = System.nanoTime();
            var selected = saved.getFirst();
            var request = MeasureCollectionOpening.open(requests.getFirst(), selected.imports(), selected.contentSearch());
            var first = bench.preview(request, Optional.empty());
            double opening = elapsedMillis(start);
            requireComplete(first, fixture);
            var edits = new ArrayList<Double>();
            var last = edit(bench, requests, first.result(), fixture, edits);
            verifySelection(bench, requests.getLast(), last, fixture);
            String label = pass == 0 ? "Chauffe" : "Mesure " + pass;
            System.out.printf("%s · lecture au démarrage %.3f ms · ouverture %.3f ms · 7 éditions %s%n",
                    label, startup, opening, MeasureDraftInventory.describe(edits));
            if (pass > 0) {
                startupTimes.add(startup);
                openingTimes.add(opening);
                editingTimes.addAll(edits);
            }
        }
        System.out.printf("Démarrage %s · 0 parcours, 0 sonde, 0 empreinte%n", MeasureDraftInventory.describe(startupTimes));
        System.out.printf("Ouverture %s · 1 parcours, %d fichiers, %d sondes, %d empreintes, %d octets%n",
                MeasureDraftInventory.describe(openingTimes), MeasureDraftInventory.FILES, MeasureDraftInventory.PROBES,
                fixture.hashed().size(), fixture.fingerprintBytes());
        System.out.printf("Éditions %s · 0 parcours, 0 sonde, 0 empreinte%n", MeasureDraftInventory.describe(editingTimes));
        System.out.printf("Sélection · %d sorties proposées · exclusion et réinclusion explicites, 0 parcours, 0 sonde, 0 empreinte%n",
                fixture.verified().size());
        measurePartial(corpus, temporary, requests.getFirst());
        measureCancellation(fixture.store(), requests.getFirst());
        verifyReadBytes(temporary, root, state, fixture, requests);
    }

    private static MeasureDraftInventory.Benchmark benchmark(LocalBatchStore store) {
        return new MeasureDraftInventory.Benchmark((files, probe) -> new PlanAv1Batch(files, probe, store));
    }

    private static void requireComplete(MeasureDraftInventory.Sample sample, Fixture fixture) {
        MeasureDraftInventory.requireComplete(sample);
        MeasureDraftInventory.requireTraversal(sample, MeasureDraftInventory.PROBES, MeasureDraftInventory.FILES);
        if (!sample.result().verifiedOutputs().equals(fixture.verified())
                || sample.fingerprintChecks() != fixture.hashed().size() || sample.fingerprintBytes() != fixture.fingerprintBytes()) {
            throw new AssertionError("Preuves ou lectures inattendues : " + sample.result().verifiedOutputs()
                    + ", empreintes " + sample.fingerprintChecks() + ", octets " + sample.fingerprintBytes());
        }
    }

    private static ImportResult edit(MeasureDraftInventory.Benchmark bench, List<BatchRequest> requests,
                                     ImportResult first, Fixture fixture, List<Double> edits) throws InterruptedException {
        var previous = first;
        for (BatchRequest settings : requests.subList(1, requests.size())) {
            var sample = bench.preview(settings, Optional.of(previous.inventory()));
            requireNoDiscovery(sample);
            MeasureDraftInventory.requireComplete(sample);
            if (!sample.result().verifiedOutputs().equals(fixture.verified())
                    || MeasureDraftInventory.samePreview(previous, sample.result())) {
                throw new AssertionError("Une édition a perdu les sorties vérifiées ou n’a pas modifié l’aperçu");
            }
            edits.add(sample.millis());
            previous = sample.result();
        }
        return previous;
    }

    private static void verifySelection(MeasureDraftInventory.Benchmark bench, BatchRequest request, ImportResult before,
                                        Fixture fixture) throws InterruptedException {
        var without = bench.preview(request.withExcludedVerifiedOutputs(fixture.verified()), Optional.of(before.inventory()));
        requireNoDiscovery(without);
        var after = without.result().plan().entries();
        var excluded = after.stream().filter(entry -> entry.problem().equals(Optional.of(Problem.VERIFIED_OUTPUT_EXCLUDED)))
                .map(BatchPlan.Entry::source).collect(Collectors.toUnmodifiableSet());
        if (!excluded.equals(fixture.verified()) || !after.stream().map(BatchPlan.Entry::source).toList()
                .equals(before.plan().entries().stream().map(BatchPlan.Entry::source).toList())
                || without.result().plan().readyCount() != before.plan().readyCount() - excluded.size()) {
            throw new AssertionError("L’exclusion a modifié les lignes visibles ou bloqué une sortie sans preuve");
        }
        var included = bench.preview(request, Optional.of(without.result().inventory()));
        requireNoDiscovery(included);
        if (!MeasureDraftInventory.samePreview(before, included.result())
                || !included.result().verifiedOutputs().equals(fixture.verified())) {
            throw new AssertionError("La réinclusion n’a pas restitué l’aperçu initial");
        }
    }

    private static void requireNoDiscovery(MeasureDraftInventory.Sample sample) {
        if (sample.scans() != 0 || sample.probes() != 0 || sample.fingerprintChecks() != 0 || sample.fingerprintBytes() != 0) {
            throw new AssertionError("Le recalcul a relancé une découverte ou une empreinte");
        }
    }

    private static Fixture seed(Path state, Path root) throws Exception {
        var store = new LocalBatchStore(state);
        var source = root.resolve("Album 0/Séance 0/04-archive.avi");
        var archived = video(root, 0);
        var active = video(root, 1);
        var replaced = video(root, 2);
        var resized = video(root, 3);
        var prepared = video(root, 4);
        var formerName = root.resolve("Album 5/Séance 0/00-ancienne-vidéo.mp4");
        var excluded = root.resolve("sorties/candidat.mp4");
        // The performance fixture seeds synthetic historical decisions with real fingerprints.
        // Files shared by the 08b corpus are left byte-for-byte unchanged.
        byte[] intact = Files.readAllBytes(archived);
        var substituted = intact.clone();
        substituted[substituted.length - 1] ^= 1;
        var differentSize = Arrays.copyOf(intact, intact.length + 1);
        save(store, source, root, List.of(
                new RecordedOutput(archived, intact, Phase.PUBLISHED),
                new RecordedOutput(replaced, substituted, Phase.PUBLISHED),
                new RecordedOutput(resized, differentSize, Phase.PUBLISHED),
                new RecordedOutput(formerName, intact, Phase.PUBLISHED),
                new RecordedOutput(excluded, Files.readAllBytes(excluded), Phase.PUBLISHED)), true);
        save(store, source, root, List.of(
                new RecordedOutput(active, intact, Phase.PUBLISHED),
                new RecordedOutput(archived, substituted, Phase.PUBLISHED),
                new RecordedOutput(prepared, intact, Phase.PREPARED)), false);
        return new Fixture(store, Set.of(archived, active),
                Map.of(archived, Files.size(archived), active, Files.size(active), replaced, Files.size(replaced)));
    }

    private static Path video(Path root, int album) {
        return root.resolve("Album " + album).resolve("Séance 0/00-vidéo.mp4");
    }

    private static void save(LocalBatchStore store, Path source, Path root, List<RecordedOutput> outputs, boolean archive)
            throws Exception {
        var files = new LocalBatchFiles();
        var identity = files.sourceIdentity(source).orElseThrow();
        var sourceDigest = Optional.of(files.sha256(source));
        var plan = new BatchPlan(outputs.stream().map(output -> new BatchPlan.Entry(source, Optional.of(identity),
                Optional.of(root), Optional.of(output.path()), Optional.empty())).toList());
        var pending = new StoredRow(Phase.PENDING, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        var batch = new StoredBatch(UUID.randomUUID(), 95, plan, outputs.stream().map(ignored -> pending).toList());
        try (var locked = store.open()) {
            locked.replace(batch);
            for (int index = 0; index < outputs.size(); index++) {
                var output = outputs.get(index);
                var result = new Av1ConversionResult(output.path(), 95, 28, Optional.of(BigDecimal.valueOf(98)),
                        identity.sizeBytes(), output.bytes().length, Optional.empty(), false);
                var outputDigest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(output.bytes()));
                locked.saveRow(batch.id(), index, new StoredRow(output.phase(), Optional.of(result), sourceDigest,
                        Optional.of(outputDigest), Optional.empty()));
            }
            if (archive) {
                locked.archiveActive(batch.id(), Instant.parse("2026-12-12T00:00:00Z"));
            }
        }
    }

    private static void measurePartial(Path corpus, Path temporary, BatchRequest options) throws Exception {
        var root = MeasureDraftInventory.partialCorpus(corpus, temporary);
        Files.createDirectory(root.resolve("sorties"));
        var output = root.resolve("000.mp4");
        var source = corpus.resolve("arborescence/Album 0/Séance 0/04-archive.avi");
        var store = new LocalBatchStore(temporary.resolve("état-budget"));
        save(store, source, root, List.of(new RecordedOutput(output, Files.readAllBytes(output), Phase.PUBLISHED)), true);
        var bench = benchmark(store);
        var request = MeasureDraftInventory.request(root, options.suffix(), "", options.defaultRecipe(), Map.of());
        var first = bench.preview(request, Optional.empty());
        MeasureDraftInventory.requireTraversal(first, 256, 270);
        var discovery = first.result().discovery();
        if (!discovery.limited() || discovery.unavailable() || discovery.recognized().size() != 256
                || first.result().plan().entries().size() != 270 || !first.result().verifiedOutputs().equals(Set.of(output))
                || first.fingerprintChecks() != 1 || first.fingerprintBytes() != Files.size(output)) {
            throw new AssertionError("L’aperçu partiel perd ses observations ou sa preuve de publication");
        }
        var edit = bench.preview(request.withExcludedVerifiedOutputs(Set.of(output)), Optional.of(first.result().inventory()));
        requireNoDiscovery(edit);
        if (!edit.result().discovery().equals(discovery) || edit.result().plan().entries().size() != 270
                || edit.result().plan().readyCount() != first.result().plan().readyCount() - 1) {
            throw new AssertionError("L’exclusion ne doit ni modifier le budget ni retirer une ligne non vérifiée");
        }
        System.out.printf("Ouverture partielle %.3f ms · 270 lignes, 256 sondes, 1 empreinte de %d octets%n",
                first.millis(), first.fingerprintBytes());
        System.out.printf("Exclusion d’un aperçu partiel %.3f ms · 270 lignes dont 1 écartée, 0 parcours, 0 sonde, 0 empreinte%n",
                edit.millis());
    }

    private static void measureCancellation(LocalBatchStore store, BatchRequest request) throws Exception {
        var measured = new ArrayList<MeasureContentDiscovery.Cancellation>();
        for (int attempt = 1; attempt <= 3; attempt++) {
            var bench = benchmark(store);
            measured.add(MeasureContentDiscovery.measureCancellation(progress ->
                    bench.plan(request, Optional.empty(), progress), attempt));
            if (bench.fingerprintChecks() != 0) {
                throw new AssertionError("Un parcours interrompu pendant la découverte a démarré une recherche d’empreintes");
            }
        }
        System.out.printf("Annulation du parcours %s · arrêt de la sonde %s%n",
                MeasureDraftInventory.describe(measured.stream().map(MeasureContentDiscovery.Cancellation::plannerMillis).toList()),
                MeasureDraftInventory.describe(measured.stream().map(MeasureContentDiscovery.Cancellation::probeMillis).toList()));
    }

    private static void verifyReadBytes(Path temporary, Path root, Path state, Fixture fixture, List<BatchRequest> requests)
            throws Exception {
        var bench = benchmark(fixture.store());
        ImportResult first;
        Map<Path, Long> read;
        try (var recording = fingerprintRecording()) {
            first = bench.preview(requests.getFirst(), Optional.empty()).result();
            read = fingerprintReads(recording, temporary.resolve("ouverture.jfr"), root);
        }
        if (!read.equals(fixture.hashed())) {
            throw new AssertionError("Lectures réelles différentes des empreintes attendues : " + read);
        }
        try (var recording = fingerprintRecording()) {
            new LocalFolderCollections(Optional.of(state)).list();
            edit(bench, requests, first, fixture, new ArrayList<>());
            if (!fingerprintReads(recording, temporary.resolve("éditions.jfr"), root).isEmpty()) {
                throw new AssertionError("Lecture d’un média pour calcul d’empreinte au démarrage ou pendant les éditions");
            }
        }
        System.out.printf("JFR hors chronométrage · %d fichiers et %d octets lus pour les empreintes à l’ouverture"
                        + " · 0 octet d’empreinte pour la liste des collections et les 7 éditions%n",
                read.size(), read.values().stream().mapToLong(Long::longValue).sum());
    }

    private static Recording fingerprintRecording() {
        var recording = new Recording();
        recording.enable("jdk.FileRead").withThreshold(Duration.ZERO).withStackTrace();
        recording.start();
        return recording;
    }

    private static Map<Path, Long> fingerprintReads(Recording recording, Path trace, Path root) throws Exception {
        recording.stop();
        recording.dump(trace);
        var read = new HashMap<Path, Long>();
        for (var event : RecordingFile.readAllEvents(trace)) {
            if (!"jdk.FileRead".equals(event.getEventType().getName()) || event.getLong("bytesRead") <= 0) {
                continue;
            }
            var path = event.getString("path");
            var stack = event.getStackTrace();
            if (path == null || stack == null) {
                continue;
            }
            Path file = Path.of(path);
            if (file.startsWith(root) && stack.getFrames().stream().anyMatch(frame ->
                    "fingerprint".equals(frame.getMethod().getName())
                            && frame.getMethod().getType().getName().endsWith(".LocalConversionWorkspace"))) {
                read.merge(file, event.getLong("bytesRead"), Long::sum);
            }
        }
        return read;
    }

    private static double elapsedMillis(long start) {
        return (System.nanoTime() - start) / 1_000_000.0;
    }

    private record RecordedOutput(Path path, byte[] bytes, Phase phase) {
    }

    private record Fixture(LocalBatchStore store, Set<Path> verified, Map<Path, Long> hashed) {
        long fingerprintBytes() {
            return hashed.values().stream().mapToLong(Long::longValue).sum();
        }
    }
}
