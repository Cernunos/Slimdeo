// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.LongConsumer;
import cernunos.slimdeo.application.conversion.Av1Encoder.PreparedEncoding;
import cernunos.slimdeo.application.conversion.Av1Encoder.Recipe;
import cernunos.slimdeo.application.conversion.Av1Encoder.Recovery;
import cernunos.slimdeo.application.conversion.Av1Encoder.Recovery.Kind;
import cernunos.slimdeo.domain.conversion.AudioMode;
import cernunos.slimdeo.domain.conversion.VideoTreatment;

/** Encodes the inspected raster and remuxes it on the verified source's presentation clock. */
record FfmpegAv1PresentationEncoder(Path source, FfmpegPictureFormat format, FfmpegSourcePresentation presentation,
                                    AudioMode audio, FfmpegSvtRecipe svt, boolean aomPortrait, Duration timeout) {
    private static final String AOM_ENCODER = "libaom-av1";
    private static final int AOM_SPEED = 6;
    private static final Duration QUERY_TIMEOUT = Duration.ofSeconds(10);

    static Optional<Recovery> recovery(Path source, Path directory, AudioMode audio, VideoTreatment treatment,
                                       Duration timeout) throws IOException, InterruptedException {
        if (audio != AudioMode.AUTO || treatment.lut().isPresent()) {
            return Optional.empty();
        }
        var picture = FfmpegPictureFormat.readSource(source, directory);
        if (!picture.container().contains("mp4") || !TimedMetadataProfile.hasLimitedSrgbPixelColor(picture.video().fields())) {
            return Optional.empty();
        }
        var presentation = FfmpegSourcePresentation.inspect(source, directory, picture, treatment);
        if (!presentation.pixelAacPacketClock() || presentation.timeline().isEmpty()) {
            return Optional.empty();
        }
        var format = picture.picture();
        if (presentation.display().isEmpty() && format.width() > format.height()) {
            return Optional.of(preparedRecovery(source, format, presentation, audio, Kind.SVT_VISUAL, timeout));
        }
        if (portraitRecovery(picture, presentation) && aomSupportsRecovery(directory)) {
            return Optional.of(preparedRecovery(source, format, presentation, audio, Kind.AOM_PORTRAIT, timeout));
        }
        return Optional.empty();
    }

    private static boolean portraitRecovery(FfmpegPictureFormat.Source picture, FfmpegSourcePresentation presentation) {
        return !picture.picture().isUhdOrLarger() && "left".equals(picture.video().field("chroma_location"))
                && presentation.display().filter(QuickTimeDisplay::rotatedMp4).isPresent();
    }

    private static boolean aomSupportsRecovery(Path directory) throws IOException, InterruptedException {
        var encoders = MediaCommands.run(directory, List.of("ffmpeg", "-hide_banner", "-encoders"), QUERY_TIMEOUT);
        if (!FfmpegToolsProbe.listsFeature(encoders, AOM_ENCODER)) {
            return false;
        }
        var filters = MediaCommands.run(directory, List.of("ffmpeg", "-hide_banner", "-bsfs"), QUERY_TIMEOUT);
        return filters.lines().map(String::strip).anyMatch("av1_metadata"::equals);
    }

    private static Recovery preparedRecovery(Path source, FfmpegPictureFormat format,
                                             FfmpegSourcePresentation presentation, AudioMode audio, Kind kind,
                                             Duration timeout) {
        boolean aom = kind == Kind.AOM_PORTRAIT;
        var recipe = new Recipe(OptionalInt.of(aom ? AOM_SPEED : FfmpegSvtRecipe.VISUAL_RECOVERY.preset()),
                Optional.of(kind.recipeId()));
        var encoder = new FfmpegAv1PresentationEncoder(source, format, presentation,
                FfmpegAudio.resolveForSource(audio, presentation.pixelAacPacketClock()),
                FfmpegSvtRecipe.VISUAL_RECOVERY, aom, timeout);
        return new Recovery(kind, new PreparedEncoding(recipe, encoder::encode));
    }

    void encode(Path candidate, int crf, LongConsumer encodedFrames) throws IOException, InterruptedException {
        FfmpegQuickTimePresentationMux.encode(source, candidate.toAbsolutePath(), audio, timeout,
                presentation.terminal(), aomPortrait, intermediate -> encodeRaster(intermediate, crf, encodedFrames));
    }

    private void encodeRaster(Path intermediate, int crf, LongConsumer encodedFrames)
            throws IOException, InterruptedException {
        FfmpegAv1Encoder.requireCrf(crf);
        var command = new ArrayList<>(List.of("ffmpeg", "-nostdin", "-hide_banner", "-v", "error", "-xerror", "-n",
                "-copyts", "-start_at_zero", "-protocol_whitelist", "file", "-format_whitelist", MediaCommands.AV1_INPUT_FORMATS,
                "-noautorotate"));
        var display = presentation.display();
        if (display.isPresent()) {
            FfmpegAv1Encoder.addPresentationInputOptions(command);
        }
        command.addAll(List.of("-i", source.toAbsolutePath().toString(),
                "-map", "0:V:0", "-an", "-map_chapters", "-1", "-map_metadata", "-1", "-fps_mode", "passthrough",
                "-enc_time_base:v", "demux"));
        if (aomPortrait) {
            command.addAll(List.of("-c:v", AOM_ENCODER, "-cpu-used", Integer.toString(AOM_SPEED), "-b:v", "0",
                    "-row-mt", "1", "-threads:v", "4", "-crf", Integer.toString(crf)));
        } else {
            FfmpegAv1Encoder.addEncodingOptions(command, format, crf, svt);
        }
        if (display.isPresent()) {
            FfmpegAv1Encoder.addPresentationPictureOptions(command, format, display.orElseThrow());
        } else {
            format.addOutputOptions(command, format.normalizationFilter());
        }
        command.addAll(List.of("-f", "mp4", intermediate.toString()));
        FfmpegAv1Encoder.runEncoder(intermediate.getParent(), command, timeout, encodedFrames);
    }
}
