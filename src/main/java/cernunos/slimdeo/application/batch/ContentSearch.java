// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.batch;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import cernunos.slimdeo.application.batch.VideoContentProbe.Result;
import cernunos.slimdeo.application.files.BatchFiles;
import cernunos.slimdeo.domain.batch.BatchPlan.Problem;

/** Content observations and the inspection budget of one draft preview. */
final class ContentSearch {
    static final int MAX_PROCESSES = 256;
    private static final long MAX_NANOS = Duration.ofSeconds(30).toNanos();

    private final VideoContentProbe probe;
    private final long started = System.nanoTime();
    private final Map<Path, Result> retained = new HashMap<>();
    private int processes;
    private boolean limited;
    private boolean unavailable;

    ContentSearch(VideoContentProbe probe) {
        this.probe = probe;
    }

    boolean inspect(Path path, boolean explicitlySelected) throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("Content search interrupted");
        }
        if (retained.containsKey(path)) {
            return true;
        }
        boolean expectedVideo = explicitlySelected || BatchFiles.hasVideoExtension(path);
        if (unavailable) {
            return expectedVideo;
        }
        if (processes >= MAX_PROCESSES || System.nanoTime() - started >= MAX_NANOS) {
            limited = true;
            return expectedVideo;
        }

        var observation = probe.probe(path);
        if (observation.processStarted()) {
            processes++;
        }
        return switch (observation.result()) {
            case VIDEO, UNQUALIFIED, UNREADABLE, INCONCLUSIVE -> retain(path, observation.result());
            case NOT_VIDEO, UNRECOGNIZED, SOURCE_DOWNLOAD_REQUIRED -> expectedVideo && retain(path, observation.result());
            case UNAVAILABLE -> {
                unavailable = true;
                yield expectedVideo;
            }
        };
    }

    private boolean retain(Path path, Result result) {
        retained.put(path, result);
        return true;
    }

    Optional<Problem> problem(Path path) {
        return switch (retained.get(path)) {
            case UNQUALIFIED -> Optional.of(Problem.SOURCE_PROFILE_UNQUALIFIED);
            case UNREADABLE, UNRECOGNIZED -> Optional.of(Problem.SOURCE_CONTENT_UNREADABLE);
            case INCONCLUSIVE -> Optional.of(Problem.SOURCE_CONTENT_UNCONFIRMED);
            case NOT_VIDEO -> Optional.of(Problem.SOURCE_NO_VIDEO);
            case SOURCE_DOWNLOAD_REQUIRED -> Optional.of(Problem.SOURCE_DOWNLOAD_REQUIRED);
            case null, default -> Optional.empty();
        };
    }

    ContentDiscovery report() {
        var recognized = retained.entrySet().stream()
                .filter(entry -> entry.getValue() == Result.VIDEO)
                .map(Map.Entry::getKey).collect(Collectors.toUnmodifiableSet());
        return new ContentDiscovery(true, recognized, processes, limited, unavailable);
    }
}
