// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Fast executable contract for the benchmark-only command adapter. */
public final class AmfTrialContract {
    public static void main(String[] args) throws IOException {
        var original = List.of("ffmpeg", "-i", "source.mkv", "-map", "0:V:0", "-map", "0:a:0?",
                "-c:v", "libsvtav1", "-preset", "8", "-svtav1-params", "lp=4", "-crf", "40",
                "-pix_fmt", "+yuv420p", "-color_range", "tv", "-c:a", "flac", "-f", "matroska", "out.mkv");
        Path executable = Path.of("external-ffmpeg").toAbsolutePath();
        var result = AmfTrial.rewrite(original, executable, 2);
        var invocation = NativeEncoderCommand.identify(result).orElseThrow();
        require(invocation.encoder().nativeName().equals("av1_amf") && invocation.qualitySetting().orElseThrow() == 160);
        require(result.getFirst().equals(executable.toString()));
        require(result.contains("d3d11va=slimdeo:2"));
        require(result.contains("av1_amf") && result.contains("160") && result.contains("flac"));
        require(result.getLast().equals("out.mkv") && result.contains("source.mkv"));
        require(result.contains("+d3d11") && !result.contains("-crf") && !result.contains("libsvtav1"));
        require(original.contains("libsvtav1") && original.contains("-crf"));
        reject(original, executable, 2, "+yuv420p", "+yuv422p10le");
        reject(original, executable, 2, "tv", "pc");
        reject(original, executable, 2, "40", "38");
        reject(original, executable, -1, "40", "40");
        System.out.println("AMF_COMMAND_CONTRACT_OK");
    }

    private static void reject(List<String> original, Path executable, int adapter, String old, String replacement) {
        var changed = new ArrayList<>(original);
        changed.set(changed.indexOf(old), replacement);
        try {
            AmfTrial.rewrite(changed, executable, adapter);
            throw new AssertionError("An incompatible command was accepted");
        } catch (IOException expected) {
            // Expected refusal.
        }
    }

    private static void require(boolean condition) {
        if (!condition) {
            throw new AssertionError("AMF command contract violated");
        }
    }
}
