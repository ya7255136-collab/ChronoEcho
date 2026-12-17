package com.feiyu.chronoecho.client.video;

import com.feiyu.chronoecho.ChronoEchoMod;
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
        s.name = p.name;
        s.playing = p.playing;
        s.volume = p.volume;
        s.loop = p.loop;
        s.wallCx = p.wallCx;
        s.wallCy = p.wallCy;
        s.wallCz = p.wallCz;
        s.wallW = p.wallW;
        s.wallH = p.wallH;
        s.wallFacing = p.wallFacing;
        long now = System.currentTimeMillis();
        s.baseClockMs = now;
        s.basePlayheadMs = Math.max(0, p.playheadMs);
        LOGGER.info("video settings: pos={} name={} playing={} wall={}x{} facing={} center={},{},{}",
                p.pos, p.name, p.playing, p.wallW, p.wallH, p.wallFacing, p.wallCx, p.wallCy, p.wallCz);
        if (p.name.isEmpty()) {
            stopPlayer(s);
            return;
        }
        if (p.playing) {
            if (changedFile || s.player == null) {
                stopPlayer(s);
                File file = resolve(p.name);
                LOGGER.info("video start: file={} exists={} at={}ms", file, file != null && file.isFile(), s.basePlayheadMs);
                if (file != null && file.isFile()) {
                    s.player = new VideoPlayer(file, s.basePlayheadMs, p.volume, p.loop).start();
                }
            } else {
                s.player.setVolume(p.volume);
                if (Math.abs(s.player.playheadMs() - expected(s)) > 1500) {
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

    private static double expected(State s) {
        return s.basePlayheadMs + Math.max(0, System.currentTimeMillis() - s.baseClockMs);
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
        for (State s : STATES.values()) {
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
            double want = expected(s);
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
        Vec3 camera = event.getCamera().getPosition();
        for (State s : STATES.values()) {
            if (!hasWall(s)) {
                continue;
            }
            // 上传最新一帧到 GL 纹理。
            if (s.player != null) {
                long seq = s.player.seq();
                ByteBuffer frame = s.player.latestFrame();
                if (frame != null && seq != s.uploadedSeq) {
                    int w = s.player.frameWidth();
                    int h = s.player.frameHeight();
                    if (w > 0 && h > 0) {
                        if (s.texId < 0) {
                            s.texId = GlStateManager._genTexture();
                        }
                        GlStateManager._bindTexture(s.texId);
                        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_CLAMP);
                        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_CLAMP);
                        frame.rewind();
                        IntBuffer ints = frame.order(ByteOrder.nativeOrder()).asIntBuffer();
                        GlStateManager._texImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0, GL11.GL_RGBA,
                                GL11.GL_UNSIGNED_BYTE, ints);
                        s.uploadedSeq = seq;
                        s.texW = w;
                        s.texH = h;
                        if (seq <= 2 || seq % 120 == 0) {
                            LOGGER.info("video frame uploaded: {}x{} seq={} tex={}", w, h, seq, s.texId);
                        }
                    }
                }
            }
            if (s.texId < 0) {
                continue;
            }
            drawWall(event, s, camera);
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
