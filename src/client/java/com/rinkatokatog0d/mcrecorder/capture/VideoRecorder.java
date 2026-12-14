package com.rinkatokatog0d.mcrecorder.capture;

import com.rinkatokatog0d.mcrecorder.McRecorderClient;
import com.rinkatokatog0d.mcrecorder.config.RecorderConfig;
import com.rinkatokatog0d.mcrecorder.util.FfmpegLocator;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class VideoRecorder {
    public enum State {
        IDLE,
        RECORDING,
        PAUSED
    }

    private static final DateTimeFormatter FILE_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    private final RecorderConfig config;
    private volatile State state = State.IDLE;
    private final AtomicBoolean acceptingFrames = new AtomicBoolean(false);
    private final AtomicLong encodedFrames = new AtomicLong(0);
    private final AtomicLong droppedFrames = new AtomicLong(0);

    private ArrayBlockingQueue<byte[]> frameQueue;
    private ArrayBlockingQueue<byte[]> freeBuffers;
    private Process ffmpegProcess;
    private Thread writerThread;
    private Thread logThread;
    private Path currentOutputFile;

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

        this.captureWidth = width;
        this.captureHeight = height;
        this.frameByteSize = width * height * 4;

        Path outDir = config.resolveOutputDirectory();
        try {
            Files.createDirectories(outDir);
        } catch (IOException e) {
            McRecorderClient.LOGGER.error("Failed to create recordings directory", e);
            return "Could not create output folder: " + outDir;
        }

        String timestamp = LocalDateTime.now().format(FILE_TIME_FMT);
        String ext = config.container.equalsIgnoreCase("mkv") ? "mkv" : "mp4";
        this.currentOutputFile = outDir.resolve("mc-" + timestamp + "." + ext);

        List<String> cmd = buildFfmpegCommand(ffmpegExec, width, height, currentOutputFile);
        McRecorderClient.LOGGER.info("Starting FFmpeg: {}", String.join(" ", cmd));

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

        int poolSize = config.maxQueuedFrames + 2;
        this.frameQueue = new ArrayBlockingQueue<>(config.maxQueuedFrames);
        this.freeBuffers = new ArrayBlockingQueue<>(poolSize);
        for (int i = 0; i < poolSize; i++) {
            this.freeBuffers.offer(new byte[this.frameByteSize]);
        }

        this.acceptingFrames.set(true);
        this.state = State.RECORDING;

        startLogDrainThread(this.ffmpegProcess);
        startWriterThread(this.ffmpegProcess);
        return null;
    }

    private List<String> buildFfmpegCommand(String ffmpegExec, int width, int height, Path outputFile) {
        List<String> cmd = new ArrayList<>();
        cmd.add(ffmpegExec);
        cmd.add("-y");
        cmd.add("-hide_banner");
        cmd.add("-loglevel");
        cmd.add("warning");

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

        cmd.add("-vf");
        cmd.add("vflip,pad=ceil(iw/2)*2:ceil(ih/2)*2");

        cmd.add("-c:v");
        cmd.add(config.codec);
        cmd.add("-pix_fmt");
        cmd.add("yuv420p");

        if (config.codec.equals("libx264") || config.codec.equals("libx265")) {
            cmd.add("-preset");
            cmd.add(config.preset);
            cmd.add("-crf");
            cmd.add(String.valueOf(config.crf));
        } else if (config.codec.equals("h264_nvenc")) {
            cmd.add("-preset");
            cmd.add("p4");
            cmd.add("-cq");
            cmd.add(String.valueOf(config.crf));
        } else if (config.codec.equals("h264_vaapi")) {
            cmd.add("-qp");
            cmd.add(String.valueOf(config.crf));
        }

        if (config.container.equalsIgnoreCase("mp4")) {
            cmd.add("-movflags");
            cmd.add("+faststart");
        }

        cmd.add(outputFile.toAbsolutePath().toString());
        return cmd;
    }

    private void startWriterThread(Process process) {
        this.writerThread = new Thread(() -> {
            try (OutputStream stdin = process.getOutputStream()) {
                while (acceptingFrames.get() || !frameQueue.isEmpty()) {
                    byte[] frame = frameQueue.poll(50, TimeUnit.MILLISECONDS);
                    if (frame != null) {
                        stdin.write(frame);
                        encodedFrames.incrementAndGet();
                        if (freeBuffers != null) {
                            freeBuffers.offer(frame);
                        }
                    }
                }
                stdin.flush();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                McRecorderClient.LOGGER.error("Error piping frame to FFmpeg", e);
                acceptingFrames.set(false);
                state = State.IDLE;
            }
        }, "MC-Recorder-Encoder");
        this.writerThread.setDaemon(true);
        this.writerThread.start();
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

    public byte[] borrowFrameBuffer(int requiredBytes) {
        if (state != State.RECORDING || !acceptingFrames.get() || freeBuffers == null || requiredBytes != frameByteSize) {
            return null;
        }
        byte[] buf = freeBuffers.poll();
        if (buf == null) {
            droppedFrames.incrementAndGet();
        }
        return buf;
    }

    public boolean offerFrame(byte[] rgbaBytes) {
        if (rgbaBytes == null) {
            return false;
        }
        if (state != State.RECORDING || !acceptingFrames.get() || frameQueue == null) {
            if (freeBuffers != null) {
                freeBuffers.offer(rgbaBytes);
            }
            return false;
        }
        boolean offered = frameQueue.offer(rgbaBytes);
        if (!offered) {
            droppedFrames.incrementAndGet();
            if (freeBuffers != null) {
                freeBuffers.offer(rgbaBytes);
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

    public synchronized String stop() {
        if (state == State.IDLE) {
            return "";
        }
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

        String saved = currentOutputFile != null ? currentOutputFile.toAbsolutePath().toString() : "";
        McRecorderClient.LOGGER.info("Recording finalized: {} (encoded={}, dropped={})",
            saved, encodedFrames.get(), droppedFrames.get());
        return saved;
    }

    public State getState() {
        return state;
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

import com.rinkatokatog0d.mcrecorder.util.FfmpegLocator;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class VideoRecorder {
    public enum State {
        IDLE,
        RECORDING,
        PAUSED
    }

    private static final DateTimeFormatter FILE_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    private final RecorderConfig config;
    private volatile State state = State.IDLE;
    private final AtomicBoolean acceptingFrames = new AtomicBoolean(false);
    private final AtomicLong encodedFrames = new AtomicLong(0);
    private final AtomicLong droppedFrames = new AtomicLong(0);

    private ArrayBlockingQueue<byte[]> frameQueue;
    private Process ffmpegProcess;
    private Thread writerThread;
    private Thread logThread;
    private Path currentOutputFile;

    private int captureWidth;
    private int captureHeight;
    private long startTimeNanos;
    private long pausedAccumulatedNanos;
    private long pauseStartedNanos;

    public VideoRecorder(RecorderConfig config) {
        this.config = config;
    }

    public synchronized String start(int width, int height) {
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

        this.captureWidth = width;
        this.captureHeight = height;

        Path outDir = config.resolveOutputDirectory();
        try {
            Files.createDirectories(outDir);
        } catch (IOException e) {
            McRecorderClient.LOGGER.error("Failed to create recordings directory", e);
            return "Could not create output folder: " + outDir;
        }

        String timestamp = LocalDateTime.now().format(FILE_TIME_FMT);
        String ext = config.container.equalsIgnoreCase("mkv") ? "mkv" : "mp4";
        this.currentOutputFile = outDir.resolve("mc-" + timestamp + "." + ext);

        List<String> cmd = buildFfmpegCommand(ffmpegExec, width, height, currentOutputFile);
        McRecorderClient.LOGGER.info("Starting FFmpeg: {}", String.join(" ", cmd));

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

        this.frameQueue = new ArrayBlockingQueue<>(config.maxQueuedFrames);
        this.acceptingFrames.set(true);
        this.state = State.RECORDING;

        startLogDrainThread(this.ffmpegProcess);
        startWriterThread(this.ffmpegProcess);
        return null;
    }

    private List<String> buildFfmpegCommand(String ffmpegExec, int width, int height, Path outputFile) {
        List<String> cmd = new ArrayList<>();
        cmd.add(ffmpegExec);
        cmd.add("-y");
        cmd.add("-hide_banner");
        cmd.add("-loglevel");
        cmd.add("warning");

        // Raw top-down RGBA video input from Blaze3D Screenshot readback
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

        // Ensure even dimensions for yuv420p
        cmd.add("-vf");
        cmd.add("pad=ceil(iw/2)*2:ceil(ih/2)*2");

        cmd.add("-c:v");
        cmd.add(config.codec);
        cmd.add("-pix_fmt");
        cmd.add("yuv420p");

        if (config.codec.equals("libx264") || config.codec.equals("libx265")) {
            cmd.add("-preset");
            cmd.add(config.preset);
            cmd.add("-crf");
            cmd.add(String.valueOf(config.crf));
        } else if (config.codec.equals("h264_nvenc")) {
            cmd.add("-preset");
            cmd.add("p4");
            cmd.add("-cq");
            cmd.add(String.valueOf(config.crf));
        } else if (config.codec.equals("h264_vaapi")) {
            cmd.add("-qp");
            cmd.add(String.valueOf(config.crf));
        }

        if (config.container.equalsIgnoreCase("mp4")) {
            cmd.add("-movflags");
            cmd.add("+faststart");
        }

        cmd.add(outputFile.toAbsolutePath().toString());
        return cmd;
    }

    private void startWriterThread(Process process) {
        this.writerThread = new Thread(() -> {
            try (OutputStream stdin = process.getOutputStream()) {
                while (acceptingFrames.get() || !frameQueue.isEmpty()) {
                    byte[] frame = frameQueue.poll(50, TimeUnit.MILLISECONDS);
                    if (frame != null) {
                        stdin.write(frame);
                        encodedFrames.incrementAndGet();
                    }
                }
                stdin.flush();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                McRecorderClient.LOGGER.error("Error piping frame to FFmpeg", e);
                acceptingFrames.set(false);
                state = State.IDLE;
            }
        }, "MC-Recorder-Encoder");
        this.writerThread.setDaemon(true);
        this.writerThread.start();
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

    public boolean offerFrame(byte[] rgbaBytes) {
        if (state != State.RECORDING || !acceptingFrames.get() || frameQueue == null) {
            return false;
        }
        boolean offered = frameQueue.offer(rgbaBytes);
        if (!offered) {
            droppedFrames.incrementAndGet();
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

    public synchronized String stop() {
        if (state == State.IDLE) {
            return "";
        }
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

        String saved = currentOutputFile != null ? currentOutputFile.toAbsolutePath().toString() : "";
        McRecorderClient.LOGGER.info("Recording finalized: {} (encoded={}, dropped={})",
            saved, encodedFrames.get(), droppedFrames.get());
        return saved;
    }

    public State getState() {
        return state;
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
