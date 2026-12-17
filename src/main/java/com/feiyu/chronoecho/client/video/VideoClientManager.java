package com.feiyu.chronoecho.client.video;

import com.feiyu.chronoecho.ChronoEchoMod;
import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.VideoActionPacket;
import com.feiyu.chronoecho.network.packet.VideoFileRequestPacket;
import com.feiyu.chronoecho.network.packet.VideoFileUploadChunkPacket;
import com.feiyu.chronoecho.network.packet.VideoSettingsPacket;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * 阶段 95：视频播放（客户端）——按服务端广播的 VideoSettingsPacket 在本地解码，并在“播放范围（墙）”上画出来。
 */
@Mod.EventBusSubscriber(modid = ChronoEchoMod.MODID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class VideoClientManager {
    public static final class State {
        public BlockPos pos;
        public String name = "";
        public boolean playing;
        public int volume = 80;
        public boolean loop;
        public int speed = 100;
        public int wallCx;
        public int wallCy;
        public int wallCz;
        public int wallW;
        public int wallH;
        public int wallFacing;
        /** 收到包那一刻的本地时间与播放位置（用本地时钟推进，避免服务器/客户端时钟差）。 */
        public long baseClockMs;
        public long basePlayheadMs;
        VideoPlayer player;
        int texId = -1;
        int texW;
        int texH;
        long uploadedSeq = -1;
        /** 暂停状态下先解一帧当封面（只解一帧就停）。 */
        boolean preview;
        long previewStartMs;
        int drawnFrames;
        int drawErrorLogged;
        /** 阶段 97：自然播完后已经给服务器发过 PAUSE（避免重复发）。 */
        boolean endPauseSent;
        /** 阶段 97（final59）：随游戏暂停（ESC/背包）时把本地播放器停掉，记住暂停时的位置；恢复时从这儿接着播。 */
        boolean pausedByGame;
        long resumeAtMs;
        /** 阶段 97（final64）：片长只上报一次；以及“位置超过片长、已经让服务器重开”只发一次。 */
        boolean durationSent;
        boolean clampSent;
        /** 阶段 97（final65）：距离衰减后的实际输出音量（缓存，避免每 tick 重设）。 */
        int effectiveVolume = -1;
        /** 阶段 97（final67）：自然播完后墙面已经清成黑屏（只清一次）。 */
        boolean endBlackShown;
    }

    /** 给界面的调试状态（解码帧数 / 纹理 / 错误）。 */
    public static String debugStatus(BlockPos pos) {
        State s = pos == null ? null : STATES.get(pos.asLong());
        if (s == null) {
            return "-";
        }
        long seq = s.player == null ? 0 : s.player.seq();
        return "frames=" + seq + " tex=" + (s.texId >= 0 ? s.texW + "x" + s.texH : "none") + " drawn=" + s.drawnFrames
                + " err=" + s.drawErrorLogged;
    }

    /** 阶段 96：删文件前先停掉正在解码这个文件的播放器，释放文件句柄。 */
    public static void stopForFile(String name) {
        if (name == null) {
            return;
        }
        for (State s : STATES.values()) {
            if (name.equals(s.name)) {
                stopPlayer(s);
            }
        }
    }

    private static final Map<Long, State> STATES = new HashMap<>();
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    private VideoClientManager() {
    }

    public static File videosDir() {
        return new File(new File(Minecraft.getInstance().gameDirectory, "chronoecho"), "videos");
    }

    /** 只允许视频目录里的简单文件名。 */
    public static File resolve(String name) {
        String safe = com.feiyu.chronoecho.server.VideoActions.sanitize(name);
        if (safe.isEmpty()) {
            return null;
        }
        File dir = videosDir();
        File file = new File(dir, safe);
        try {
            if (!file.getCanonicalPath().startsWith(dir.getCanonicalPath())) {
                return null;
            }
        } catch (Exception ignored) {
            return null;
        }
        return file;
    }

    public static State get(BlockPos pos) {
        return pos == null ? null : STATES.get(pos.asLong());
    }

    public static boolean hasWall(State state) {
        return state != null && state.wallW > 0 && state.wallH > 0 && !state.name.isEmpty();
    }

    public static void onSettings(VideoSettingsPacket p) {
        State s = STATES.computeIfAbsent(p.pos.asLong(), k -> {
            State st = new State();
            st.pos = p.pos;
            return st;
        });
        boolean changedFile = !s.name.equals(p.name);
        if (changedFile) {
            s.durationSent = false;
            s.clampSent = false;
        }
        boolean wasPlaying = s.playing;
        double oldExpected = expected(s);
        s.name = p.name;
        s.playing = p.playing;
        s.volume = p.volume;
        s.loop = p.loop;
        s.speed = p.speed <= 0 ? 100 : Math.max(25, Math.min(400, p.speed));
        if (p.playing) {
            s.endBlackShown = false;
        }
        s.wallCx = p.wallCx;
        s.wallCy = p.wallCy;
        s.wallCz = p.wallCz;
        s.wallW = p.wallW;
        s.wallH = p.wallH;
        s.wallFacing = p.wallFacing;
        long now = System.currentTimeMillis();
        // 阶段 97：只改了音量/循环/倍速的包（播放状态、文件没变、播放位置也基本一致）不要重置本地计时基准，
        // 否则一次音量调整会让时钟突然跳一下（看起来像视频被拉回/跳走）。
        boolean keepClock = !changedFile && wasPlaying == p.playing
                && Math.abs(oldExpected - Math.max(0, p.playheadMs)) < 3000;
        if (!keepClock) {
            s.baseClockMs = now;
            s.basePlayheadMs = Math.max(0, p.playheadMs);
        } else {
            s.baseClockMs = now;
            s.basePlayheadMs = (long) oldExpected;
        }
        LOGGER.info("video settings: pos={} name={} playing={} wall={}x{} facing={} center={},{},{} at={}ms keepClock={}",
                p.pos, p.name, p.playing, p.wallW, p.wallH, p.wallFacing, p.wallCx, p.wallCy, p.wallCz, p.playheadMs, keepClock);
        if (p.name.isEmpty()) {
            stopPlayer(s);
            return;
        }
        // 阶段 98：本地没有这个视频文件 → 向服务器请求（服务器有 chronoecho/videos/ 里的同名文件时会分块发过来）。
        {
            File f = resolve(p.name);
            if (f == null || !f.isFile()) {
                requestFile(p.name);
            }
        }
        if (p.playing) {
            if (changedFile) {
                stopPlayer(s);
                File file = resolve(p.name);
                LOGGER.info("video start: file={} exists={} at={}ms", file, file != null && file.isFile(), s.basePlayheadMs);
                if (file != null && file.isFile()) {
                    s.player = new VideoPlayer(file, s.basePlayheadMs, p.volume, p.loop, s.speed).start();
                }
            } else if (s.player == null) {
                // 阶段 97（final63）：只改了音量/倍速/循环这类包，绝不动播放器——
                // 本地因为“游戏暂停”而停掉的（pausedByGame）就让它停着，等恢复时 tick 从 resumeAtMs 接着播。
                if (!s.pausedByGame) {
                    File file = resolve(p.name);
                    LOGGER.info("video start: file={} exists={} at={}ms", file, file != null && file.isFile(), s.basePlayheadMs);
                    if (file != null && file.isFile()) {
                        s.player = new VideoPlayer(file, s.basePlayheadMs, p.volume, p.loop, s.speed).start();
                    }
                }
            } else {
                // 直接改在正在播的播放器上（音量/倍速/循环），不重开、不 seek。
                s.effectiveVolume = effectiveVolume(s);
                s.player.setVolume(s.effectiveVolume);
                s.player.setSpeed(s.speed);
                if (!keepClock && Math.abs(s.player.playheadMs() - expected(s)) > 1500) {
                    s.player = s.player.seek((long) expected(s));
                }
            }
        } else {
            // 暂停/只改了范围：停掉解码线程，保留最后一帧画面；若还没有画面（比如刚进游戏/重连），先解一帧当封面。
            boolean hadFrame = s.texId >= 0 && s.uploadedSeq >= 0;
            stopPlayer(s);
            if (!hadFrame && !s.name.isEmpty()) {
                File file = resolve(s.name);
                if (file != null && file.isFile()) {
                    s.preview = true;
                    s.previewStartMs = System.currentTimeMillis();
                    s.player = new VideoPlayer(file, s.basePlayheadMs, 0, false).start();
                }
            }
        }
    }

    /** 阶段 97（final65）：离画面越远声音越小——画面（墙中心，未设墙时用投影仪位置）4 格内为满音量，
     *  线性衰减到 32 格完全听不见。 */
    private static int effectiveVolume(State s) {
        Minecraft mc = Minecraft.getInstance();
        double factor = 1.0;
        if (mc.player != null) {
            double cx = s.wallW > 0 ? s.wallCx + 0.5 : s.pos.getX() + 0.5;
            double cy = s.wallH > 0 ? s.wallCy + 0.5 : s.pos.getY() + 0.5;
            double cz = s.wallW > 0 ? s.wallCz + 0.5 : s.pos.getZ() + 0.5;
            double dist = Math.sqrt(mc.player.distanceToSqr(cx, cy, cz));
            double near = 4.0;
            double far = 32.0;
            if (dist >= far) {
                factor = 0.0;
            } else if (dist > near) {
                factor = (far - dist) / (far - near);
            }
        }
        return (int) Math.round(Math.max(0, Math.min(100, s.volume)) * factor);
    }

    /** 阶段 98：服务器传文件的接收缓存与“最近请求时间”（避免刷屏）。 */
    private static final Map<String, byte[]> DOWNLOAD_BUF = new HashMap<>();
    private static final Map<String, Integer> DOWNLOAD_GOT = new HashMap<>();
    private static final Map<String, Long> REQUESTED_AT = new HashMap<>();
    private static final java.util.Set<String> UPLOADING = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static void requestFile(String name) {
        if (name == null || name.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = REQUESTED_AT.get(name);
        if (last != null && now - last < 5000) {
            return;
        }
        REQUESTED_AT.put(name, now);
        NetworkHandler.sendToServer(new VideoFileRequestPacket(name));
    }

    /** 阶段 98：收到服务器发来的视频文件分块；拼完整后写进本地 videos 目录并重试播放。 */
    public static void onFileChunk(String name, int total, int offset, byte[] data) {
        if (name == null || name.isEmpty() || total <= 0 || offset < 0 || data == null) {
            return;
        }
        byte[] doneBuf = null;
        synchronized (DOWNLOAD_BUF) {
            byte[] buf = DOWNLOAD_BUF.get(name);
            if (buf == null || buf.length != total) {
                buf = new byte[total];
                DOWNLOAD_BUF.put(name, buf);
                DOWNLOAD_GOT.put(name, 0);
            }
            if (offset + data.length <= total) {
                System.arraycopy(data, 0, buf, offset, data.length);
            }
            int got = DOWNLOAD_GOT.getOrDefault(name, 0) + data.length;
            DOWNLOAD_GOT.put(name, got);
            if (got >= total) {
                doneBuf = buf;
                DOWNLOAD_BUF.remove(name);
                DOWNLOAD_GOT.remove(name);
            }
        }
        if (doneBuf == null) {
            return;
        }
        File dir = videosDir();
        dir.mkdirs();
        File target = new File(dir, name);
        File tmp = new File(dir, name + ".part");
        try {
            java.nio.file.Files.write(tmp.toPath(), doneBuf);
            java.nio.file.Files.move(tmp.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Throwable e) {
            LOGGER.error("video file save failed: {} ({})", name, e.toString());
            return;
        }
        LOGGER.info("video file received from server: {} ({} bytes)", name, total);
        REQUESTED_AT.remove(name);
        retryForFile(name);
    }

    /** 阶段 98：服务器没有这个视频文件，请有文件的玩家上传（1MB 一块，后台线程）。 */
    public static void onUploadRequest(String name) {
        if (name == null || name.isEmpty()) {
            return;
        }
        File file = resolve(name);
        if (file == null || !file.isFile() || !UPLOADING.add(name)) {
            return;
        }
        Thread thread = new Thread(() -> {
            try {
                byte[] all = java.nio.file.Files.readAllBytes(file.toPath());
                int chunk = 1048576;
                for (int off = 0; off < all.length; off += chunk) {
                    int len = Math.min(chunk, all.length - off);
                    byte[] part = java.util.Arrays.copyOfRange(all, off, off + len);
                    NetworkHandler.sendToServer(new VideoFileUploadChunkPacket(name, all.length, off, part));
                }
                LOGGER.info("video file uploaded to server: {} ({} bytes)", name, all.length);
            } catch (Throwable e) {
                LOGGER.error("video file upload failed: {} ({})", name, e.toString());
            } finally {
                UPLOADING.remove(name);
            }
        }, "chronoecho-video-upload");
        thread.setDaemon(true);
        thread.start();
    }

    /** 阶段 98：服务器说文件有了——本地没有的话就立刻去要。 */
    public static void onFileAvailable(String name) {
        if (name == null || name.isEmpty()) {
            return;
        }
        File file = resolve(name);
        if (file == null || !file.isFile()) {
            REQUESTED_AT.remove(name);
            requestFile(name);
        }
    }

    /** 阶段 98：文件从服务器下载完 → 之前因缺文件没播起来的投影仪重新开始播放。 */
    public static void retryForFile(String name) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        for (State s : STATES.values()) {
            if (!s.name.equals(name) || s.player != null || s.pausedByGame) {
                continue;
            }
            File file = resolve(s.name);
            if (file == null || !file.isFile()) {
                continue;
            }
            if (s.playing) {
                long at = (long) Math.max(0, expected(s));
                s.baseClockMs = System.currentTimeMillis();
                s.basePlayheadMs = at;
                s.endPauseSent = false;
                s.player = new VideoPlayer(file, at, s.volume, s.loop, s.speed).start();
            } else {
                boolean hadFrame = s.texId >= 0 && s.uploadedSeq >= 0;
                if (!hadFrame) {
                    s.preview = true;
                    s.previewStartMs = System.currentTimeMillis();
                    s.player = new VideoPlayer(file, (long) Math.max(0, expected(s)), 0, false, s.speed).start();
                }
            }
        }
    }

    private static double expected(State s) {
        return s.basePlayheadMs + Math.max(0, System.currentTimeMillis() - s.baseClockMs) * (s.speed / 100.0);
    }

    private static void stopPlayer(State s) {
        if (s.player != null) {
            s.player.stop();
            s.player = null;
        }
    }

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        // 阶段 97（final59）：单机暂停（ESC/背包，日志里的 "Saving and pausing game..."）时把视频也一起暂停：
        // 停掉本地解码器与音频（否则暂停时声音还在响），记住暂停位置；游戏恢复后从暂停处接着播。
        if (mc.isPaused()) {
            for (State s : STATES.values()) {
                if (!s.preview && s.player != null) {
                    s.resumeAtMs = Math.max(0L, (long) s.player.playheadMs());
                    s.player.stop();
                    s.player = null;
                    s.pausedByGame = true;
                }
            }
            return;
        }
        for (State s : STATES.values()) {
            if (s.pausedByGame) {
                s.pausedByGame = false;
                if (s.playing) {
                    File file = resolve(s.name);
                    if (file != null && file.isFile()) {
                        s.baseClockMs = System.currentTimeMillis();
                        s.basePlayheadMs = s.resumeAtMs;
                        s.endPauseSent = false;
                        s.player = new VideoPlayer(file, s.resumeAtMs, s.volume, s.loop, s.speed).start();
                    }
                }
            }
        }
        for (State s : STATES.values()) {
            // 阶段 97（final64）：把解码出来的片长告诉服务器（服务器据此夹住播放位置、判断“播完了”）。
            if (s.player != null) {
                long dur = s.player.durationMs();
                if (dur > 0 && !s.durationSent) {
                    s.durationSent = true;
                    NetworkHandler.sendToServer(new VideoActionPacket(s.pos, VideoActionPacket.DURATION, Long.toString(dur)));
                }
            }
            if (s.preview && s.player != null) {
                if (s.player.seq() > 0 && System.currentTimeMillis() - s.previewStartMs > 350) {
                    s.player.stop();
                    s.player = null;
                    s.preview = false;
                }
                continue;
            }
            if (!s.playing || s.player == null) {
                continue;
            }
            // 阶段 97（final65）：每 tick 按玩家与墙的距离更新实际音量（走近变大、走远变小、超过 32 格无声）。
            int eff = effectiveVolume(s);
            if (eff != s.effectiveVolume) {
                s.effectiveVolume = eff;
                s.player.setVolume(eff);
            }
            if (!s.loop && !s.endPauseSent && s.player.isFinished() && s.player.seq() > 0) {
                // 阶段 97：视频自然播完 → 告诉服务器暂停（停在结尾），否则服务器还当它在播、播放位置越走越远。
                s.endPauseSent = true;
                NetworkHandler.sendToServer(new VideoActionPacket(s.pos, VideoActionPacket.PAUSE, s.name));
            }
            double want = expected(s);
            // 阶段 97：服务器记的播放位置可能早已超过片长（上一局游戏就在放/播完后又点播放）。
            // 解码器会从 0 重新开始，本地时钟也必须一起归零，否则这里的“漂移校正”会每 tick 都 seek 一次 → 画面定住不动。
            double dur = s.player.durationMs();
            if (dur > 0 && want > dur + 2500 && !s.player.isFinished()) {
                s.baseClockMs = System.currentTimeMillis();
                s.basePlayheadMs = 0;
                want = 0;
                // 让服务器也重开（服务器把播放位置夹到片长；PLAY 看到“位置 >= 片长”就不再续播，而是从 0 开始），
                // 否则服务器一直带着一个超过片长的位置广播，之后每次音量/倍速操作都会让客户端又跳回开头。
                if (!s.clampSent) {
                    s.clampSent = true;
                    NetworkHandler.sendToServer(new VideoActionPacket(s.pos, VideoActionPacket.PLAY, s.name));
                }
            }
            double have = s.player.playheadMs();
            // 源视频自然播完（循环时 player 自己会回到 0）；这里只处理漂移（暂停恢复、丢帧）。
            if (Math.abs(have - want) > 2500 && have > 0) {
                s.player = s.player.seek((long) want);
            }
        }
    }

    public static void clearAll() {
        for (State s : STATES.values()) {
            stopPlayer(s);
            s.preview = false;
            if (s.texId >= 0) {
                try {
                    GlStateManager._deleteTexture(s.texId);
                } catch (Throwable ignored) {
                }
                s.texId = -1;
            }
        }
        STATES.clear();
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || STATES.isEmpty()) {
            return;
        }
        // 阶段 97（final60）：暂停时“只画不上传”——四次崩溃都发生在 glTexSubImage2D 这个纹理上传调用里；
        // 暂停时视频也已经跟着游戏一起暂停（final59），不会再有新帧要上传。所以暂停时只把已有纹理画到墙上
        // （显示暂停那一刻的画面），避免走上传那条会崩的路径。如果连“只画”都崩，再退回“暂停时不画”。
        boolean gamePaused = mc.isPaused();
        Vec3 camera = event.getCamera().getPosition();
        for (State s : STATES.values()) {
            if (!hasWall(s)) {
                continue;
            }
            // 上传最新一帧到 GL 纹理（游戏暂停时不传：视频已暂停，没有新帧；上传是驱动崩溃的那一步）。
            if (!gamePaused && s.player != null) {
                long seq = s.player.seq();
                if (!s.loop && s.player.isFinished() && s.texId >= 0 && s.texW > 0 && s.texH > 0 && !s.endBlackShown) {
                    // 阶段 97（final67/68）：播完后不保留最后一帧（会“吃掉”最后的画面）——把墙面清成黑屏。
                    // 注意：必须用“直接/原生内存”的 IntBuffer；IntBuffer.wrap(int[]) 是堆内数组，LWJGL 传进驱动
                    // 的地址是 0，驱动读 0x10 → EXCEPTION_ACCESS_VIOLATION（final67 的崩溃就是这么来的）。
                    s.endBlackShown = true;
                    long bytes = (long) s.texW * s.texH * 4;
                    ByteBuffer zb = org.lwjgl.system.MemoryUtil.memAlloc((int) bytes);
                    org.lwjgl.system.MemoryUtil.memSet(org.lwjgl.system.MemoryUtil.memAddress(zb), 0, bytes);
                    try {
                        GlStateManager._bindTexture(s.texId);
                        org.lwjgl.opengl.GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, s.texW, s.texH, GL11.GL_RGBA,
                                GL11.GL_UNSIGNED_BYTE, zb.order(ByteOrder.nativeOrder()).asIntBuffer());
                    } finally {
                        org.lwjgl.system.MemoryUtil.memFree(zb);
                    }
                    s.uploadedSeq = seq;
                    LOGGER.info("video ended: wall cleared to black");
                }
                ByteBuffer frame = s.player.latestFrame();
                if (frame != null && seq != s.uploadedSeq) {
                    int w = s.player.frameWidth();
                    int h = s.player.frameHeight();
                    if (w > 0 && h > 0) {
                        try {
                            if (s.texId < 0) {
                                s.texId = GlStateManager._genTexture();
                            }
                            GlStateManager._bindTexture(s.texId);
                            // 阶段 97：只在尺寸变化时重新分配纹理存储；之后每帧用 glTexSubImage2D 覆盖同一个纹理，
                            // 避免每帧 glTexImage2D 重新分配 + 驱动访问越界（崩溃日志：nvoglv64.dll glTexImage2D）。
                            if (s.texW != w || s.texH != h) {
                                GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                                GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                                GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_CLAMP);
                                GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_CLAMP);
                                GlStateManager._texImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0, GL11.GL_RGBA,
                                        GL11.GL_UNSIGNED_BYTE, (IntBuffer) null);
                                s.texW = w;
                                s.texH = h;
                            }
                            frame.rewind();
                            IntBuffer ints = frame.order(ByteOrder.nativeOrder()).asIntBuffer();
                            if (ints.remaining() < w * h) {
                                LOGGER.error("frame buffer too small: {}x{} but {} ints", w, h, ints.remaining());
                                s.uploadedSeq = seq;
                                continue;
                            }
                            try {
                                org.lwjgl.opengl.GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, w, h, GL11.GL_RGBA,
                                        GL11.GL_UNSIGNED_BYTE, ints);
                            } finally {
                                // 阶段 97：崩溃根因——LWJGL 在进入 JNI 前把 IntBuffer 的地址算好，
                                // JIT 之后就可以认为这个 Java 对象“已死”；如果这时 GC 跑了一次（开界面/暂停时 GC 压力大），
                                // 直接缓冲区的 Cleaner 会把内存还给系统，驱动再去读就是访问越界（hs_err: nvoglv64.dll
                                // glTexSubImage2D/glTexImage2D 读 0x…e000 页边界 → ACCESS_VIOLATION）。
                                // reachabilityFence 保证缓冲区在 JNI 调用结束前一直可达、不被回收。
                                java.lang.ref.Reference.reachabilityFence(ints);
                                java.lang.ref.Reference.reachabilityFence(frame);
                            }
                            s.uploadedSeq = seq;
                            if (seq <= 2 || seq % 120 == 0) {
                                LOGGER.info("frame uploaded: {}x{} seq={} tex={}", w, h, seq, s.texId);
                            }
                        } catch (Throwable t) {
                            LOGGER.error("frame upload failed: {}", t.toString(), t);
                            s.uploadedSeq = seq;
                        }
                    }
                }
            }
            if (s.texId < 0) {
                continue;
            }
            try {
                drawWall(event, s, camera);
                if (s.drawnFrames++ == 0) {
                    LOGGER.info("wall drawn: pos={} tex={} {}x{} center={},{},{} facing={}",
                            s.pos, s.texId, s.texW, s.texH, s.wallCx, s.wallCy, s.wallCz, s.wallFacing);
                }
            } catch (Throwable t) {
                if (s.drawErrorLogged++ == 0) {
                    LOGGER.error("wall draw failed: {}", t.toString(), t);
                }
            }
        }
    }

    private static void drawWall(RenderLevelStageEvent event, State s, Vec3 camera) {
        double cx = s.wallCx + 0.5;
        double cy = s.wallCy + 0.5;
        double cz = s.wallCz + 0.5;
        double hw = s.wallW / 2.0;
        double hh = s.wallH / 2.0;
        double rx;
        double rz;
        double nx;
        double nz;
        // 阶段 97：视频墙贴在中心方块的那一面（方块表面）。
        switch (s.wallFacing & 3) {
            case 0 -> { // 面向 +Z（南）：方块南面
                rx = 1; rz = 0; nx = 0; nz = 1; cx = s.wallCx + 0.5; cz = s.wallCz + 1.0;
            }
            case 1 -> { // 面向 -Z（北）：方块北面
                rx = -1; rz = 0; nx = 0; nz = -1; cx = s.wallCx + 0.5; cz = s.wallCz + 0.0;
            }
            case 2 -> { // 面向 +X（东）：方块东面
                rx = 0; rz = -1; nx = 1; nz = 0; cx = s.wallCx + 1.0; cz = s.wallCz + 0.5;
            }
            default -> { // 面向 -X（西）：方块西面
                rx = 0; rz = 1; nx = -1; nz = 0; cx = s.wallCx + 0.0; cz = s.wallCz + 0.5;
            }
        }
        // 往面向的一侧偏 0.02 格，避免和正好在同一平面的方块重叠闪烁。
        cx += nx * 0.02;
        cz += nz * 0.02;
        double[] px = {cx - rx * hw, cx + rx * hw, cx + rx * hw, cx - rx * hw};
        double[] py = {cy - hh, cy - hh, cy + hh, cy + hh};
        double[] pz = {cz - rz * hw, cz + rz * hw, cz + rz * hw, cz - rz * hw};
        float[] u = {0f, 1f, 1f, 0f};
        float[] v = {1f, 1f, 0f, 0f};
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderTexture(0, s.texId);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        BufferBuilder builder = Tesselator.getInstance().getBuilder();
        builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        Matrix4f matrix = event.getPoseStack().last().pose();
        for (int i = 0; i < 4; i++) {
            builder.vertex(matrix, (float) (px[i] - camera.x), (float) (py[i] - camera.y),
                    (float) (pz[i] - camera.z)).uv(u[i], v[i]).endVertex();
        }
        BufferUploader.drawWithShader(builder.end());
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }
}
