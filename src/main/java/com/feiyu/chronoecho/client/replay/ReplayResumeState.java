package com.feiyu.chronoecho.client.replay;

import com.feiyu.chronoecho.client.screen.ReplayScreen;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * 客户端重连续传（阶段 38）：
 * - 断开连接时（ClientPlayerNetworkEvent.LoggingOut）如果回放仍处于活动状态，保存区域的回放位置、镜头状态与追踪目标；
 * - 重新登录同一服务器（或同一单人世界）时（LoggingIn）自动重新请求该区域历史，恢复 playhead/镜头/追踪并重开回放界面；
 * - 快照同时写入 {@code <gameDir>/config/chronoecho-resume.json}，客户端重启后仍可续传（阶段 41）；
 *   键为“服务器地址（单人世界为 singleplayer）+ 区域 id”；明确退出/停止回放/重新发起其它历史请求会删除该文件；
 * - 明确退出回放/收到停止回放/重新发起其它历史请求时会清空保存与待恢复状态（见 ReplayClientController.clear）。
 */
public final class ReplayResumeState {
    private static final class Snapshot {
        long regionId;
        String server = "";
        double playhead;
        ReplayCameraController.Mode mode = ReplayCameraController.Mode.FREE;
        double x;
        double y;
        double z;
        float yaw;
        float pitch;
        UUID tracked;
        boolean blocks = true;
        boolean entities = true;
    }

    private static Snapshot saved;
    private static Snapshot pending;
    private static int pendingTicks;
    private static int stableTicks;
    /** 最近一次处于世界中的服务器标识（断线事件触发时 getCurrentServer() 可能已被清空）。 */
    private static String lastServerKey = "singleplayer";
    private static final Logger LOGGER = LogManager.getLogger("ChronoEcho");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private ReplayResumeState() {
    }

    public static String currentServerKey(Minecraft mc) {
        return mc.getCurrentServer() == null ? "singleplayer" : mc.getCurrentServer().ip;
    }

    public static String lastServerKey() {
        return lastServerKey;
    }

    private static Path resumeFile(Minecraft mc) {
        return mc.gameDirectory.toPath().resolve("config").resolve("chronoecho-resume.json");
    }

