package com.rinkatokatog0d.mcrecorder.capture;

import com.rinkatokatog0d.mcrecorder.McRecorderClient;
import com.rinkatokatog0d.mcrecorder.config.RecorderConfig;
import com.rinkatokatog0d.mcrecorder.util.FfmpegLocator;
import net.minecraft.client.Minecraft;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.WritableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.stream.Stream;

public final class VideoRecorder {
    public enum State {
        IDLE,
        RECORDING,
        PAUSED
    }

    public enum Mode {
        NORMAL,
        REPLAY
    }

    private static final DateTimeFormatter FILE_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final int REPLAY_SEGMENT_SECONDS = 2;

    private final RecorderConfig config;
    private volatile State state = State.IDLE;
    private volatile Mode mode = Mode.NORMAL;
    private volatile String activeCodec = "libx264";
    private volatile boolean fallbackAttempted = false;

    private final AtomicBoolean acceptingFrames = new AtomicBoolean(false);
    private final AtomicBoolean savingReplay = new AtomicBoolean(false);
    private final AtomicLong encodedFrames = new AtomicLong(0);
    private final AtomicLong droppedFrames = new AtomicLong(0);

    // Direct off-heap pooled ByteBuffers -> zero heap GC churn and zero BufferedOutputStream copy
    private ArrayBlockingQueue<ByteBuffer> frameQueue;
    private ArrayBlockingQueue<ByteBuffer> freeBuffers;
    private Process ffmpegProcess;
    private Thread writerThread;
    private Thread logThread;
    private Path currentOutputFile;
    private Path replayTempDir;
    private String resolvedFfmpegExec;

    private int captureWidth;
    private int captureHeight;
    private int frameByteSize;
    private long startTimeNanos;
    private long pausedAccumulatedNanos;
    private long pauseStartedNanos;

    public VideoRecorder(RecorderConfig config) {
        this.config = config;
    }

    public synchronized String start(int width, int height) {
        return startInternal(width, height, Mode.NORMAL, config.codec, false);
    }

    public synchronized String startReplay(int width, int height) {
        if (config.replayBufferSeconds <= 0) {
            return "Replay buffer is disabled in settings (F8).";
        }
        return startInternal(width, height, Mode.REPLAY, config.codec, false);
    }

    private synchronized String startInternal(int width, int height, Mode targetMode, String codecToUse, boolean isFallback) {
        if (state != State.IDLE) {
            return "Recording is already running.";
        }
        if (width <= 0 || height <= 0) {
            return "Invalid framebuffer dimensions.";
        }

        String ffmpegExec = FfmpegLocator.resolveExecutable(config.ffmpegPath);
        if (ffmpegExec == null) {
            return "FFmpeg not found. Install FFmpeg or set its path in settings (F8).";
        }

        this.resolvedFfmpegExec = ffmpegExec;
        this.captureWidth = width;
        this.captureHeight = height;
        this.frameByteSize = width * height * 4;
        this.mode = targetMode;
        this.activeCodec = codecToUse;
        this.fallbackAttempted = isFallback;

        Path outDir = config.resolveOutputDirectory();
        try {
            Files.createDirectories(outDir);
        } catch (IOException e) {
            McRecorderClient.LOGGER.error("Failed to create recordings directory", e);
            return "Could not create output folder: " + outDir;
        }

        if (targetMode == Mode.REPLAY) {
            this.replayTempDir = outDir.resolve(".replay_buf");
            cleanDirectory(this.replayTempDir);
            try {
                Files.createDirectories(this.replayTempDir);
            } catch (IOException e) {
                McRecorderClient.LOGGER.error("Failed to create replay buffer directory", e);
                return "Could not create replay buffer folder: " + replayTempDir;
            }
            this.currentOutputFile = this.replayTempDir.resolve("seg_%03d.ts");
        } else {
            String timestamp = LocalDateTime.now().format(FILE_TIME_FMT);
            String ext = config.container.equalsIgnoreCase("mkv") ? "mkv" : "mp4";
            this.currentOutputFile = outDir.resolve("mc-" + timestamp + "." + ext);
        }

        List<String> cmd = buildFfmpegCommand(ffmpegExec, width, height, currentOutputFile, targetMode, codecToUse);
        McRecorderClient.LOGGER.info("Starting FFmpeg ({}): {}", targetMode, String.join(" ", cmd));

        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            this.ffmpegProcess = pb.start();
        } catch (IOException e) {
            McRecorderClient.LOGGER.error("Failed to launch FFmpeg", e);
            return "Failed to launch FFmpeg: " + e.getMessage();
        }

