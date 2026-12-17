package com.feiyu.chronoecho.client.video;

import org.bytedeco.ffmpeg.global.avutil;
import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.Frame;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 阶段 95：本地视频解码（FFmpeg / JavaCV，随模组打包 Windows x64 原生库）。
 * - 视频线程：FFmpegFrameGrabber 解码为 RGBA 帧，按时间戳节流；最新的打包帧放在 latest 里给渲染线程上传 GL 纹理。
 * - 音频线程：另一路 FFmpegFrameGrabber 解 PCM(S16/44100/立体声) → SourceDataLine 播放（带音量）。
 * 支持 FFmpeg 能解的格式（H.264/H.265/AV1 的 MP4/MKV/WebM 等）；分辨率/帧率受 MAX_W/MAX_H/MAX_FPS 限制。
 */
public final class VideoPlayer {
    /** 解码后的画面尺寸上限（按源宽高比缩放）与播放帧率上限。 */
    public static final int MAX_W = 1280;
    public static final int MAX_H = 720;
    public static final double MAX_FPS = 60.0;

    private final File file;
    private final boolean loop;
    private volatile int volume;
    private volatile boolean running = true;
    private volatile boolean finished;
    private volatile int frameWidth;
    private volatile int frameHeight;
    private volatile ByteBuffer latest;
    private final AtomicLong seq = new AtomicLong();
    private volatile double playheadMs;
    private final long startMs;
    private Thread videoThread;
    private Thread audioThread;

    public VideoPlayer(File file, long startMs, int volume, boolean loop) {
        this.file = file;
        this.startMs = Math.max(0, startMs);
        this.volume = Math.max(0, Math.min(100, volume));
        this.loop = loop;
    }

    public VideoPlayer start() {
        videoThread = new Thread(this::runVideo, "chronoecho-video");
        videoThread.setDaemon(true);
        audioThread = new Thread(this::runAudio, "chronoecho-video-audio");
        audioThread.setDaemon(true);
        videoThread.start();
        audioThread.start();
        return this;
    }

    public void stop() {
        running = false;
        Thread v = videoThread;
        Thread a = audioThread;
        if (v != null) {
            v.interrupt();
        }
        if (a != null) {
            a.interrupt();
        }
    }

    public void setVolume(int volume) {
        this.volume = Math.max(0, Math.min(100, volume));
    }

    public int volume() {
        return volume;
    }

    public long seq() {
        return seq.get();
    }

    public ByteBuffer latestFrame() {
        return latest;
    }

    public int frameWidth() {
        return frameWidth;
    }

    public int frameHeight() {
        return frameHeight;
    }

    public double playheadMs() {
        return playheadMs;
    }

    public boolean isFinished() {
        return finished && !loop;
    }

    /** 跳到指定毫秒（重新开始解码线程。简单可靠：停掉旧线程再起新的）。 */
    public VideoPlayer seek(long ms) {
        stop();
        return new VideoPlayer(file, ms, volume, loop).start();
    }

