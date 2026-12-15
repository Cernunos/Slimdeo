// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.ffmpeg;

import cernunos.slimdeo.application.conversion.Av1Encoder.Recipe;
import cernunos.slimdeo.infrastructure.ffprobe.Ffprobe;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/** Experimental encoding command adapter. The qualified tools still prepare and verify every picture. */
public final class AmfTrial {
    private static final String EXECUTABLE = "slimdeo.trial.amf";
    private static final String ADAPTER = "slimdeo.trial.adapter";
    private static final String RECEIPT = "amf-cqp-d3d11-upload-sdr420-v1";
    private static final List<Integer> SLOTS = List.of(56, 48, 40, 32, 24, 16, 8);

    private AmfTrial() { }

    static boolean enabled() {
        return System.getProperty(EXECUTABLE) != null;
    }

    /** Journal CRF fields are experimental slots only. The public receipt exposes the native Q index instead. */
    static Recipe recipe(Path source) throws IOException, InterruptedException {
        if (!AmfSourceProfile.supports(new Ffprobe().inspect(source))) {
            throw new IOException("AMF profile outside trial");
        }
        return new Recipe(OptionalInt.empty(), Optional.of(RECEIPT), SLOTS);
    }

    static List<String> encodingCommand(List<String> original) throws IOException {
        if (!enabled()) {
            return original;
        }
        Path executable = Path.of(System.getProperty(EXECUTABLE));
        int adapter = Integer.parseInt(System.getProperty(ADAPTER, "-1"));
        if (!executable.isAbsolute() || !Files.isRegularFile(executable) || !Files.isExecutable(executable)
                || adapter < 0) {
            throw new IOException("AMF executable or adapter unavailable");
        }
        return rewrite(original, executable, adapter);
    }

    static List<String> rewrite(List<String> original, Path executable, int adapter) throws IOException {
        if (adapter < 0 || !hasOption(original, "-c:v", "libsvtav1") || original.contains("-vf")
                || !hasOption(original, "-pix_fmt", "+yuv420p") || !hasOption(original, "-color_range", "tv")) {
            throw new IOException("AMF requires a simple 8-bit limited-range 4:2:0 encoding command");
        }
        var command = new ArrayList<>(original);
        int slot = Integer.parseInt(command.get(command.indexOf("-crf") + 1));
        if (!SLOTS.contains(slot)) {
            throw new IOException("AMF setting outside trial grid");
        }
        String qIndex = Integer.toString(qIndex(slot));
        replace(command, "-c:v", "av1_amf");
        remove(command, "-preset");
        remove(command, "-svtav1-params");
        remove(command, "-crf");
        replace(command, "-pix_fmt", "+d3d11");
        int pixelOption = command.indexOf("-pix_fmt");
        command.addAll(pixelOption, List.of("-vf", "scale=iw:ih:flags=neighbor:in_range=tv:out_range=tv,format=nv12,hwupload",
                "-quality", "balanced", "-rc", "cqp", "-qp_i", qIndex, "-qp_p", qIndex));
        command.set(0, executable.toString());
        command.addAll(1, deviceOptions(adapter));
        return List.copyOf(command);
    }

    static List<String> deviceOptions(int adapter) {
        return List.of("-init_hw_device", "d3d11va=slimdeo:" + adapter, "-filter_hw_device", "slimdeo");
    }

    static int qIndex(int slot) {
        if (!SLOTS.contains(slot)) {
            throw new IllegalArgumentException("Slot outside AMF grid");
        }
        return slot * 4;
    }

    private static boolean hasOption(List<String> command, String key, String value) {
        int position = command.indexOf(key);
        return position >= 0 && position + 1 < command.size() && value.equals(command.get(position + 1));
    }

    private static void replace(List<String> command, String key, String value) {
        command.set(command.indexOf(key) + 1, value);
    }

    private static void remove(List<String> command, String key) {
        int position = command.indexOf(key);
        command.subList(position, position + 2).clear();
    }

    /** The runner classifies the original before opening an experimental batch. */
    public static void main(String[] args) throws IOException, InterruptedException {
        if (args.length == 1 && "grid".equals(args[0])) {
            SLOTS.forEach(slot -> System.out.println(slot + "\t" + qIndex(slot)));
            return;
        }
        if (args.length != 2 || !"eligible".equals(args[0])) {
            throw new IllegalArgumentException("Expected eligible and a source path");
        }
        System.out.println(AmfSourceProfile.supports(new Ffprobe().inspect(Path.of(args[1]))) ? "ELIGIBLE" : "PROFILE_OUTSIDE_TRIAL");
    }
}
