package com.feiyu.chronoecho.server;

import com.feiyu.chronoecho.block.ChronoDeviceBlockEntity;
import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.ProjectionSettingsPacket;
import com.feiyu.chronoecho.network.packet.ProjectionStatePacket;
import com.feiyu.chronoecho.permission.PermissionManager;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.snapshot.SnapshotStore;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 投影仪运行时管理（阶段 42 起；阶段 71/74/75 改为“世界内被动投影 + 全员可见 + 多投影互不影响”）：
 * - 记录已开启的投影仪（位置/维度/区域/半径/透明度）并持久化到 {@code <world>/data/chronoecho/projectors.json}；
 * - 每个开启的投影仪**各自**按 1× 速度循环播放自己的区域历史（从最近一份基线快照起播，播到开启时刻-20 tick 后回绕），
 *   每 10 tick 把播放时间广播给同维度**所有**玩家；每个投影仪的时间线/区域/参数互相独立（客户端按投影仪坐标分开维护）；
 * - 投影器关闭/被破坏时给所有观看者发 ProjectionSettings(false) 停掉对应投影（不动回放终端）；玩家换维度/下线时同样停掉。
 */
public final class ProjectionManager {
    private static final int TICK_INTERVAL = 10;
    private static final Logger LOGGER = LogManager.getLogger("ChronoEcho");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static final class Entry {
        public String dim;
        public BlockPos pos;
        public long regionId;
        public int radius;
        public int alphaPercent;
        public boolean persistent;
        int rangeMinX;
        int rangeMinY;
        int rangeMinZ;
        int rangeMaxX;
        int rangeMaxY;
        int rangeMaxZ;
        boolean reverse;
        // 自动循环播放的运行时状态（不持久化，重启/重新开启时重新起播）。
        long loopStart;
        long cycleStartTick;
        long loopEnd;
        boolean started;
        /** 阶段 84：上次退出时保存的播放位置——进游戏后从这里继续（而不是从头播）。 */
        double resumePlayhead = Double.NaN;
    }

    private final ServerState state;
    private final Path file;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    /** 玩家 -> 正在收看的投影仪 key 集合（阶段 75：一个玩家可以同时看多个投影仪）。 */
    private final Map<UUID, Set<String>> viewers = new HashMap<>();
    private long lastTick = Long.MIN_VALUE;

    public ProjectionManager(ServerState state, Path dataDir) {
        this.state = state;
        this.file = dataDir.resolve("projectors.json");
        load();
    }

    public static String key(String dim, BlockPos pos) {
        return dim + "|" + pos.asLong();
    }

    public int entryCount() {
        return entries.size();
    }

    /** 投影仪被打开：登记条目、开始循环播放，并立刻把投影参数+播放时间发给操作者（同维度其他玩家下轮跟上）。 */
    public void activate(ServerPlayer player, ServerLevel level, BlockPos pos,
                         ChronoDeviceBlockEntity be, RegionRecord region) {
        Entry e = new Entry();
        e.dim = level.dimension().location().toString();
        e.pos = pos;
        e.regionId = region.id();
        e.radius = be.getProjectionRadius();
        e.alphaPercent = be.getProjectionAlpha();
        e.persistent = be.isProjectionPersistent();
        e.reverse = be.isProjectionReverse();
        copyRange(e, be);
        String k = key(e.dim, pos);
        entries.put(k, e);
        startCycle(e);
        startViewer(player, e, k);
        save();
    }

    /** 投影仪被关闭：停掉所有观看者并移除条目。 */
    public void deactivate(ServerLevel level, BlockPos pos) {
        Entry e = entries.remove(key(level.dimension().location().toString(), pos));
        if (e != null) {
            stopViewersOf(e);
            save();
        }
    }

