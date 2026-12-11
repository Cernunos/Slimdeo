// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.application;

import java.time.Duration;
import java.util.Optional;

/** Caractéristiques de la première piste vidéo et taille du fichier d'entrée. */
public record VideoInfo(
        String codec,
        int width,
        int height,
        String pixelFormat,
        Optional<Duration> duration,
        long fileSizeBytes) {
}
