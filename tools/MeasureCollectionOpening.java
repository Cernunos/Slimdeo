// SPDX-License-Identifier: AGPL-3.0-only

import io.github.cernunos.slimdeo.application.BatchRequest;
import io.github.cernunos.slimdeo.infrastructure.ffmpeg.MediaExecutables;
import io.github.cernunos.slimdeo.infrastructure.files.LocalFolderCollections;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Measures listing saved collections and opening one as a new draft on the 08b corpus. */
class MeasureCollectionOpening {
    private static final int RUNS = 5;

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            throw new IllegalArgumentException("Supply the existing corpus directory from MeasureContentDiscovery");
        }
        var corpus = Path.of(args[0]).toRealPath();
        var temporary = Files.createTempDirectory("slimdeo-mesure-collection-");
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
        var state = Optional.of(temporary.resolve("état"));
        var collection = new LocalFolderCollections(state).create("Archives 08b", List.of(root), true, true);
        var requests = MeasureDraftInventory.edits(root, temporary);
        var startupTimes = new ArrayList<Double>();
        var openingTimes = new ArrayList<Double>();
        var editingTimes = new ArrayList<Double>();
        for (int pass = 0; pass <= RUNS; pass++) {
            var bench = new MeasureDraftInventory.Benchmark();
            long start = System.nanoTime();
            var saved = new LocalFolderCollections(state).list();
            double startup = elapsedMillis(start);
            if (!saved.equals(List.of(collection)) || bench.scansStarted() != 0 || bench.probesStarted() != 0) {
                throw new AssertionError("Le démarrage a modifié la définition enregistrée ou parcouru ses sources");
            }

            start = System.nanoTime();
            var selected = saved.getFirst();
            var first = bench.preview(open(requests.getFirst(), selected.imports(), selected.contentSearch()), Optional.empty());
            double opening = elapsedMillis(start);
            MeasureDraftInventory.requireComplete(first);
            MeasureDraftInventory.requireTraversal(first, MeasureDraftInventory.PROBES, MeasureDraftInventory.FILES);
            var previous = first.result();
            var edits = new ArrayList<Double>();
            for (BatchRequest settings : requests.subList(1, requests.size())) {
                var sample = bench.preview(settings, Optional.of(previous.inventory()));
                MeasureDraftInventory.requireComplete(sample);
                if (sample.scans() != 0 || sample.probes() != 0
                        || MeasureDraftInventory.samePreview(previous, sample.result())) {
                    throw new AssertionError("Une édition a relancé la découverte ou n’a pas modifié l’aperçu");
                }
                edits.add(sample.millis());
                previous = sample.result();
            }
            String label = pass == 0 ? "Chauffe" : "Mesure " + pass;
            System.out.printf("%s · lecture au démarrage %.3f ms · ouverture %.3f ms · 7 éditions %s%n",
                    label, startup, opening, MeasureDraftInventory.describe(edits));
            if (pass > 0) {
                startupTimes.add(startup);
                openingTimes.add(opening);
                editingTimes.addAll(edits);
            }
        }
        System.out.printf("Démarrage %s · 0 parcours, 0 sonde%n", MeasureDraftInventory.describe(startupTimes));
        System.out.printf("Ouverture %s · 1 parcours, %d fichiers, %d sondes%n", MeasureDraftInventory.describe(openingTimes),
                MeasureDraftInventory.FILES, MeasureDraftInventory.PROBES);
        System.out.printf("Éditions %s · 0 parcours, 0 sonde%n", MeasureDraftInventory.describe(editingTimes));
        measurePartial(corpus, temporary, requests.getFirst());
        measureCancellation(state, requests.getFirst());
    }

    private static BatchRequest open(BatchRequest options, List<BatchRequest.Folder> folders, boolean contentSearch) {
        return new BatchRequest(List.of(), folders, options.outputDirectory(), options.preserveStructure(), options.suffix(),
                options.excludedSources(), options.nameTemplate(), options.defaultRecipe(), options.excludedOccurrences(),
                options.rowOptions(), contentSearch);
    }

    private static void measurePartial(Path corpus, Path temporary, BatchRequest options) throws Exception {
        var root = MeasureDraftInventory.partialCorpus(corpus, temporary);
        var state = Optional.of(temporary.resolve("état-budget"));
        var store = new LocalFolderCollections(state);
        store.create("Budget de sondes", List.of(root), true, true);
        var selected = new LocalFolderCollections(state).list().getFirst();
        var bench = new MeasureDraftInventory.Benchmark();
        var request = MeasureDraftInventory.request(root, options.suffix(), "", options.defaultRecipe(), Map.of());
        var first = bench.preview(open(request, selected.imports(), selected.contentSearch()), Optional.empty());
        MeasureDraftInventory.requireTraversal(first, 256, 270);
        var adjusted = MeasureDraftInventory.request(root, "-révisé", "", options.defaultRecipe(), Map.of());
        var edit = bench.preview(open(adjusted, selected.imports(), selected.contentSearch()),
                Optional.of(first.result().inventory()));
        var discovery = first.result().discovery();
        if (!discovery.limited() || discovery.unavailable() || discovery.recognized().size() != 256
                || !discovery.equals(edit.result().discovery()) || edit.result().plan().entries().size() != 270
                || edit.scans() != 0 || edit.probes() != 0) {
            throw new AssertionError("L’ouverture partielle ou sa réutilisation dépasse le budget ou perd des observations");
        }
        System.out.printf("Ouverture partielle %.3f ms · %d lignes dont %d reconnues · %d sondes%n",
                first.millis(), first.result().plan().entries().size(), discovery.recognized().size(), first.probes());
        System.out.printf("Édition d’un aperçu partiel %.3f ms · 0 parcours, 0 sonde%n", edit.millis());
    }

    private static void measureCancellation(Optional<Path> state, BatchRequest options) throws Exception {
        var store = new LocalFolderCollections(state);
        var before = store.list();
        var measured = new ArrayList<MeasureContentDiscovery.Cancellation>();
        for (int attempt = 1; attempt <= 3; attempt++) {
            var selected = new LocalFolderCollections(state).list().getFirst();
            var bench = new MeasureDraftInventory.Benchmark();
            var request = open(options, selected.imports(), selected.contentSearch());
            measured.add(MeasureContentDiscovery.measureCancellation(progress ->
                    bench.plan(request, Optional.empty(), progress), attempt));
        }
        if (!new LocalFolderCollections(state).list().equals(before)) {
            throw new AssertionError("L’annulation d’une ouverture a modifié les définitions enregistrées");
        }
        System.out.printf("Annulation du parcours %s · arrêt de la sonde %s%n",
                MeasureDraftInventory.describe(measured.stream().map(MeasureContentDiscovery.Cancellation::plannerMillis).toList()),
                MeasureDraftInventory.describe(measured.stream().map(MeasureContentDiscovery.Cancellation::probeMillis).toList()));
    }

    private static double elapsedMillis(long start) {
        return (System.nanoTime() - start) / 1_000_000.0;
    }
}