    /** 阶段 77：区域被删除时停掉绑定到它的投影（从 entries 移除并通知观看者）。 */
    public void removeForRegion(long regionId) {
        java.util.Iterator<java.util.Map.Entry<String, Entry>> it = entries.entrySet().iterator();
        while (it.hasNext()) {
            Entry e = it.next().getValue();
            if (e.regionId == regionId) {
                it.remove();
                stopViewersOf(e);
            }
        }
        save();
    }

    /** 阶段 87：投影范围（紫色立方体）是投影仪自己的设置，与记录范围互相独立。 */
    private static void copyRange(Entry e, ChronoDeviceBlockEntity be) {
        if (be.hasProjectionRange()) {
            e.rangeMinX = be.getProjRangeMinX();
            e.rangeMinY = be.getProjRangeMinY();
            e.rangeMinZ = be.getProjRangeMinZ();
            e.rangeMaxX = be.getProjRangeMaxX();
            e.rangeMaxY = be.getProjRangeMaxY();
            e.rangeMaxZ = be.getProjRangeMaxZ();
        } else {
            e.rangeMinX = 0;
            e.rangeMinY = 0;
            e.rangeMinZ = 0;
            e.rangeMaxX = 0;
            e.rangeMaxY = 0;
            e.rangeMaxZ = 0;
        }
    }

    /** 阶段 86/87：记录范围变了——延迟一点（等新范围的快照写出来）再让该区域的投影重播一轮，内容/位置就换成新范围。 */
    private final Map<Long, Long> pendingRestart = new HashMap<>();

    public void restartForRegion(long regionId) {
        pendingRestart.put(regionId, state.gameTime() + 80L);
    }

    private void runRestart(long regionId) {
        boolean any = false;
        for (Entry e : entries.values()) {
            if (e.regionId == regionId) {
                stopViewersOf(e);
                e.started = false;
                e.resumePlayhead = Double.NaN;
                any = true;
            }
        }
        if (any) {
            save();
        }
    }

    private ProjectionStatePacket statePacket(Entry e, double playhead) {
        RegionRecord region = state.regions().find(e.regionId);
        if (region != null) {
            BlockPos core = region.core();
            return new ProjectionStatePacket(e.pos, e.regionId, playhead, core.getX(), core.getY(), core.getZ(),
                    e.reverse);
        }
        return new ProjectionStatePacket(e.pos, e.regionId, playhead, Integer.MIN_VALUE, Integer.MIN_VALUE,
                Integer.MIN_VALUE, e.reverse);
    }

    /** 设置变化（半径/透明度/投影范围）：更新条目并推送给正在观看的玩家。 */
    public void refresh(ServerLevel level, BlockPos pos, ChronoDeviceBlockEntity be) {
        Entry e = entries.get(key(level.dimension().location().toString(), pos));
        if (e == null) {
            return;
        }
        e.radius = be.getProjectionRadius();
        e.alphaPercent = be.getProjectionAlpha();
        e.persistent = be.isProjectionPersistent();
        e.reverse = be.isProjectionReverse();
        copyRange(e, be);
        String k = key(e.dim, pos);
        for (Map.Entry<UUID, Set<String>> viewer : viewers.entrySet()) {
            if (!viewer.getValue().contains(k)) {
                continue;
            }
            ServerPlayer player = state.server().getPlayerList().getPlayer(viewer.getKey());
            if (player != null) {
                NetworkHandler.sendToPlayer(player, new ProjectionSettingsPacket(e.pos, e.regionId, true,
                        e.radius, e.alphaPercent, e.persistent, e.rangeMinX, e.rangeMinY, e.rangeMinZ,
                        e.rangeMaxX, e.rangeMaxY, e.rangeMaxZ));
                NetworkHandler.sendToPlayer(player, statePacket(e, currentPlayhead(e)));
            }
        }
        save();
    }

    public void onPlayerLoggedOut(ServerPlayer player) {
        viewers.remove(player.getUUID());
    }

    public void onPlayerLoggedIn(ServerPlayer player) {
        viewers.remove(player.getUUID());
    }