    private static void writeDisk(Minecraft mc, Snapshot s) {
        try {
            Path file = resumeFile(mc);
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            JsonObject o = new JsonObject();
            o.addProperty("regionId", s.regionId);
            o.addProperty("server", s.server);
            o.addProperty("playhead", s.playhead);
            o.addProperty("mode", s.mode == null ? ReplayCameraController.Mode.FREE.name() : s.mode.name());
            o.addProperty("x", s.x);
            o.addProperty("y", s.y);
            o.addProperty("z", s.z);
            o.addProperty("yaw", s.yaw);
            o.addProperty("pitch", s.pitch);
            if (s.tracked != null) {
                o.addProperty("tracked", s.tracked.toString());
            }
            o.addProperty("blocks", s.blocks);
            o.addProperty("entities", s.entities);
            Files.writeString(file, GSON.toJson(o), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            LOGGER.warn("ChronoEcho: failed to write resume snapshot: {}", ex.toString());
        }
    }

    private static Snapshot readDisk(Minecraft mc) {
        try {
            Path file = resumeFile(mc);
            if (!Files.isRegularFile(file)) {
                return null;
            }
            JsonObject o = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            Snapshot s = new Snapshot();
            s.regionId = o.get("regionId").getAsLong();
            s.server = o.has("server") ? o.get("server").getAsString() : "";
            s.playhead = o.get("playhead").getAsDouble();
            try {
                s.mode = ReplayCameraController.Mode.valueOf(o.get("mode").getAsString());
            } catch (Exception ignored) {
                s.mode = ReplayCameraController.Mode.FREE;
            }
            s.x = o.get("x").getAsDouble();
            s.y = o.get("y").getAsDouble();
            s.z = o.get("z").getAsDouble();
            s.yaw = o.get("yaw").getAsFloat();
            s.pitch = o.get("pitch").getAsFloat();
            s.tracked = o.has("tracked") ? UUID.fromString(o.get("tracked").getAsString()) : null;
            s.blocks = !o.has("blocks") || o.get("blocks").getAsBoolean();
            s.entities = !o.has("entities") || o.get("entities").getAsBoolean();
            return s;
        } catch (Exception ex) {
            LOGGER.warn("ChronoEcho: failed to read resume snapshot: {}", ex.toString());
            return null;
        }
    }

    private static void deleteDisk(Minecraft mc) {
        try {
            Files.deleteIfExists(resumeFile(mc));
        } catch (IOException ignored) {
        }
    }

    /** 每 tick 在仍处于世界/已连接时记录当前服务器标识。 */
    public static void noteTick(Minecraft mc) {
        if (mc.player != null && mc.level != null && mc.getConnection() != null) {
            lastServerKey = currentServerKey(mc);
        }
    }

    /** 断开连接时调用：保存当前回放上下文（若回放活动且已收到元数据）。 */
    public static void save(String serverKey) {
        ReplayClientController c = ReplayClientController.get();
        if (!c.isActive() || !c.isMetaReceived() || c.getRegionId() <= 0L) {
            return;
        }
        ReplayCameraController cam = ReplayCameraController.get();
        Snapshot s = new Snapshot();
        s.regionId = c.getRegionId();
        s.server = serverKey == null ? "" : serverKey;
        s.playhead = c.getPlayhead();
        s.mode = cam.getMode();
        s.x = cam.getX();
        s.y = cam.getY();
        s.z = cam.getZ();
        s.yaw = cam.getYaw();
        s.pitch = cam.getPitch();
        s.tracked = cam.getTracked();
        s.blocks = cam.isBlocksEnabled();
        s.entities = cam.isEntitiesEnabled();
        saved = s;
        writeDisk(Minecraft.getInstance(), s);
    }

    /** 重新登录时调用：若存在与当前服务器匹配的保存状态，则重新请求该区域历史并等待恢复。 */
    public static void beginRestore() {
        Snapshot s = saved;
        saved = null;
        Minecraft mc = Minecraft.getInstance();
        if (s == null) {
            s = readDisk(mc);
        }
        if (s == null) {
            LOGGER.info("resume: nothing to restore");
            return;
        }
        if (!currentServerKey(mc).equals(s.server)) {
            LOGGER.info("resume: server mismatch stored={} current={}", s.server, currentServerKey(mc));
            deleteDisk(mc);
            return;
        }
        ReplayClientController c = ReplayClientController.get();
        // 登录后同步房间状态可能已经替我们发起了同一区域的历史请求（active 仍为 false），避免重复请求。
        boolean inFlightSameRegion = c.getRegionId() == s.regionId && !c.isMetaReceived();
        if (!inFlightSameRegion) {
            c.requestHistory(s.regionId, 0L, Long.MAX_VALUE);
        }
        deleteDisk(mc);
        pending = s;
        pendingTicks = 0;
        stableTicks = 0;
        LOGGER.info("resume: pending region={} playhead={} mode={}", s.regionId, s.playhead, s.mode);
    }

    /** 客户端 tick：历史元数据到达后恢复 playhead/镜头/追踪并重开回放界面。 */
    public static void tick(Minecraft mc) {
        if (pending == null) {
            return;
        }
        pendingTicks++;
        ReplayClientController c = ReplayClientController.get();
        if (pendingTicks > 600) {
            LOGGER.info("resume: timeout (active={} meta={} screen={})",
                    c.isActive(), c.isMetaReceived(), mc.screen == null ? "null" : mc.screen.getClass().getSimpleName());
            pending = null;
            return;
        }
        if (!c.isActive() || !c.isMetaReceived() || c.getRegionId() != pending.regionId) {
            return;
        }
        // 重连后玩家/世界可能还没就绪，或仍有“正在加载地形/加入世界”等界面：
        // 等世界就绪且界面连续若干 tick 为空后再应用恢复并打开 ReplayScreen，
        // 避免打开后被加载界面/关闭界面覆盖。
        if (mc.player == null || mc.level == null || mc.screen != null) {
            stableTicks = 0;
            return;
        }
        stableTicks++;
        if (stableTicks < 10) {
            return;
        }
        LOGGER.info("resume: applying region={} playhead={} mode={} (stableTicks={})",
                pending.regionId, pending.playhead, pending.mode, stableTicks);
        double playhead = Math.max(c.getFrom(), Math.min(c.getTo(), pending.playhead));
        c.setPlayhead(playhead);
        ReplayCameraController.get().restore(pending.mode, pending.x, pending.y, pending.z,
                pending.yaw, pending.pitch, pending.tracked, pending.blocks, pending.entities);
        mc.setScreen(new ReplayScreen(pending.regionId));
        pending = null;
    }

    public static void clearAll() {
        if (saved != null || pending != null) {
            LOGGER.info("resume: clearAll (saved={} pending={})", saved != null, pending != null);
        }
        saved = null;
        pending = null;
        // 注意：这里只清内存态。磁盘快照由 beginRestore 读取后删除、或服务器不匹配时删除，
        // 不能在任意 clear() 时删除——否则登录时同步房间包触发的 requestHistory→clear 会在
        // 重连续传读取之前把 chronoecho-resume.json 删掉（阶段 41 修复）。
    }

    public static boolean hasSaved() {
        return saved != null;
    }

    public static boolean hasPending() {
        return pending != null;
    }

    /** 该区域是否正处于“重连续传”的历史请求进行中（避免同步房间状态重复发起请求把它冲掉）。 */
    public static boolean isPendingFor(long regionId) {
        return pending != null && pending.regionId == regionId;
    }
}