    private void runVideo() {
        FFmpegFrameGrabber g = null;
        try {
            g = new FFmpegFrameGrabber(file);
            g.setPixelFormat(avutil.AV_PIX_FMT_RGBA);
            g.start();
            int ow = g.getImageWidth();
            int oh = g.getImageHeight();
            double fps = g.getFrameRate();
            if (fps <= 0 || Double.isNaN(fps)) {
                fps = 30;
            }
            if (fps > MAX_FPS) {
                fps = MAX_FPS;
            }
            g.stop();
            if (ow <= 0 || oh <= 0) {
                finished = true;
                return;
            }
            double scale = Math.min(1.0, Math.min((double) MAX_W / ow, (double) MAX_H / oh));
            int tw = Math.max(2, ((int) Math.round(ow * scale)) & ~1);
            int th = Math.max(2, ((int) Math.round(oh * scale)) & ~1);
            g.setImageWidth(tw);
            g.setImageHeight(th);
            g.start();
            long startUs = startMs * 1000L;
            g.setTimestamp(startUs);
            System.out.println("[ChronoEcho video] decode start: " + file.getName() + " " + ow + "x" + oh + " -> " + tw + "x" + th + " fps=" + fps + " at=" + startMs + "ms");
            long startNanos = System.nanoTime();
            long frameNs = (long) (1_000_000_000L / fps);
            long nextDue = startNanos;
            byte[] row = new byte[tw * 4];
            frameWidth = tw;
            frameHeight = th;
            while (running) {
                Frame f = g.grabImage();
                if (f == null) {
                    if (loop) {
                        g.stop();
                        g = new FFmpegFrameGrabber(file);
                        g.setPixelFormat(avutil.AV_PIX_FMT_RGBA);
                        g.setImageWidth(tw);
                        g.setImageHeight(th);
                        g.start();
                        g.setTimestamp(0);
                        startUs = 0;
                        startNanos = System.nanoTime();
                        nextDue = startNanos;
                        continue;
                    }
                    break;
                }
                if (f.image == null || f.image.length == 0 || !(f.image[0] instanceof ByteBuffer src)) {
                    continue;
                }
                int stride = f.imageStride > 0 ? f.imageStride : tw * 4;
                src.rewind();
                ByteBuffer packed = ByteBuffer.allocateDirect(tw * th * 4).order(ByteOrder.nativeOrder());
                for (int y = 0; y < th; y++) {
                    src.position(y * stride);
                    src.get(row);
                    packed.put(row);
                }
                packed.flip();
                latest = packed;
                seq.incrementAndGet();
                playheadMs = f.timestamp / 1000.0;
                // 按时间戳节流（以源时间戳为准，避免解码快慢影响画面节奏）。
                long due = startNanos + (f.timestamp - startUs) * 1000L;
                nextDue = Math.max(nextDue, due);
                long wait = nextDue - System.nanoTime();
                if (wait > 1_000_000L) {
                    Thread.sleep(wait / 1_000_000L, (int) (wait % 1_000_000L));
                } else if (wait < -200_000_000L) {
                    // 落后太多就丢掉时间基准（例如系统卡顿后），不追赶。
                    startNanos -= wait + frameNs;
                    nextDue = System.nanoTime();
                }
            }
        } catch (Throwable t) {
            System.out.println("[ChronoEcho video] decode error: " + t);
            t.printStackTrace();
        } finally {
            if (g != null) {
                try {
                    g.stop();
                } catch (Throwable ignored) {
                }
            }
            finished = true;
        }
    }

    private void runAudio() {
        if (volume <= 0) {
            return;
        }
        FFmpegFrameGrabber g = null;
        SourceDataLine line = null;
        try {
            g = new FFmpegFrameGrabber(file);
            g.setSampleFormat(avutil.AV_SAMPLE_FMT_S16);
            g.setSampleRate(44100);
            g.setAudioChannels(2);
            g.start();
            if (g.getAudioChannels() <= 0) {
                return;
            }
            g.setTimestamp(Math.max(0, startMs) * 1000L);
            AudioFormat format = new AudioFormat(44100f, 16, 2, true, false);
            line = AudioSystem.getSourceDataLine(format);
            line.open(format, 44100 * 4);
            line.start();
            byte[] bytes = new byte[8192];
            while (running) {
                Frame f = g.grabSamples();
                if (f == null) {
                    if (loop) {
                        g.stop();
                        g = new FFmpegFrameGrabber(file);
                        g.setSampleFormat(avutil.AV_SAMPLE_FMT_S16);
                        g.setSampleRate(44100);
                        g.setAudioChannels(2);
                        g.start();
                        g.setTimestamp(0);
                        continue;
                    }
                    break;
                }
                if (f.samples == null || f.samples.length == 0 || !(f.samples[0] instanceof ShortBuffer sb)) {
                    continue;
                }
                while (sb.hasRemaining() && running) {
                    int n = Math.min(sb.remaining(), bytes.length / 2);
                    int vol = volume;
                    for (int i = 0; i < n; i++) {
                        int v = sb.get();
                        if (vol != 100) {
                            v = (int) (v * (vol / 100.0f));
                        }
                        bytes[i * 2] = (byte) (v & 0xFF);
                        bytes[i * 2 + 1] = (byte) ((v >> 8) & 0xFF);
                    }
                    line.write(bytes, 0, n * 2);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (line != null) {
                try {
                    line.stop();
                    line.close();
                } catch (Throwable ignored) {
                }
            }
            if (g != null) {
                try {
                    g.stop();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