    public void tick() {
        long now = state.gameTime();
        if (lastTick != Long.MIN_VALUE && now - lastTick < TICK_INTERVAL) {
            return;
        }
        lastTick = now;
        boolean changed = false;
        if (!pendingRestart.isEmpty()) {
            java.util.Iterator<Map.Entry<Long, Long>> pri = pendingRestart.entrySet().iterator();
            while (pri.hasNext()) {
                Map.Entry<Long, Long> pr = pri.next();
                if (now >= pr.getValue()) {
                    runRestart(pr.getKey());
                    pri.remove();
                }
            }
        }

        // 校验条目：方块实体被移除或已关闭则停止投影。
        Iterator<Map.Entry<String, Entry>> entryIterator = entries.entrySet().iterator();
        while (entryIterator.hasNext()) {
            Entry e = entryIterator.next().getValue();
            ServerLevel level = serverLevel(e.dim);
            boolean valid = level != null && level.getBlockEntity(e.pos) instanceof ChronoDeviceBlockEntity be
                    && be.isActive();
            if (!valid) {
                stopViewersOf(e);
                entryIterator.remove();
                changed = true;
            }
        }

        // 每个开启的投影仪各自播放自己的一段历史（从最近快照播到开启时刻），并广播给同维度所有玩家。
        // 阶段 78：只播一轮，播完直接停止投影（不再循环）。
        Iterator<Map.Entry<String, Entry>> playIterator = entries.entrySet().iterator();
        while (playIterator.hasNext()) {
            Entry e = playIterator.next().getValue();
            ServerLevel level = serverLevel(e.dim);
            if (level == null) {
                continue;
            }
            if (!e.started) {
                startCycle(e);
            }
            if (e.started && !Double.isNaN(e.resumePlayhead)) {
                // 阶段 84：退出时投影暂停、进入游戏后从暂停的位置继续播完这一轮。
                e.cycleStartTick = now - Math.round(e.reverse
                        ? (e.loopEnd - e.resumePlayhead) : (e.resumePlayhead - e.loopStart));
                e.resumePlayhead = Double.NaN;
            }
            if (isFinished(e, now)) {
                if (level.getBlockEntity(e.pos) instanceof ChronoDeviceBlockEntity be) {
                    be.setActive(false);
                }
                stopViewersOf(e);
                playIterator.remove();
                changed = true;
                continue;
            }
            double playhead = advancePlayhead(e, now);
            String k = key(e.dim, e.pos);
            for (ServerPlayer player : new ArrayList<>(state.server().getPlayerList().getPlayers())) {
                if (player.level() != level || !PermissionManager.canViewHistory(player)) {
                    continue;
                }
                Set<String> set = viewers.computeIfAbsent(player.getUUID(), id -> new HashSet<>());
                if (set.add(k)) {
                    startViewer(player, e, k);
                } else {
                    // 每轮都重发一次参数（很小）：客户端若刚退出回放/被清空也能自动接回投影。
                    NetworkHandler.sendToPlayer(player, new ProjectionSettingsPacket(e.pos, e.regionId, true,
                            e.radius, e.alphaPercent, e.persistent, e.rangeMinX, e.rangeMinY, e.rangeMinZ,
                            e.rangeMaxX, e.rangeMaxY, e.rangeMaxZ));
                    NetworkHandler.sendToPlayer(player, statePacket(e, playhead));
                }
            }
        }

        // 玩家换维度/离线/投影仪失效时停掉对应的投影（只发对应投影仪的 ProjectionSettings(false)，不动回放终端）。
        Iterator<Map.Entry<UUID, Set<String>>> viewerIterator = viewers.entrySet().iterator();
        while (viewerIterator.hasNext()) {
            Map.Entry<UUID, Set<String>> viewer = viewerIterator.next();
            ServerPlayer player = state.server().getPlayerList().getPlayer(viewer.getKey());
            if (player == null) {
                viewerIterator.remove();
                continue;
            }
            Iterator<String> keys = viewer.getValue().iterator();
            while (keys.hasNext()) {
                String k = keys.next();
                Entry e = entries.get(k);
                if (e == null) {
                    keys.remove();
                    continue;
                }
                ServerLevel level = serverLevel(e.dim);
                if (level == null || player.level() != level) {
                    keys.remove();
                    NetworkHandler.sendToPlayer(player, new ProjectionSettingsPacket(e.pos, e.regionId, false,
                            e.radius, e.alphaPercent, e.persistent));
                }
            }
            if (viewer.getValue().isEmpty()) {
                viewerIterator.remove();
            }
        }

        if (changed) {
            save();
        }
    }

