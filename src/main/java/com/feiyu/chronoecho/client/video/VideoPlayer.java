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
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("chronoecho-video");

    /**
     * 阶段 97：JavaCPP 自己解压 DLL 时，新写出的文件可能被杀毒软件/索引器瞬间占用，
     * 报 “另一个程序正在使用此文件，进程无法访问”并使类初始化永久失败。
     * 这里先从我们自己的 jar 里把 org/bytedeco/.../windows-x86_64/*.dll 解到缓存目录（带重试、临时文件+改名），
     * 之后 JavaCPP 发现文件已在且大小一致就不再解压，直接加载。
     */
    private static void preExtractNatives() {
        try {
            String cache = System.getProperty("org.bytedeco.javacpp.cachedir");
            if (cache == null || cache.isEmpty()) {
                return;
            }
            java.io.File platDir = new java.io.File(cache, "windows-x86_64");
            if (!platDir.isDirectory() && !platDir.mkdirs()) {
                return;
            }
            // 阶段 97/98：模组 jar（发布版用 Forge 的模组文件路径；开发版是目录——再退回到 bytedeco 类的 CodeSource jar）。
            java.util.List<java.io.File> jars = new java.util.ArrayList<>();
            try {
                var modFile = net.minecraftforge.fml.ModList.get().getModFileById("chronoecho");
                if (modFile != null) {
                    String path = modFile.getFile().getFilePath().toString();
                    java.io.File f = new java.io.File(path);
                    if (f.isFile() && path.endsWith(".jar")) {
                        jars.add(f);
                    }
                }
            } catch (Throwable ignored) {
            }
            for (java.util.function.Supplier<Class<?>> sc : new java.util.function.Supplier[] {
                    () -> org.bytedeco.ffmpeg.global.avutil.class, () -> org.bytedeco.javacpp.Loader.class }) {
                try {
                    java.net.URL loc = sc.get().getProtectionDomain().getCodeSource().getLocation();
                    if (loc != null && "file".equals(loc.getProtocol())) {
                        java.io.File f = new java.io.File(loc.toURI());
                        if (f.isFile() && f.getName().endsWith(".jar") && !jars.contains(f)) {
                            jars.add(f);
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            // 开发环境：bytedeco 的 jar 在模块路径/类路径上（CodeSource 是 union: URL，拿不到文件）——从这两个属性里找。
            for (String prop : new String[] { System.getProperty("jdk.module.path", ""), System.getProperty("java.class.path", "") }) {
                for (String piece : prop.split(java.io.File.pathSeparator)) {
                    if (piece.isEmpty()) {
                        continue;
                    }
                    java.io.File f = new java.io.File(piece);
                    if (f.isFile() && f.getName().endsWith(".jar")
                            && (f.getName().contains("javacpp") || f.getName().contains("javacv")
                            || f.getName().contains("ffmpeg")) && !jars.contains(f)) {
                        jars.add(f);
                    }
                }
            }
            if (jars.isEmpty()) {
                return;
            }
            int copied = 0;
            int failed = 0;
            for (java.io.File srcFile : jars) {
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(srcFile)) {
                java.util.Enumeration<? extends java.util.zip.ZipEntry> en = zip.entries();
                while (en.hasMoreElements()) {
                    java.util.zip.ZipEntry e = en.nextElement();
                    String n = e.getName();
                    if (e.isDirectory() || !n.startsWith("org/bytedeco/") || !n.contains("/windows-x86_64/")
                            || !n.endsWith(".dll")) {
                        continue;
                    }
                    java.io.File target = new java.io.File(platDir, n.substring(n.lastIndexOf('/') + 1));
                    if (target.isFile() && target.length() == e.getSize() && target.length() > 0) {
                        continue;
                    }
                    boolean ok = false;
                    for (int attempt = 0; attempt < 40 && !ok; attempt++) {
                        java.io.File tmp = new java.io.File(platDir, target.getName() + ".tmp");
                        try (java.io.InputStream in = zip.getInputStream(e);
                             java.io.OutputStream out = new java.io.FileOutputStream(tmp)) {
                            in.transferTo(out);
                        }
                        try {
                            java.nio.file.Files.move(tmp.toPath(), target.toPath(),
                                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                            ok = true;
                        } catch (Throwable locked) {
                            try {
                                java.nio.file.Files.deleteIfExists(tmp.toPath());
                            } catch (Throwable ignored) {
                            }
                            if (attempt == 39) {
                                LOGGER.error("pre-extract failed for {}: {}", target.getName(), locked.toString());
                            }
                            try {
                                Thread.sleep(150);
                            } catch (InterruptedException ie) {
                                Thread.currentThread().interrupt();
                                break;
                            }
                        }
                    }
                    if (ok) {
                        copied++;
                    } else {
                        failed++;
                    }
                }
            }
            }
            if (copied > 0 || failed > 0) {
                LOGGER.info("pre-extracted {} native dll(s), failed {}", copied, failed);
            }
        } catch (Throwable t) {
            LOGGER.error("pre-extract error: {}", t.toString(), t);
        }
    }

    static {
        // 阶段 97：JavaCPP 默认把 ffmpeg 的 dll 解到 ~/.javacpp/cache，被别的进程占用时解压失败
        // （FileNotFoundException ... 另一个程序正在使用此文件）。每个游戏进程用独立的缓存目录，避免多开/旧进程锁文件。
        try {
            java.io.File gameDir = net.minecraft.client.Minecraft.getInstance().gameDirectory;
            // 每个游戏进程一个缓存目录：同一台机器开多个客户端（联机测试的 Bot1/Bot2 共用 run/ 作为 gameDir）时，
            // 共用目录会让两个 JVM 抢同一批 DLL → “另一个程序正在使用此文件” → 原生库加载失败。
            java.io.File dir = new java.io.File(new java.io.File(gameDir, "chronoecho"),
                    "javacpp-cache-" + ProcessHandle.current().pid());
            if (dir.isDirectory() || dir.mkdirs()) {
                System.setProperty("org.bytedeco.javacpp.cachedir", dir.getAbsolutePath());
            }
        } catch (Throwable ignored) {
        }
    }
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
    private volatile int speedPercent = 100;
    private Thread videoThread;
    private Thread audioThread;

    public VideoPlayer(File file, long startMs, int volume, boolean loop) {
        this.file = file;
        this.startMs = Math.max(0, startMs);
        this.volume = Math.max(0, Math.min(100, volume));
        this.loop = loop;
    }

    public VideoPlayer(File file, long startMs, int volume, boolean loop, int speedPercent) {
        this(file, startMs, volume, loop);
        this.speedPercent = Math.max(25, Math.min(400, speedPercent <= 0 ? 100 : speedPercent));
    }

    /** 阶段 97：倍速（百分比）。视频线程按它缩放帧间隔，音频线程按它重采样。 */
    public void setSpeed(int percent) {
        this.speedPercent = Math.max(25, Math.min(400, percent <= 0 ? 100 : percent));
    }

    private static boolean nativesReady;

    /**
     * 阶段 97：JavaCPP 第一次加载 FFmpeg 原生库时会往缓存目录解压 DLL。若视频线程和音频线程同时开始，
     * 两个线程会同时解压同一批 DLL → Windows 报 “另一个程序正在使用此文件，进程无法访问” → 类初始化失败。
     * 这里先在调用线程（客户端主线程）里一次性、串行地把原生库加载完，再启动两个解码线程。
     */
    private static synchronized boolean ensureNatives() {
        if (nativesReady) {
            return true;
        }
        try {
            preExtractNatives();
            // 阶段 97：让 JavaCPP 直接从我们预解压好的目录找库（pathsfirst + java.library.path），
            // 不再由它自己去解压/重写 DLL（那一步会被杀软/Windows 占用而失败）。
            String cache = System.getProperty("org.bytedeco.javacpp.cachedir");
            if (cache != null && !cache.isEmpty()) {
                String plat = new java.io.File(cache, "windows-x86_64").getAbsolutePath();
                String oldPath = System.getProperty("java.library.path", "");
                if (!oldPath.contains(plat)) {
                    System.setProperty("java.library.path", plat + java.io.File.pathSeparator + oldPath);
                }
                System.setProperty("org.bytedeco.javacpp.pathsfirst", "true");
            }
            org.bytedeco.javacpp.Loader.load(org.bytedeco.ffmpeg.global.avutil.class);
            org.bytedeco.javacpp.Loader.load(org.bytedeco.ffmpeg.global.avcodec.class);
            org.bytedeco.javacpp.Loader.load(org.bytedeco.ffmpeg.global.avformat.class);
            org.bytedeco.javacpp.Loader.load(org.bytedeco.ffmpeg.global.swscale.class);
            org.bytedeco.javacpp.Loader.load(org.bytedeco.ffmpeg.global.swresample.class);
            org.bytedeco.ffmpeg.global.avutil.avutil_version();
            nativesReady = true;
            LOGGER.info("native libs loaded (cache={})", System.getProperty("org.bytedeco.javacpp.cachedir"));
            return true;
        } catch (Throwable t) {
            LOGGER.error("native init failed: {}", t.toString(), t);
            return false;
        }
    }

    /** 阶段 97：游戏加载/进世界时在后台预热 FFmpeg 原生库（由 ClientForgeEvents 调用），第一次播放就不用现加载了。 */
    public static void warmup() {
        ensureNatives();
    }

    private volatile long durationMs;

    /** 片长（毫秒）；0 = 未知。 */
    public long durationMs() {
        return durationMs;
    }

    public VideoPlayer start() {
        if (!ensureNatives()) {
            finished = true;
            return this;
        }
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
        return new VideoPlayer(file, ms, volume, loop, speedPercent).start();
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
            long durationUs = 0;
            try {
                durationUs = g.getLengthInTime();
            } catch (Throwable ignored) {
            }
            durationMs = durationUs / 1000L;
            long seekMs = startMs;
            if (durationUs > 0 && seekMs * 1000L >= durationUs) {
                // 阶段 97：服务器记的播放位置可能已经超过视频长度（比如上一局游戏就在放、或者播完后再次点播放）——
                // 直接 seek 到结尾会一帧都解不出来，表现为“点了播放墙上什么都没有”。从 0 重新开始。
                LOGGER.info("playhead {}ms >= duration {}ms, restart from 0", startMs, durationUs / 1000L);
                seekMs = 0;
            }
            long startUs = seekMs * 1000L;
            g.setTimestamp(startUs);
            LOGGER.info("decode start: {} {}x{} -> {}x{} fps={} at={}ms", file.getName(), ow, oh, tw, th, fps, seekMs);
            long startNanos = System.nanoTime();
            long frameNs = (long) (1_000_000_000L / fps);
            long nextDue = startNanos;
            byte[] row = new byte[tw * 4];
            // 阶段 97：帧缓冲改成双缓冲复用（原来每帧 allocateDirect 一个 300KB 的缓冲，15fps 下每秒产生 4.6MB 直接内存，
            // 内存回收与驱动读取之间存在竞争风险——客户端崩溃日志正是 nvoglv64.dll 在 glTexImage2D 里访问越界）。
            // 阶段 97：这里不用 ByteBuffer.allocateDirect——它的内存由 Cleaner 在 GC 时自动释放，
            // 而 LWJGL 是把地址交给驱动、异步/跨 JNI 读取；开界面（暂停/背包）时恰好触发 GC → 内存被还回系统 →
            // 驱动读已释放的内存 → EXCEPTION_ACCESS_VIOLATION（hs_err: nvoglx64 读缓冲区起始页的下一页）。
            // 改用 LWJGL 的 memAlloc 自己持有原生内存：Java 对象被 GC 了内存也还在，直到 VideoPlayer 被丢弃。
            long cap = (long) tw * th * 4;
            ByteBuffer buf0 = org.lwjgl.system.MemoryUtil.memAlloc((int) cap).order(ByteOrder.nativeOrder());
            ByteBuffer buf1 = org.lwjgl.system.MemoryUtil.memAlloc((int) cap).order(ByteOrder.nativeOrder());
            ByteBuffer[] bufPool = new ByteBuffer[] { buf0, buf1 };
            int bufIndex = 0;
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
                ByteBuffer packed = bufPool[bufIndex];
                packed.clear();
                for (int y = 0; y < th; y++) {
                    src.position(y * stride);
                    src.get(row);
                    packed.put(row);
                }
                packed.flip();
                latest = packed;
                seq.incrementAndGet();
                bufIndex = 1 - bufIndex;
                playheadMs = f.timestamp / 1000.0;
                // 按时间戳节流（以源时间戳为准，避免解码快慢影响画面节奏）。
                long due = startNanos + (long) ((f.timestamp - startUs) * 1000.0 / (Math.max(25, Math.min(400, speedPercent)) / 100.0));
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
            LOGGER.error("decode error: {}", t.toString(), t);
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
                LOGGER.info("audio: no audio track in {}", file.getName());
                return;
            }
            // 阶段 97：和视频线程一样——服务器记的播放位置可能超过片长，直接 seek 到结尾就一个采样都读不到 → 没声音。
            long audioDurUs = 0;
            try {
                audioDurUs = g.getLengthInTime();
            } catch (Throwable ignored) {
            }
            long audioSeekMs = Math.max(0, startMs);
            if (audioDurUs > 0 && audioSeekMs * 1000L >= audioDurUs) {
                audioSeekMs = 0;
            }
            g.setTimestamp(audioSeekMs * 1000L);
            LOGGER.info("audio start: {} {}ch {}Hz len={}s at={}ms vol={}", file.getName(), g.getAudioChannels(),
                    g.getSampleRate(), audioDurUs / 1_000_000L, audioSeekMs, volume);
            AudioFormat format = new AudioFormat(44100f, 16, 2, true, false);
            line = AudioSystem.getSourceDataLine(format);
            line.open(format, 44100 * 4);
            line.start();
            LOGGER.info("audio line opened: {} Hz, 16 bit, 2 ch", format.getSampleRate());
            byte[] bytes = new byte[8192];
            short[] carry = new short[0];
            double srcPos = 0.0;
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
                        carry = new short[0];
                        srcPos = 0.0;
                        continue;
                    }
                    break;
                }
                if (f.samples == null || f.samples.length == 0 || !(f.samples[0] instanceof ShortBuffer sb)) {
                    continue;
                }
                short[] src = new short[sb.remaining()];
                sb.get(src);
                if (src.length == 0) {
                    continue;
                }
                // 阶段 97：倍速时对 PCM 做线性重采样（0.75 放慢、1.25 加快；音调跟着变，像磁带变速）。
                short[] all = new short[carry.length + src.length];
                System.arraycopy(carry, 0, all, 0, carry.length);
                System.arraycopy(src, 0, all, carry.length, src.length);
                int frames = all.length / 2;
                int sp = Math.max(25, Math.min(400, speedPercent));
                double step = sp / 100.0;
                short[] out = new short[(int) (frames / step) * 2 + 4];
                int outN = 0;
                double p = srcPos;
                while (p + 1.0 < frames) {
                    int i = (int) p;
                    double frac = p - i;
                    for (int ch = 0; ch < 2; ch++) {
                        int a = all[i * 2 + ch];
                        int b = all[(i + 1) * 2 + ch];
                        int v = (int) Math.round(a + (b - a) * frac);
                        int vol = volume;
                        if (vol != 100) {
                            v = (int) (v * (vol / 100.0f));
                        }
                        out[outN++] = (short) v;
                    }
                    p += step;
                }
                int keepFrom = (int) p;
                if (keepFrom < 0) {
                    keepFrom = 0;
                }
                if (keepFrom >= frames) {
                    carry = new short[0];
                    srcPos = 0.0;
                } else {
                    carry = java.util.Arrays.copyOfRange(all, keepFrom * 2, frames * 2);
                    srcPos = p - keepFrom;
                }
                int written = 0;
                while (written < outN && running) {
                    int n = Math.min(outN - written, bytes.length / 2);
                    for (int i = 0; i < n; i++) {
                        int v = out[written + i];
                        bytes[i * 2] = (byte) (v & 0xFF);
                        bytes[i * 2 + 1] = (byte) ((v >> 8) & 0xFF);
                    }
                    line.write(bytes, 0, n * 2);
                    written += n;
                }
            }
        } catch (Throwable t) {
            LOGGER.error("audio error: {}", t.toString(), t);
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
