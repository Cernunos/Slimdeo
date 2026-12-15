// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import cernunos.slimdeo.application.inspection.VideoInfo;

/** Narrow input profile for the present AMF experiment. Full proof remains mandatory. */
final class AmfSourceProfile {
    private AmfSourceProfile() { }

    static boolean supports(VideoInfo info) {
        if (!"yuv420p".equals(info.pixelFormat()) || !supportedDimensions(info.width(), info.height())) {
            return false;
        }
        return info.details().filter(AmfSourceProfile::simpleSdr).isPresent();
    }

    private static boolean supportedDimensions(int width, int height) {
        return (width == 1280 && height == 720) || (width == 1920 && height == 1080);
    }

    private static boolean simpleSdr(VideoInfo.Details details) {
        var video = details.tracks().stream().filter(track -> track.type().equals("video")).toList();
        var audio = details.tracks().stream().filter(track -> track.type().equals("audio")).toList();
        boolean compatibleAudio = audio.isEmpty() || (audio.size() == 1
                && "aac".equals(audio.getFirst().codec()) && "LC".equals(audio.getFirst().profile())
                && audio.getFirst().channels().orElse(0) == 2 && audio.getFirst().sampleRate().orElse(0) == 48_000);
        return "bt709".equals(details.primaries()) && "bt709".equals(details.transfer())
                && "bt709".equals(details.matrix()) && "tv".equals(details.range())
                && "1:1".equals(details.pixelAspectRatio()) && details.display().types().isEmpty()
                && "progressive".equals(details.fieldOrder()) && details.colorTransferConflict().isEmpty()
                && details.chapterCount() == 0
                && video.size() == 1 && compatibleAudio && details.tracks().size() == 1 + audio.size()
                && details.averageFrameRate().isPresent()
                && video.getFirst().timing().nominalFrameRate().filter(rate ->
                        rate.compareTo(details.averageFrameRate().orElseThrow()) == 0).isPresent();
    }

}