        this.encodedFrames.set(0);
        this.droppedFrames.set(0);
        this.startTimeNanos = System.nanoTime();
        this.pausedAccumulatedNanos = 0;
        this.pauseStartedNanos = 0;

        int poolSize = config.maxQueuedFrames + 3;
        this.frameQueue = new ArrayBlockingQueue<>(config.maxQueuedFrames);
        this.freeBuffers = new ArrayBlockingQueue<>(poolSize);
        for (int i = 0; i < poolSize; i++) {
            this.freeBuffers.offer(ByteBuffer.allocateDirect(this.frameByteSize));
        }

        this.acceptingFrames.set(true);
        this.state = State.RECORDING;

        startLogDrainThread(this.ffmpegProcess);
        startWriterThread(this.ffmpegProcess);
        return null;
    }

    private List<String> buildFfmpegCommand(
        String ffmpegExec,
        int width,
        int height,
        Path outputFile,
        Mode targetMode,
        String codecToUse
    ) {
        List<String> cmd = new ArrayList<>();
        cmd.add(ffmpegExec);
        cmd.add("-y");
        cmd.add("-hide_banner");
        cmd.add("-loglevel");
        cmd.add("warning");

        if ("h264_vaapi".equals(codecToUse)) {
            cmd.add("-vaapi_device");
            cmd.add("/dev/dri/renderD128");
        }

        // Input 0: raw video pipe
        cmd.add("-thread_queue_size");
        cmd.add("64");
        cmd.add("-f");
        cmd.add("rawvideo");
        cmd.add("-pix_fmt");
        cmd.add("rgba");
        cmd.add("-s");
        cmd.add(width + "x" + height);
        cmd.add("-r");
        cmd.add(String.valueOf(config.targetFps));
        cmd.add("-i");
        cmd.add("-");

        // Optional audio inputs (Desktop audio & Mic)
        List<String> audioInputs = resolveAudioInputs();
        for (String[] input : audioInputs) {
            cmd.add("-thread_queue_size");
            cmd.add("64");
            cmd.add("-f");
            cmd.add(input[0]);
            cmd.add("-i");
            cmd.add(input[1]);
        }

        StringBuilder vf = new StringBuilder("vflip");
        if (config.captureScalePercent == 75 || config.captureScalePercent == 50) {
            double scale = config.captureScalePercent / 100.0;
            vf.append(",scale=trunc(iw*").append(scale).append("/2)*2:trunc(ih*").append(scale).append("/2)*2:flags=fast_bilinear");
        } else {
            vf.append(",pad=ceil(iw/2)*2:ceil(ih/2)*2");
        }

        if ("h264_vaapi".equals(codecToUse)) {
            vf.append(",format=nv12,hwupload");
        }

        if (audioInputs.size() == 2) {
            cmd.add("-filter_complex");
            cmd.add("[0:v]" + vf + "[vout];[1:a][2:a]amix=inputs=2:duration=first:dropout_transition=2[aout]");
            cmd.add("-map");
            cmd.add("[vout]");
            cmd.add("-map");
            cmd.add("[aout]");
        } else {
            cmd.add("-vf");
            cmd.add(vf.toString());
            if (audioInputs.size() == 1) {
                cmd.add("-map");
                cmd.add("0:v");
                cmd.add("-map");
                cmd.add("1:a");
            }
        }

        cmd.add("-c:v");
        cmd.add(codecToUse);

        if ("libx264".equals(codecToUse) || "libx265".equals(codecToUse)) {
            cmd.add("-pix_fmt");
            cmd.add("yuv420p");
            cmd.add("-preset");
            cmd.add(config.preset);
            cmd.add("-tune");
            cmd.add("zerolatency");
            cmd.add("-crf");
            cmd.add(String.valueOf(config.crf));
            if ("libx264".equals(codecToUse)) {
                cmd.add("-x264-params");
                cmd.add("rc-lookahead=0:sync-lookahead=0:bframes=0:ref=1");
            }
            if (config.encoderThreads > 0) {
                cmd.add("-threads");
                cmd.add(String.valueOf(config.encoderThreads));
            }
        } else if ("h264_nvenc".equals(codecToUse)) {
            cmd.add("-pix_fmt");
            cmd.add("yuv420p");
            cmd.add("-preset");
            cmd.add("p4");
            cmd.add("-tune");
            cmd.add("ll");
            cmd.add("-cq");
            cmd.add(String.valueOf(config.crf));
        } else if ("h264_vaapi".equals(codecToUse)) {
            cmd.add("-qp");
            cmd.add(String.valueOf(config.crf));
        }

        if (!audioInputs.isEmpty()) {
            cmd.add("-c:a");
            cmd.add("aac");
            cmd.add("-b:a");
            cmd.add("128k");
        }

        if (targetMode == Mode.REPLAY) {
            int segmentCount = Math.max(3, (int) Math.ceil((double) config.replayBufferSeconds / REPLAY_SEGMENT_SECONDS) + 2);
            cmd.add("-force_key_frames");
            cmd.add("expr:gte(t,n_forced*" + REPLAY_SEGMENT_SECONDS + ")");
            cmd.add("-f");
            cmd.add("segment");
            cmd.add("-segment_time");
            cmd.add(String.valueOf(REPLAY_SEGMENT_SECONDS));
            cmd.add("-segment_wrap");
            cmd.add(String.valueOf(segmentCount));
            cmd.add("-reset_timestamps");
            cmd.add("1");
            cmd.add(outputFile.toAbsolutePath().toString());
        } else {
            if (config.container.equalsIgnoreCase("mp4")) {
                cmd.add("-movflags");
                cmd.add("+faststart");
            }
            cmd.add(outputFile.toAbsolutePath().toString());
        }

        return cmd;
    }

    private List<String[]> resolveAudioInputs() {
        List<String[]> inputs = new ArrayList<>();
        if (!config.recordAudio && !config.recordMic) {
            return inputs;
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("linux")) {
            if (config.recordAudio) {
                String source = "default".equalsIgnoreCase(config.audioDevice)
                    ? detectLinuxDefaultMonitor()
                    : config.audioDevice;
                inputs.add(new String[]{"pulse", source});
            }
            if (config.recordMic) {
                inputs.add(new String[]{"pulse", config.micDevice});
            }
        } else if (os.contains("win")) {
            if (config.recordAudio && !"default".equalsIgnoreCase(config.audioDevice)) {
                inputs.add(new String[]{"dshow", "audio=" + config.audioDevice});
            }
            if (config.recordMic && !"default".equalsIgnoreCase(config.micDevice)) {
                inputs.add(new String[]{"dshow", "audio=" + config.micDevice});
            }
        } else if (os.contains("mac")) {
            if (config.recordAudio || config.recordMic) {
                inputs.add(new String[]{"avfoundation", ":0"});
            }
        }
        return inputs;
    }

    private String detectLinuxDefaultMonitor() {
        try {
            Process p = new ProcessBuilder("pactl", "get-default-sink").start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String sink = reader.readLine();
                if (p.waitFor(2, TimeUnit.SECONDS) && sink != null && !sink.isBlank()) {
                    return sink.trim() + ".monitor";
                }
            }
        } catch (Exception e) {
            McRecorderClient.LOGGER.debug("pactl monitor auto-detect failed, using default pulse source", e);
        }
        return "default";
    }

    private void startWriterThread(Process process) {
        this.writerThread = new Thread(() -> {
            try (WritableByteChannel channel = Channels.newChannel(process.getOutputStream())) {
                while (acceptingFrames.get() || !frameQueue.isEmpty()) {
                    ByteBuffer frame = frameQueue.poll(50, TimeUnit.MILLISECONDS);
                    if (frame != null) {
                        frame.flip();
                        while (frame.hasRemaining()) {
                            channel.write(frame);
                        }
                        encodedFrames.incrementAndGet();
                        frame.clear();
                        if (freeBuffers != null) {
                            freeBuffers.offer(frame);
                        }
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                McRecorderClient.LOGGER.warn("FFmpeg pipe closed (codec={}, encoded={}): {}",
                    activeCodec, encodedFrames.get(), e.getMessage());
                acceptingFrames.set(false);
                boolean shouldFallback = "h264_vaapi".equals(activeCodec)
                    && !fallbackAttempted
                    && encodedFrames.get() <= 2;
                state = State.IDLE;
                if (shouldFallback) {
                    triggerVaapiFallback();
                }
            }
        }, "MC-Recorder-Encoder");
        this.writerThread.setDaemon(true);
        this.writerThread.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
        this.writerThread.start();
    }

    private void triggerVaapiFallback() {
        final int w = this.captureWidth;
        final int h = this.captureHeight;
        final Mode m = this.mode;
        Thread fallbackThread = new Thread(() -> {
            stopProcessOnly();
            String err = startInternal(w, h, m, "libx264", true);
            Minecraft client = Minecraft.getInstance();
            if (err == null) {
                McRecorderClient.notifyPlayer(client,
                    "§e[MC-Recorder]§r h264_vaapi failed on this GPU/driver — auto-switched to §flibx264 (ultrafast)§r.");
            } else {
                McRecorderClient.notifyPlayer(client,
                    "§c[MC-Recorder]§r VAAPI fallback failed: " + err);
            }
        }, "MC-Recorder-VAAPI-Fallback");
        fallbackThread.setDaemon(true);
        fallbackThread.start();
    }

    private void startLogDrainThread(Process process) {
        this.logThread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    McRecorderClient.LOGGER.info("[FFmpeg] {}", line);
                }
            } catch (IOException ignored) {
            }
        }, "MC-Recorder-FFmpegLog");
        this.logThread.setDaemon(true);
        this.logThread.start();
    }

    public void saveReplayClip(Consumer<String> onComplete) {
        if (state == State.IDLE || mode != Mode.REPLAY || replayTempDir == null) {
            onComplete.accept(null);
            return;
        }
        if (!savingReplay.compareAndSet(false, true)) {
            onComplete.accept("BUSY");
            return;
        }
        final Path tempDir = this.replayTempDir;
        final String ffmpegExec = this.resolvedFfmpegExec;
        final Path outDir = config.resolveOutputDirectory();
        final String ext = config.container.equalsIgnoreCase("mkv") ? "mkv" : "mp4";
        final int targetSeconds = config.replayBufferSeconds;

        Thread saver = new Thread(() -> {
            try {
                List<Path> segments;
                try (Stream<Path> stream = Files.list(tempDir)) {
                    segments = stream
                        .filter(p -> p.getFileName().toString().endsWith(".ts"))
                        .sorted(Comparator.comparing(VideoRecorder::getModifiedSafe))
                        .toList();
                }

                if (segments.isEmpty()) {
                    onComplete.accept(null);
                    return;
                }

                // Exclude the newest segment if FFmpeg may still be writing it
                int maxKeep = Math.max(1, (int) Math.ceil((double) targetSeconds / REPLAY_SEGMENT_SECONDS));
                List<Path> completed = segments.size() > 1 ? segments.subList(0, segments.size() - 1) : segments;
                int startIdx = Math.max(0, completed.size() - maxKeep);
                List<Path> chosen = completed.subList(startIdx, completed.size());

                Path listFile = tempDir.resolve("concat.txt");
                StringBuilder sb = new StringBuilder();
                for (Path seg : chosen) {
                    sb.append("file '").append(seg.toAbsolutePath().toString().replace("'", "'\\''")).append("'\n");
                }
                Files.writeString(listFile, sb.toString());

                String timestamp = LocalDateTime.now().format(FILE_TIME_FMT);
                Path clipOut = outDir.resolve("mc-replay-" + timestamp + "." + ext);

                List<String> cmd = new ArrayList<>();
                cmd.add(ffmpegExec);
                cmd.add("-y");
                cmd.add("-hide_banner");
                cmd.add("-loglevel");
                cmd.add("warning");
                cmd.add("-f");
                cmd.add("concat");
                cmd.add("-safe");
                cmd.add("0");
                cmd.add("-i");
                cmd.add(listFile.toAbsolutePath().toString());
                cmd.add("-c");
                cmd.add("copy");
                if ("mp4".equals(ext)) {
                    cmd.add("-movflags");
                    cmd.add("+faststart");
                }
                cmd.add(clipOut.toAbsolutePath().toString());

                Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
                boolean ok = p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0;
                onComplete.accept(ok ? clipOut.toAbsolutePath().toString() : null);
            } catch (Exception e) {
                McRecorderClient.LOGGER.error("Failed to save replay clip", e);
                onComplete.accept(null);
            } finally {
                savingReplay.set(false);
            }
        }, "MC-Recorder-ReplaySaver");
        saver.setDaemon(true);
        saver.start();
    }

    private static FileTime getModifiedSafe(Path p) {
        try {
            return Files.getLastModifiedTime(p);
        } catch (IOException e) {
            return FileTime.fromMillis(0);
        }
    }

    private static void cleanDirectory(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }

    public ByteBuffer borrowFrameBuffer(int requiredBytes) {
        if (state != State.RECORDING || !acceptingFrames.get() || freeBuffers == null || requiredBytes != frameByteSize) {
            return null;
        }
        ByteBuffer buf = freeBuffers.poll();
        if (buf == null) {
            droppedFrames.incrementAndGet();
            return null;
        }
        buf.clear();
        return buf;
    }

    public boolean offerFrame(ByteBuffer rgbaBuffer) {
        if (rgbaBuffer == null) {
            return false;
        }
        if (state != State.RECORDING || !acceptingFrames.get() || frameQueue == null) {
            rgbaBuffer.clear();
            if (freeBuffers != null) {
                freeBuffers.offer(rgbaBuffer);
            }
            return false;
        }
        boolean offered = frameQueue.offer(rgbaBuffer);
        if (!offered) {
            droppedFrames.incrementAndGet();
            rgbaBuffer.clear();
            if (freeBuffers != null) {
                freeBuffers.offer(rgbaBuffer);
            }
        }
        return offered;
    }

    public synchronized boolean togglePause() {
        if (state == State.RECORDING) {
            state = State.PAUSED;
            pauseStartedNanos = System.nanoTime();
            return true;
        } else if (state == State.PAUSED) {
            pausedAccumulatedNanos += System.nanoTime() - pauseStartedNanos;
            pauseStartedNanos = 0;
            state = State.RECORDING;
            return false;
        }
        return false;
    }

    private void stopProcessOnly() {
        if (ffmpegProcess != null) {
            try {
                boolean exited = ffmpegProcess.waitFor(5, TimeUnit.SECONDS);
                if (!exited) {
                    ffmpegProcess.destroyForcibly();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                ffmpegProcess.destroyForcibly();
            }
            ffmpegProcess = null;
        }
        if (freeBuffers != null) {
            freeBuffers.clear();
        }
    }

    public synchronized String stop() {
        if (state == State.IDLE) {
            return "";
        }
        Mode stoppedMode = this.mode;
        acceptingFrames.set(false);
        state = State.IDLE;

        if (writerThread != null) {
            try {
                writerThread.join(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        if (ffmpegProcess != null) {
            try {
                boolean exited = ffmpegProcess.waitFor(15, TimeUnit.SECONDS);
                if (!exited) {
                    McRecorderClient.LOGGER.warn("FFmpeg did not exit cleanly within timeout; terminating.");
                    ffmpegProcess.destroyForcibly();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                ffmpegProcess.destroyForcibly();
            }
            ffmpegProcess = null;
        }

        if (freeBuffers != null) {
            freeBuffers.clear();
        }

        if (stoppedMode == Mode.REPLAY) {
            cleanDirectory(replayTempDir);
            McRecorderClient.LOGGER.info("Replay buffer stopped (encoded={}, dropped={})",
                encodedFrames.get(), droppedFrames.get());
            return "";
        }

        String saved = currentOutputFile != null ? currentOutputFile.toAbsolutePath().toString() : "";
        McRecorderClient.LOGGER.info("Recording finalized: {} (codec={}, encoded={}, dropped={})",
            saved, activeCodec, encodedFrames.get(), droppedFrames.get());
        return saved;
    }

    public State getState() {
        return state;
    }

    public Mode getMode() {
        return mode;
    }

    public String getActiveCodec() {
        return activeCodec;
    }

    public boolean isReplayMode() {
        return mode == Mode.REPLAY && state != State.IDLE;
    }

    public boolean isActive() {
        return state != State.IDLE;
    }

    public boolean isRecording() {
        return state == State.RECORDING;
    }

    public int getCaptureWidth() {
        return captureWidth;
    }

    public int getCaptureHeight() {
        return captureHeight;
    }

    public long getEncodedFrames() {
        return encodedFrames.get();
    }

    public long getDroppedFrames() {
        return droppedFrames.get();
    }

    public long getElapsedSeconds() {
        if (state == State.IDLE) {
            return 0;
        }
        long now = (state == State.PAUSED && pauseStartedNanos > 0) ? pauseStartedNanos : System.nanoTime();
        long activeNanos = Math.max(0, (now - startTimeNanos) - pausedAccumulatedNanos);
        return TimeUnit.NANOSECONDS.toSeconds(activeNanos);
    }

    public Path getCurrentOutputFile() {
        return currentOutputFile;
    }
}
