package com.rinkatokatog0d.mcrecorder.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class FfmpegLocator {
    private FfmpegLocator() {
    }

    public static String resolveExecutable(String configuredPath) {
        List<String> candidates = new ArrayList<>();
        if (configuredPath != null && !configuredPath.isBlank()) {
            candidates.add(configuredPath.trim());
        }
        candidates.add("ffmpeg");
        candidates.add("/usr/bin/ffmpeg");
        candidates.add("/usr/local/bin/ffmpeg");
        candidates.add("C:\\ffmpeg\\bin\\ffmpeg.exe");

        for (String candidate : candidates) {
            if (isExecutableAvailable(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    public static boolean isExecutableAvailable(String executable) {
        if (executable == null || executable.isBlank()) {
            return false;
        }
        if (executable.contains("/") || executable.contains("\\")) {
            Path p = Path.of(executable);
            if (!Files.exists(p)) {
                return false;
            }
        }
        try {
            Process proc = new ProcessBuilder(executable, "-version")
                .redirectErrorStream(true)
                .start();
            boolean finished = proc.waitFor(3, TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                return false;
            }
            return proc.exitValue() == 0;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return false;
        }
    }
}