    /** 起播/重启循环：从最近一份基线快照时刻起（没有快照则从区域创建起），播到当前时间算一轮。 */
    private void startCycle(Entry e) {
        long now = state.gameTime();
        RegionRecord region = state.regions().find(e.regionId);
        long base = region != null ? region.createdAt() : now;
        long latestSnapshot = latestSnapshotTime(e.regionId);
        if (latestSnapshot > 0L) {
            base = Math.max(base, latestSnapshot);
        }
        e.loopStart = Math.min(base, now);
        e.cycleStartTick = now;
        // 阶段 91：一轮 = 从最新快照播到“最后录到的时刻”（记录中=开启时刻-20 tick；停录/暂停=停下的时刻），
        // 不设时间上限；播到终点就自动停（关投影仪 + 通知客户端清掉投影方块）。
        long lastRecorded = region != null && region.lastRecordedAt() > 0L ? region.lastRecordedAt()
                : (region != null ? region.createdAt() : now);
        // 阶段 97：停录区域的“最后录到”可能早于最新快照（甚至几乎没有内容）→ 一轮至少 10 秒，避免投影一闪就结束。
        long end = Math.min(now - 20L, Math.max(lastRecorded, e.loopStart + 200L));
        e.loopEnd = Math.max(e.loopStart + 20L, end);
        e.started = true;
    }

    private double advancePlayhead(Entry e, long now) {
        long elapsed = now - e.cycleStartTick;
        // 阶段 92：倒放时从 loopEnd 往回走到 loopStart。
        return e.reverse ? e.loopEnd - elapsed : e.loopStart + elapsed;
    }

    private boolean isFinished(Entry e, long now) {
        double ph = advancePlayhead(e, now);
        return e.reverse ? ph <= e.loopStart : ph >= e.loopEnd;
    }

    private double currentPlayhead(Entry e) {
        if (!e.started) {
            return e.loopStart;
        }
        return Math.max(e.loopStart, Math.min(e.loopEnd, advancePlayhead(e, state.gameTime())));
    }

    private long latestSnapshotTime(long regionId) {
        long latest = -1L;
        try {
            Path dir = state.server().getWorldPath(LevelResource.ROOT)
                    .resolve("data").resolve("chronoecho")
                    .resolve("regions").resolve("region_" + regionId).resolve("snapshots");
            if (!Files.isDirectory(dir)) {
                return -1L;
            }
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "snap_*.chs")) {
                for (Path snapshot : stream) {
                    try {
                        SnapshotStore.Summary summary = SnapshotStore.readSummary(snapshot);
                        latest = Math.max(latest, summary.gameTime());
                    } catch (IOException ignored) {
                    }
                }
            }
        } catch (Exception ex) {
            return -1L;
        }
        return latest;
    }

    private void startViewer(ServerPlayer player, Entry e, String key) {
        NetworkHandler.sendToPlayer(player, new ProjectionSettingsPacket(e.pos, e.regionId, true,
                e.radius, e.alphaPercent, e.persistent, e.rangeMinX, e.rangeMinY, e.rangeMinZ,
                e.rangeMaxX, e.rangeMaxY, e.rangeMaxZ));
        NetworkHandler.sendToPlayer(player, statePacket(e, Math.min(currentPlayhead(e), e.loopEnd)));
        viewers.computeIfAbsent(player.getUUID(), id -> new HashSet<>()).add(key);
        player.displayClientMessage(Component.translatable("chronoecho.msg.projector_on", e.regionId), false);
    }

    /** 停掉一个投影仪的所有观看者：给每个看过它的人发该投影仪的 ProjectionSettings(false)。 */
    private void stopViewersOf(Entry e) {
        String k = key(e.dim, e.pos);
        Iterator<Map.Entry<UUID, Set<String>>> iterator = viewers.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Set<String>> viewer = iterator.next();
            if (!viewer.getValue().remove(k)) {
                continue;
            }
            ServerPlayer player = state.server().getPlayerList().getPlayer(viewer.getKey());
            if (player != null) {
                NetworkHandler.sendToPlayer(player, new ProjectionSettingsPacket(e.pos, e.regionId, false,
                        e.radius, e.alphaPercent, e.persistent));
            }
            if (viewer.getValue().isEmpty()) {
                iterator.remove();
            }
        }
    }

    private ServerLevel serverLevel(String dim) {
        try {
            ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, new ResourceLocation(dim));
            return state.server().getLevel(key);
        } catch (Exception ex) {
            return null;
        }
    }

    private void save() {
        saveNow();
    }

    public void saveNow() {
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            JsonObject root = new JsonObject();
            root.addProperty("version", 1);
            JsonArray array = new JsonArray();
            for (Entry e : entries.values()) {
                JsonObject o = new JsonObject();
                o.addProperty("dim", e.dim);
                o.addProperty("x", e.pos.getX());
                o.addProperty("y", e.pos.getY());
                o.addProperty("z", e.pos.getZ());
                o.addProperty("regionId", e.regionId);
                o.addProperty("radius", e.radius);
                o.addProperty("alphaPercent", e.alphaPercent);
                o.addProperty("persistent", e.persistent);
                o.addProperty("reverse", e.reverse);
                if (e.started) {
                    o.addProperty("loopStart", e.loopStart);
                    o.addProperty("loopEnd", e.loopEnd);
                    o.addProperty("playhead", Math.min(advancePlayhead(e, state.gameTime()), (double) e.loopEnd));
                }
                array.add(o);
            }
            root.add("projectors", array);
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicFailed) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            LOGGER.warn("ChronoEcho: failed to save projectors: {}", ex.toString());
        }
    }

    private void load() {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            JsonElement parsed = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) {
                return;
            }
            JsonObject root = parsed.getAsJsonObject();
            if (!root.has("projectors") || !root.get("projectors").isJsonArray()) {
                return;
            }
            for (JsonElement element : root.getAsJsonArray("projectors")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject o = element.getAsJsonObject();
                Entry e = new Entry();
                e.dim = o.get("dim").getAsString();
                e.pos = new BlockPos(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt());
                e.regionId = o.get("regionId").getAsLong();
                e.radius = o.get("radius").getAsInt();
                e.alphaPercent = o.get("alphaPercent").getAsInt();
                e.persistent = o.has("persistent") && o.get("persistent").getAsBoolean();
                e.reverse = o.has("reverse") && o.get("reverse").getAsBoolean();
                if (o.has("loopStart") && o.has("loopEnd") && o.has("playhead")) {
                    e.loopStart = o.get("loopStart").getAsLong();
                    e.loopEnd = o.get("loopEnd").getAsLong();
                    e.resumePlayhead = Math.min(o.get("playhead").getAsDouble(), (double) e.loopEnd);
                    e.started = true;
                }
                entries.put(key(e.dim, e.pos), e);
            }
            LOGGER.info("ChronoEcho: loaded {} persisted projector(s) from {}", entries.size(), file);
        } catch (Exception ex) {
            LOGGER.warn("ChronoEcho: failed to load projectors from {}: {}", file, ex.toString());
        }
    }
}
