package com.feiyu.chronoecho.client.replay;

import com.feiyu.chronoecho.event.ChronoEvent;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.history.HistoryTypes.CoverageSpan;
import com.feiyu.chronoecho.history.HistoryTypes.BookmarkInfo;
import com.feiyu.chronoecho.history.HistoryTypes.SnapshotInfo;
import com.feiyu.chronoecho.network.HistoryCodec;
import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.HistoryChunkPacket;
import com.feiyu.chronoecho.network.packet.AnalysisResponsePacket;
import com.feiyu.chronoecho.network.packet.HistoryMetaPacket;
import com.feiyu.chronoecho.network.packet.HistoryRequestPacket;
import com.feiyu.chronoecho.network.packet.SnapshotDataPacket;
import com.feiyu.chronoecho.network.packet.SnapshotRequestPacket;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.feiyu.chronoecho.snapshot.SnapshotData;
import com.feiyu.chronoecho.snapshot.SnapshotStore;
import org.jetbrains.annotations.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 客户端回放状态（阶段 3）：接收历史窗口，维护时间轴/播放状态，
 * 并根据 ENTITY_SAMPLE / SPAWN / REMOVE / DEATH 事件重建历史实体位置。
 */
public final class ReplayClientController {
    private static final ReplayClientController INSTANCE = new ReplayClientController();
    private static final Logger LOGGER = LogManager.getLogger("ChronoEcho");
    private static final double[] SPEEDS = {0.25, 0.5, 1.0, 2.0, 4.0};
    private static final float[] OVERLAY_ALPHAS = {1.0F, 0.75F, 0.5F, 0.25F};
    private static final float[][] OUTLINE_COLORS = {
            {0.25F, 0.85F, 1.0F},
            {0.35F, 0.55F, 1.0F},
            {0.72F, 0.45F, 1.0F},
            {0.90F, 0.95F, 1.0F}
    };
    private static final String[] OUTLINE_COLOR_KEYS = {"cyan", "blue", "purple", "white"};

    public static ReplayClientController get() {
        return INSTANCE;
    }

    /** 阶段 75：给每个投影仪创建一个独立的被动回放控制器（不注册成单例，不影响回放终端）。 */
    public static ReplayClientController createPassive() {
        return new ReplayClientController();
    }

    /**
     * 幽灵重建状态：moving=最近两个采样间有明显水平位移；hurtTicks/deathTicks/attackTicks
     * 为相对当前回放时间剩余的动作帧数（0=无动作），用于驱动临时实体的受击/死亡/攻击动画。
     */
    public record GhostState(UUID uuid, String type, double x, double y, double z, float yaw, float pitch,
                             boolean moving, int hurtTicks, int deathTicks, int attackTicks,
                             @Nullable PlayerGear gear, int poseFlags, int useTicks) {
        /** 兼容旧构造：默认不在“使用物品”姿势。 */
        public GhostState(UUID uuid, String type, double x, double y, double z, float yaw, float pitch,
                          boolean moving, int hurtTicks, int deathTicks, int attackTicks,
                          @Nullable PlayerGear gear, int poseFlags) {
            this(uuid, type, x, y, z, yaw, pitch, moving, hurtTicks, deathTicks, attackTicks, gear, poseFlags, 0);
        }
    }

    /**
     * 玩家装备/手持物快照（槽位顺序 HEAD, CHEST, LEGS, FEET, MAINHAND, OFFHAND；items 为空串表示空槽）。
     * 来自 PLAYER_EQUIPMENT 事件；旧日志没有该事件时为 null（渲染默认皮肤、无装备）。
     */
    public record PlayerGear(String name, String[] items, int[] counts, byte[][] tags) {
    }

    public record BlockDiff(BlockPos pos, BlockState state) {
    }

    /** 阶段 69：幽灵“最后一次有事件”超过该 tick 数即视为已消失（兜底旧数据缺 REMOVE 事件的情况）。 */
    private static final long GHOST_STALE_TICKS = 200L;

    private boolean active;
    private boolean metaReceived;
    private long regionId;
    private String dimension = "";
    private long from;
    private long to;
    private double playhead;
    private boolean playing;
    private boolean reverse;
    private double speed = 1.0;
    private boolean truncated;
    private List<ChronoEvent> events = new ArrayList<>();
    private List<CoverageSpan> coverage = new ArrayList<>();
    /** 阶段 69：按区块的覆盖区间（来自历史元数据；为空表示旧数据/无按区块信息 → 退回区域级缺口判断）。 */
    private List<com.feiyu.chronoecho.history.HistoryTypes.ChunkCoverageSpan> chunkCoverage = new ArrayList<>();
    private List<SnapshotInfo> snapshots = new ArrayList<>();
    private List<BookmarkInfo> bookmarks = new ArrayList<>();
    private List<String> analysisLines = new ArrayList<>();
    private List<AnalysisResponsePacket.HighlightBox> highlights = new ArrayList<>();
    private boolean highlightEnabled = true;
    private long analysisMarkA = -1L;
    private long analysisMarkB = -1L;
    private int blockAlphaIndex;
    private int entityAlphaIndex;
    // 默认不显示玩家幽灵的蓝色科技风轮廓（用户要求去掉）；需要时可在回放界面第 5 行点“轮廓”重新打开。
    private boolean playerOutlineEnabled = false;
    private int outlineColorIndex;
    private int outlineIntensity = 2;
    private int analysisKind;
    private long analysisRegionId;
    private int totalChunks;
    private int totalLength;
    private byte[][] chunks;
    private int receivedChunks;
    private final Map<Long, SnapshotData> snapshotData = new HashMap<>();
    private final Set<Long> pendingSnapshots = new HashSet<>();
    private List<BlockDiff> cachedDiffs = new ArrayList<>();
    private double diffTime = Double.NaN;
    // 阶段 72：方块差异的增量状态（播放时间小幅前进时只应用新事件，不再每 tick 全区域重算）。
    private long diffBaseGameTime = -1L;
    private int[] diffStates;
    private int diffMinX;
    private int diffMinY;
    private int diffMinZ;
    private int diffSizeX;
    private int diffSizeY;
    private int diffSizeZ;
    private int diffEventIndex;
    private final Map<BlockPos, BlockState> diffByPos = new LinkedHashMap<>();
    // 阶段 72：幽灵重建缓存（按 tick 缓存两份：t 与 t+step，渲染时在两者之间按 partialTick 插值，帧率高时不再每帧全量重建）。
    private double ghostCacheTimeA = Double.NaN;
    private List<GhostState> ghostCacheA;
    private double ghostCacheTimeB = Double.NaN;
    private List<GhostState> ghostCacheB;
    /** 最近一次历史请求的时间（用于节流）。 */
    private long historyRequestAtMs;
    // 全息投影器参数（阶段 42）：投影激活时限制历史方块/幽灵的渲染范围并叠加整体透明度倍率。
    private boolean projectionActive;
    private double projectionX;
    private double projectionY;
    private double projectionZ;
    private double projectionRadius;
    private float projectionAlphaScale = 1.0F;
    /** 阶段 71：被动投影模式——投影器开启时不打开回放终端、不接管镜头，只按服务器的播放进度在世界里显示历史。 */
    private boolean projectionOnly;
    private double pendingProjectionPlayhead = Double.NaN;
    private long lastProjectionRequestMs;

    private ReplayClientController() {
    }

    /**
     * 阶段 73：回放终端类界面（ReplayScreen 及其事件列表/时间线/分析/书签/快照内容等子界面）是否开着。
     * 只有这些界面开着时才接管镜头与第一人称手；按 ESC 关掉界面后回放继续播放，但玩家回到正常视角可自由走动
     * （世界内观看，和投影器一致）；重新右键回放终端/命令可回到界面。
     */
    public static boolean isReplayTerminalScreenOpen() {
        net.minecraft.client.gui.screens.Screen screen = Minecraft.getInstance().screen;
        if (screen == null) {
            return false;
        }
        String name = screen.getClass().getName();
        return name.startsWith("com.feiyu.chronoecho.client.screen.")
                && !(screen instanceof com.feiyu.chronoecho.client.screen.CoreScreen)
                && !(screen instanceof com.feiyu.chronoecho.client.screen.DeviceScreen);
    }

    public void requestHistory(long regionId, long from, long to) {
        // 阶段 58：投影器在打开回放之前下发 ProjectionSettingsPacket（半径/透明度），
        // 而 requestHistory 会 clear() 整个回放状态（含投影设置），此前会把刚设好的投影参数清掉
        // —— 导致“显示半径/投影透明度”实际不生效。这里在清空时保留投影设置；
        // 投影关闭 / 退出回放 / 停播时由对应的 clear() 或 ProjectionSettings(false) 负责重置。
        boolean keepProjection = this.projectionActive;
        boolean keepProjectionOnly = this.projectionOnly;
        double keepPendingPlayhead = this.pendingProjectionPlayhead;
        double keepX = this.projectionX;
        double keepY = this.projectionY;
        double keepZ = this.projectionZ;
        double keepRadius = this.projectionRadius;
        float keepAlpha = this.projectionAlphaScale;
        clear();
        if (keepProjection) {
            this.projectionActive = true;
            this.projectionOnly = keepProjectionOnly;
            this.pendingProjectionPlayhead = keepPendingPlayhead;
            this.projectionX = keepX;
            this.projectionY = keepY;
            this.projectionZ = keepZ;
            this.projectionRadius = keepRadius;
            this.projectionAlphaScale = keepAlpha;
        }
        this.regionId = regionId;
        this.from = from;
        this.to = to;
        this.historyRequestAtMs = System.currentTimeMillis();
        NetworkHandler.sendToServer(new HistoryRequestPacket(regionId, from, to));
    }

    public void onMeta(HistoryMetaPacket meta) {
        if (meta.regionId != this.regionId) {
            return;
        }
        // 阶段 69：首次打开（控制器此前没有数据）时把播放头落在“最近的有效覆盖时间”（见 defaultPlayhead），
        // 而不是窗口起点 from——投影/常驻投影打开回放时 from 往往早于首个覆盖段（落在记录缺口里，画面被隐藏）。
        boolean wasLoaded = this.metaReceived;
        this.dimension = meta.dimension;
        this.from = meta.from;
        this.to = meta.to;
        this.coverage = new ArrayList<>(meta.coverage);
        this.chunkCoverage = new ArrayList<>(meta.chunkCoverage);
        this.snapshots = new ArrayList<>(meta.snapshots);
        this.bookmarks = new ArrayList<>(meta.bookmarks);
        this.truncated = meta.truncated;
        this.totalChunks = meta.totalChunks;
        this.totalLength = meta.totalLength;
        this.chunks = new byte[this.totalChunks][];
        this.receivedChunks = 0;
        this.events = new ArrayList<>();
        this.playhead = wasLoaded ? Math.max(this.from, Math.min(this.playhead, this.to)) : this.defaultPlayhead();
        this.playing = false;
        if (this.projectionOnly) {
            // 被动投影：播放头由服务器广播（pending），本地只做两次广播间的平滑推进。
            double target = Double.isNaN(this.pendingProjectionPlayhead)
                    ? (wasLoaded ? this.playhead : this.from) : this.pendingProjectionPlayhead;
            this.playhead = Math.max(this.from, Math.min(this.to, target));
            this.playing = true;
        }
        this.metaReceived = true;
        this.active = true;
        this.snapshotData.clear();
        this.pendingSnapshots.clear();
        this.cachedDiffs = new ArrayList<>();
        this.diffTime = Double.NaN;
        this.diffBaseGameTime = -1L;
        this.diffStates = null;
        this.diffEventIndex = 0;
        this.diffByPos.clear();
        this.ghostCacheTimeA = Double.NaN;
        this.ghostCacheA = null;
        this.ghostCacheTimeB = Double.NaN;
        this.ghostCacheB = null;
        if (this.totalChunks == 0) {
            finishLoad();
        }
    }

    /**
     * 阶段 69：打开回放的默认落点——优先窗口末尾（服务器给出的最新时间）；
     * 若末尾处于覆盖缺口，取“结束时间 ≤ to 的最后一个覆盖段”的末尾；再没有就退回 from。
     */
    private double defaultPlayhead() {
        if (isTimeCovered(this.to)) {
            return this.to;
        }
        long best = Long.MIN_VALUE;
        for (CoverageSpan span : this.coverage) {
            if (span.end() <= this.to && span.end() > best) {
                best = span.end();
            }
        }
        if (best != Long.MIN_VALUE) {
            return Math.max(this.from, Math.min(this.to, best));
        }
        return this.from;
    }

    public void onChunk(HistoryChunkPacket packet) {
        if (packet.regionId != this.regionId || this.chunks == null
                || packet.index < 0 || packet.index >= this.chunks.length) {
            return;
        }
        if (this.chunks[packet.index] == null) {
            this.chunks[packet.index] = packet.data;
            this.receivedChunks++;
        }
        if (this.receivedChunks == this.chunks.length) {
            finishLoad();
        }
    }

    private void finishLoad() {
        try {
            byte[] all = new byte[this.totalLength];
            int offset = 0;
            for (byte[] chunk : this.chunks) {
                if (chunk == null) {
                    return;
                }
                System.arraycopy(chunk, 0, all, offset, chunk.length);
                offset += chunk.length;
            }
            List<ChronoEvent> loaded = HistoryCodec.decodeEvents(all);
            loaded.sort(Comparator.comparingLong(ChronoEvent::gameTime).thenComparingLong(ChronoEvent::seq));
            this.events = loaded;
            this.playhead = Math.max(this.from, Math.min(this.playhead, this.to));
        } catch (IOException e) {
            this.events = new ArrayList<>();
        }
    }

    public void tick() {
        if (this.active && this.playing) {
            double previous = this.playhead;
            this.playhead += (this.reverse ? -this.speed : this.speed);
            if (!this.reverse && this.playhead >= this.to) {
                this.playhead = this.to;
                this.playing = false;
            } else if (this.reverse && this.playhead <= this.from) {
                this.playhead = this.from;
                this.playing = false;
            }
            // 阶段 92：正放/倒放穿过事件时都出粒子（倒放时把区间方向反过来）。
            if (this.reverse) {
                this.triggerEffects(this.playhead, previous);
            } else {
                this.triggerEffects(previous, this.playhead);
            }
        }
    }

    private void triggerEffects(double fromTime, double toTime) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        if (!this.dimension.isEmpty()
                && !this.dimension.equals(mc.level.dimension().location().toString())) {
            return;
        }
        for (ChronoEvent event : this.events) {
            if (event.gameTime() <= fromTime) {
                continue;
            }
            if (event.gameTime() > toTime) {
                break;
            }
            // 阶段 81：被动投影的粒子也跟内容一起平移到投影仪中心。
            double[] off = this.projectionOffset();
            double px = event.x() + 0.5 + off[0];
            double py = event.y() + 0.5 + off[1];
            double pz = event.z() + 0.5 + off[2];
            if (event.type() == EventType.EXPLOSION) {
                mc.level.addParticle(ParticleTypes.EXPLOSION_EMITTER,
                        px, py + 0.5, pz, 0, 0, 0);
                mc.level.addParticle(ParticleTypes.EXPLOSION,
                        px, py + 0.5, pz, 0, 0, 0);
            } else if (event.type() == EventType.LIGHTNING) {
                mc.level.addParticle(ParticleTypes.ELECTRIC_SPARK,
                        px, py + 0.5, pz, 0, 0, 0);
                mc.level.addParticle(ParticleTypes.FLASH,
                        px, py + 0.5, pz, 0, 0, 0);
            } else if (event.type() == EventType.BLOCK_SET) {
                // 阶段 78：方块变化/破坏也出粒子——旧方块被替换/破坏时按旧方块外观崩碎（碎屑粒子）。
                EventPayloads.BlockSet change;
                try {
                    change = EventPayloads.decodeBlockSet(event.data());
                } catch (RuntimeException ignored) {
                    continue;
                }
                BlockState oldState = Block.BLOCK_STATE_REGISTRY.byId(change.oldStateId());
                if (oldState != null && !oldState.isAir()) {
                    net.minecraft.core.particles.BlockParticleOption option =
                            new net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK, oldState);
                    for (int i = 0; i < 6; i++) {
                        double ox = (mc.level.random.nextDouble() - 0.5) * 0.8;
                        double oy = 0.1 + mc.level.random.nextDouble() * 0.6;
                        double oz = (mc.level.random.nextDouble() - 0.5) * 0.8;
                        mc.level.addParticle(option,
                                px + ox, py + (oy - 0.5), pz + oz,
                                ox * 0.2, 0.08, oz * 0.2);
                    }
                }
            } else if (event.type() == EventType.ENTITY_DEATH) {
                // 阶段 78：实体死亡时冒烟。
                for (int i = 0; i < 5; i++) {
                    double ox = (mc.level.random.nextDouble() - 0.5) * 0.8;
                    double oz = (mc.level.random.nextDouble() - 0.5) * 0.8;
                    mc.level.addParticle(ParticleTypes.POOF,
                            px + ox, py - 0.2 + mc.level.random.nextDouble() * 0.8,
                            pz + oz, 0, 0.02, 0);
                }
            } else if (event.type() == EventType.ENTITY_REMOVE || event.type() == EventType.ENTITY_SPAWN) {
                // 阶段 89：药水砸地 / 滞留药水云——溅射粒子与药水漩涡粒子。
                EventPayloads.EntityRef ref;
                try {
                    ref = EventPayloads.decodeEntityRef(event.data());
                } catch (RuntimeException ignored) {
                    continue;
                }
                String entityType = ref.type();
                if (entityType != null && entityType.endsWith("potion")) {
                    for (int i = 0; i < 12; i++) {
                        double rx = (mc.level.random.nextDouble() - 0.5) * 1.2;
                        double ry = mc.level.random.nextDouble() * 0.8 + 0.1;
                        double rz = (mc.level.random.nextDouble() - 0.5) * 1.2;
                        mc.level.addParticle(ParticleTypes.EFFECT, px + rx, py + ry, pz + rz,
                                rx * 0.15, 0.06, rz * 0.15);
                        mc.level.addParticle(ParticleTypes.INSTANT_EFFECT, px + rx, py + ry, pz + rz, 0, 0.05, 0);
                        if (i < 6) {
                            mc.level.addParticle(ParticleTypes.SPLASH, px + rx, py + ry, pz + rz,
                                    rx * 0.1, 0.02, rz * 0.1);
                        }
                    }
                } else if (entityType != null && entityType.endsWith("area_effect_cloud")) {
                    for (int i = 0; i < 8; i++) {
                        double rx = (mc.level.random.nextDouble() - 0.5) * 2.0;
                        double rz = (mc.level.random.nextDouble() - 0.5) * 2.0;
                        mc.level.addParticle(ParticleTypes.INSTANT_EFFECT, px + rx, py + 0.3, pz + rz, 0, 0.04, 0);
                    }
                }
            } else if (event.type() == EventType.PLAYER_USE_ITEM) {
                // 阶段 89：喝/扔药水时的药水漩涡。
                EventPayloads.PlayerUseItem use;
                try {
                    use = EventPayloads.decodePlayerUseItem(event.data());
                } catch (RuntimeException ignored) {
                    continue;
                }
                if (use.item() != null && use.item().contains("potion")) {
                    for (int i = 0; i < 4; i++) {
                        mc.level.addParticle(ParticleTypes.EFFECT,
                                px + (mc.level.random.nextDouble() - 0.5) * 0.6, py + 0.5,
                                pz + (mc.level.random.nextDouble() - 0.5) * 0.6, 0, 0.04, 0);
                    }
                }
            }
        }
    }

    /**
     * 重建 time 时刻的历史实体位置（仅使用已记录的样本/生成/消失/死亡事件，不推测）。
     */
    public List<GhostState> reconstructEntities(double time) {
        Map<UUID, GhostState> map = new LinkedHashMap<>();
        Map<UUID, double[]> lastSample = new HashMap<>();
        Map<UUID, Long> hurtAt = new HashMap<>();
        Map<UUID, Long> deathAt = new HashMap<>();
        Map<UUID, Long> attackAt = new HashMap<>();
        Map<UUID, Long> useAt = new HashMap<>();
        Map<UUID, PlayerGear> gearMap = new HashMap<>();
        Map<UUID, Integer> poseMap = new HashMap<>();
        Map<UUID, Long> lastSeen = new HashMap<>();
        // 阶段 60：用“基础快照”（time 之前最近且已加载的快照）里的实体列表给幽灵重建打底。
        // 窗口被截断/起点之前就存在的实体在窗口内未必有 ENTITY_SPAWN；后续事件（采样/移除/装备/姿态）照常覆盖。
        SnapshotData seed = baseSnapshotAt(time);
        if (seed != null) {
            for (SnapshotData.EntityState entity : seed.entities) {
                map.put(entity.uuid(), new GhostState(entity.uuid(), entity.type(),
                        entity.x(), entity.y(), entity.z(), entity.yaw(), entity.pitch(),
                        false, 0, 0, 0, null, 0));
                lastSeen.put(entity.uuid(), seed.gameTime);
            }
        }
        Map<UUID, double[]> nextSample = new HashMap<>();
        double horizon = time + 32.0;
        for (ChronoEvent event : this.events) {
            if (event.gameTime() > horizon) {
                break;
            }
            if (event.gameTime() > time) {
                // 阶段 72：收集 time 之后的下一个采样，用于在采样间隔（默认 4 tick）之间做位置插值，
                // 让幽灵移动更接近正常玩家的连续移动（原来每 4 tick 跳一个采样点）。
                if (event.type() == EventType.ENTITY_SAMPLE) {
                    try {
                        EventPayloads.EntitySample next = EventPayloads.decodeEntitySample(event.data());
                        nextSample.putIfAbsent(next.uuid(), new double[]{next.x(), next.y(), next.z(),
                                event.gameTime(), next.yaw(), next.pitch()});
                    } catch (RuntimeException ignored) {
                    }
                }
                continue;
            }
            switch (event.type()) {
                case ENTITY_SAMPLE -> {
                    EventPayloads.EntitySample sample = EventPayloads.decodeEntitySample(event.data());
                    boolean moving = false;
                    double[] previous = lastSample.get(sample.uuid());
                    if (previous != null && event.gameTime() > previous[3]) {
                        double dx = sample.x() - previous[0];
                        double dz = sample.z() - previous[2];
                        moving = dx * dx + dz * dz > 0.0004;
                    } else {
                        GhostState old = map.get(sample.uuid());
                        moving = old != null && old.moving();
                    }
                    lastSample.put(sample.uuid(),
                            new double[]{sample.x(), sample.y(), sample.z(), event.gameTime()});
                    map.put(sample.uuid(), new GhostState(sample.uuid(), sample.type(),
                            sample.x(), sample.y(), sample.z(), sample.yaw(), sample.pitch(),
                            moving, 0, 0, 0, null, poseMap.getOrDefault(sample.uuid(), 0)));
                    lastSeen.put(sample.uuid(), event.gameTime());
                }
                case ENTITY_SPAWN -> {
                    EventPayloads.EntityRef ref = EventPayloads.decodeEntityRef(event.data());
                    map.put(ref.uuid(), new GhostState(ref.uuid(), ref.type(),
                            event.x() + 0.5, event.y(), event.z() + 0.5, 0.0F, 0.0F,
                            false, 0, 0, 0, null, poseMap.getOrDefault(ref.uuid(), 0)));
                    lastSample.remove(ref.uuid());
                    lastSeen.put(ref.uuid(), event.gameTime());
                }
                case ENTITY_REMOVE -> {
                    EventPayloads.EntityRef ref = EventPayloads.decodeEntityRef(event.data());
                    clearGhost(map, lastSample, hurtAt, deathAt, attackAt, gearMap, poseMap, ref.uuid());
                }
                case ENTITY_DEATH -> {
                    EventPayloads.EntityRef ref = EventPayloads.decodeEntityRef(event.data());
                    if (map.containsKey(ref.uuid())) {
                        deathAt.putIfAbsent(ref.uuid(), event.gameTime());
                    } else {
                        clearGhost(map, lastSample, hurtAt, deathAt, attackAt, gearMap, poseMap, ref.uuid());
                    }
                }
                case ENTITY_HURT -> {
                    EventPayloads.Hurt hurt = EventPayloads.decodeHurt(event.data());
                    if (map.containsKey(hurt.target())) {
                        hurtAt.put(hurt.target(), event.gameTime());
                    }
                }
                case ENTITY_ATTACK -> {
                    EventPayloads.Attack attack = EventPayloads.decodeAttack(event.data());
                    if (attack.attacker() != null && map.containsKey(attack.attacker())) {
                        attackAt.put(attack.attacker(), event.gameTime());
                    }
                }
                case PLAYER_LEAVE_REGION -> {
                    // 兼容旧日志：旧版只在玩家离开区域时记录 PLAYER_LEAVE_REGION，
                    // 没有对应的 ENTITY_REMOVE，会让玩家幽灵一直留在最后采样位置。
                    clearGhost(map, lastSample, hurtAt, deathAt, attackAt, gearMap, poseMap,
                            EventPayloads.decodePlayerRegion(event.data()));
                }
                case PLAYER_EQUIPMENT -> {
                    EventPayloads.PlayerEquipment equipment =
                            EventPayloads.decodePlayerEquipment(event.data());
                    gearMap.put(equipment.player(),
                            new PlayerGear(equipment.playerName(), equipment.items(), equipment.counts(), equipment.tags()));
                    if (map.containsKey(equipment.player())) {
                        lastSeen.put(equipment.player(), event.gameTime());
                    }
                }
                case ENTITY_POSE -> {
                    EventPayloads.EntityPose pose = EventPayloads.decodeEntityPose(event.data());
                    poseMap.put(pose.player(), pose.flags());
                    if (map.containsKey(pose.player())) {
                        lastSeen.put(pose.player(), event.gameTime());
                    }
                }
                case PLAYER_USE_ITEM -> {
                    // 使用物品时手臂做一次挥动（与攻击挥臂共用 attackTicks 通路）。
                    EventPayloads.PlayerUseItem use = EventPayloads.decodePlayerUseItem(event.data());
                    if (map.containsKey(use.player())) {
                        attackAt.put(use.player(), event.gameTime());
                        useAt.put(use.player(), event.gameTime());
                        lastSeen.put(use.player(), event.gameTime());
                    }
                }
                case BLOCK_SET -> {
                    // 阶段 93：破坏/放置方块时也挥一下手臂（BLOCK_SET 里记录了 actor）。
                    EventPayloads.BlockSet change = EventPayloads.decodeBlockSet(event.data());
                    if (change.actor() != null && map.containsKey(change.actor())) {
                        attackAt.put(change.actor(), event.gameTime());
                        lastSeen.put(change.actor(), event.gameTime());
                    }
                }
                default -> {
                }
            }
        }
        List<GhostState> result = new ArrayList<>();
        long now = (long) Math.floor(time);
        for (GhostState ghost : map.values()) {
            Long seen = lastSeen.get(ghost.uuid());
            if (seen != null && now - seen > GHOST_STALE_TICKS) {
                continue;
            }
            int deathTicks = 0;
            Long death = deathAt.get(ghost.uuid());
            if (death != null) {
                long since = now - death;
                if (since > 20) {
                    continue;
                }
                deathTicks = (int) Math.max(1, Math.min(20, since + 1));
            }
            int hurtTicks = 0;
            Long hurt = hurtAt.get(ghost.uuid());
            if (hurt != null && deathTicks == 0) {
                long since = now - hurt;
                if (since >= 0 && since < 10) {
                    hurtTicks = (int) (10 - since);
                }
            }
            int attackTicks = 0;
            Long attack = attackAt.get(ghost.uuid());
            if (attack != null) {
                long since = now - attack;
                if (since >= 0 && since < 8) {
                    attackTicks = (int) (8 - since);
                }
            }
            int useTicks = 0;
            Long use = useAt.get(ghost.uuid());
            if (use != null) {
                long since = now - use;
                // 阶段 93：吃东西/喝药/用物品的举臂姿势，近似持续 32 tick（原版食物/药水使用时长）。
                if (since >= 0 && since < 32) {
                    useTicks = (int) (32 - since);
                }
            }
            double gx = ghost.x();
            double gy = ghost.y();
            double gz = ghost.z();
            float gyaw = ghost.yaw();
            float gpitch = ghost.pitch();
            double[] last = lastSample.get(ghost.uuid());
            double[] next = nextSample.get(ghost.uuid());
            if (last != null && next != null && next[3] > last[3] && next[3] - last[3] <= 40.0) {
                double alpha = (time - last[3]) / (next[3] - last[3]);
                if (alpha > 0.0 && alpha <= 1.0) {
                    gx = last[0] + (next[0] - last[0]) * alpha;
                    gy = last[1] + (next[1] - last[1]) * alpha;
                    gz = last[2] + (next[2] - last[2]) * alpha;
                    gyaw = ghost.yaw() + (float) ((((next[4] - ghost.yaw()) % 360 + 540) % 360 - 180) * alpha);
                    gpitch = ghost.pitch() + (float) ((next[5] - ghost.pitch()) * alpha);
                }
            }
            result.add(new GhostState(ghost.uuid(), ghost.type(), gx, gy, gz, gyaw, gpitch,
                    ghost.moving() && deathTicks == 0,
                    hurtTicks, deathTicks, attackTicks,
                    "minecraft:player".equals(ghost.type()) ? gearMap.get(ghost.uuid()) : null,
                    poseMap.getOrDefault(ghost.uuid(), 0), useTicks));
        }
        return result;
    }

    /** 阶段 72：带缓存的幽灵重建（按 time 精确命中；按 tick 时间取用）。 */
    public List<GhostState> ghostsAt(double time) {
        if (Math.abs(time - this.ghostCacheTimeA) < 1e-6) {
            return this.ghostCacheA == null ? new ArrayList<>() : this.ghostCacheA;
        }
        if (Math.abs(time - this.ghostCacheTimeB) < 1e-6) {
            return this.ghostCacheB == null ? new ArrayList<>() : this.ghostCacheB;
        }
        List<GhostState> computed = reconstructEntities(time);
        this.ghostCacheTimeB = this.ghostCacheTimeA;
        this.ghostCacheB = this.ghostCacheA;
        this.ghostCacheTimeA = time;
        this.ghostCacheA = computed;
        return computed;
    }

    /**
     * 阶段 72：渲染用幽灵列表——播放时在 tick 时间 t 与 t+step 两份重建结果之间按 partialTick 线性插值，
     * 让幽灵像正常实体一样按帧率平滑移动（不再每 tick 跳一下/一闪一闪）。
     */
    public List<GhostState> ghostsForRender(float partialTick) {
        double t = this.playhead;
        if (!this.active || !this.playing) {
            return ghostsAt(t);
        }
        double step = this.reverse ? -this.speed : this.speed;
        double alpha = Math.max(0.0, Math.min(1.0, partialTick));
        List<GhostState> from = ghostsAt(t);
        if (alpha <= 0.0 || from.isEmpty()) {
            return from;
        }
        List<GhostState> to = ghostsAt(t + step);
        if (to.isEmpty()) {
            return from;
        }
        Map<UUID, GhostState> toById = new HashMap<>();
        for (GhostState ghost : to) {
            toById.put(ghost.uuid(), ghost);
        }
        List<GhostState> mixed = new ArrayList<>(from.size());
        for (GhostState a0 : from) {
            GhostState a1 = toById.get(a0.uuid());
            if (a1 == null) {
                mixed.add(a0);
                continue;
            }
            double x = a0.x() + (a1.x() - a0.x()) * alpha;
            double y = a0.y() + (a1.y() - a0.y()) * alpha;
            double z = a0.z() + (a1.z() - a0.z()) * alpha;
            float yaw = a0.yaw() + (float) ((((a1.yaw() - a0.yaw()) % 360 + 540) % 360 - 180) * alpha);
            float pitch = a0.pitch() + (a1.pitch() - a0.pitch()) * (float) alpha;
            mixed.add(new GhostState(a0.uuid(), a0.type(), x, y, z, yaw, pitch, a0.moving(),
                    a0.hurtTicks(), a0.deathTicks(), a0.attackTicks(), a0.gear(), a0.poseFlags(),
                    a0.useTicks()));
        }
        return mixed;
    }

    private static void clearGhost(Map<UUID, GhostState> map, Map<UUID, double[]> lastSample,
                                   Map<UUID, Long> hurtAt, Map<UUID, Long> deathAt, Map<UUID, Long> attackAt,
                                   Map<UUID, PlayerGear> gearMap, Map<UUID, Integer> poseMap,
                                   UUID uuid) {
        map.remove(uuid);
        lastSample.remove(uuid);
        hurtAt.remove(uuid);
        deathAt.remove(uuid);
        attackAt.remove(uuid);
        gearMap.remove(uuid);
        poseMap.remove(uuid);
    }

    public void clear() {
        if (this == INSTANCE) {
            ReplayResumeState.clearAll();
        }
        this.active = false;
        this.metaReceived = false;
        this.playing = false;
        this.reverse = false;
        this.events = new ArrayList<>();
        this.coverage = new ArrayList<>();
        this.chunkCoverage = new ArrayList<>();
        this.snapshots = new ArrayList<>();
        this.bookmarks = new ArrayList<>();
        this.analysisLines = new ArrayList<>();
        this.analysisKind = 0;
        this.analysisRegionId = 0L;
        this.highlights = new ArrayList<>();
        this.highlightEnabled = true;
        this.analysisMarkA = -1L;
        this.analysisMarkB = -1L;
        // 方块/实体透明度与玩家轮廓属于客户端显示偏好，退出回放时保留（本次游戏会话内有效）。
        this.chunks = null;
        this.receivedChunks = 0;
        this.snapshotData.clear();
        this.pendingSnapshots.clear();
        this.cachedDiffs = new ArrayList<>();
        this.diffTime = Double.NaN;
        this.diffBaseGameTime = -1L;
        this.diffStates = null;
        this.diffEventIndex = 0;
        this.diffByPos.clear();
        this.ghostCacheTimeA = Double.NaN;
        this.ghostCacheA = null;
        this.ghostCacheTimeB = Double.NaN;
        this.ghostCacheB = null;
        this.projectionActive = false;
        this.projectionRadius = 0.0;
        this.projectionAlphaScale = 1.0F;
        this.projectionOnly = false;
        this.pendingProjectionPlayhead = Double.NaN;
    }

    public void setProjection(boolean active, double x, double y, double z, int radius, int alphaPercent) {
        this.projectionActive = active;
        if (active) {
            this.projectionX = x;
            this.projectionY = y;
            this.projectionZ = z;
            this.projectionRadius = Math.max(0, radius);
            this.projectionAlphaScale = Math.max(0.05F, Math.min(1.0F, alphaPercent / 100.0F));
        } else {
            this.projectionRadius = 0.0;
            this.projectionAlphaScale = 1.0F;
            this.hasProjectionCenter = false;
            this.projRangeMinX = 0;
            this.projRangeMinY = 0;
            this.projRangeMinZ = 0;
            this.projRangeMaxX = 0;
            this.projRangeMaxY = 0;
            this.projRangeMaxZ = 0;
            this.projectionOnly = false;
            this.pendingProjectionPlayhead = Double.NaN;
        }
    }

    /**
     * 阶段 71：被动投影——投影器开启（或玩家走近投影器）时客户端只加载历史数据并在世界里显示，
     * 不打开回放终端、不接管镜头/输入；播放进度由服务器的 ProjectionStatePacket 驱动并循环。
     */
    public void startProjection(long regionId) {
        if (!this.projectionActive) {
            return;
        }
        // 玩家正开着回放终端（看回放/同步房间）时不把终端抢成被动投影。
        if (Minecraft.getInstance().screen instanceof com.feiyu.chronoecho.client.screen.ReplayScreen) {
            return;
        }
        if (this.projectionOnly && this.active && this.metaReceived && this.regionId == regionId) {
            return;
        }
        if (this.projectionOnly && this.regionId == regionId
                && System.currentTimeMillis() - this.historyRequestAtMs < 1500L) {
            return;
        }
        this.projectionOnly = true;
        // 阶段 75：被动投影控制器不再动回放终端的镜头状态（多投影各自独立）。
        requestHistory(regionId, 0L, Long.MAX_VALUE);
    }

    public void setProjectionOnly(boolean projectionOnly) {
        this.projectionOnly = projectionOnly;
        if (!projectionOnly) {
            this.pendingProjectionPlayhead = Double.NaN;
        }
    }

    public boolean isProjectionOnly() {
        return this.projectionOnly;
    }

    /** 服务器广播的投影播放进度（每 10 tick 一次；两次之间本地按 1× 推进）。 */
    public void onProjectionState(long regionId, double playhead) {
        onProjectionState(regionId, playhead, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, false);
    }

    public void onProjectionState(long regionId, double playhead, int centerX, int centerY, int centerZ) {
        onProjectionState(regionId, playhead, centerX, centerY, centerZ, false);
    }

    public void onProjectionState(long regionId, double playhead, int centerX, int centerY, int centerZ,
                                  boolean reverse) {
        if (!this.projectionActive || !this.projectionOnly) {
            return;
        }
        this.pendingProjectionPlayhead = playhead;
        if (centerX != Integer.MIN_VALUE) {
            this.hasProjectionCenter = true;
            this.projectionCenterX = centerX + 0.5;
            this.projectionCenterY = centerY + 0.5;
            this.projectionCenterZ = centerZ + 0.5;
        }
        if (!this.metaReceived || this.regionId != regionId) {
            return;
        }
        double previous = this.playhead;
        if (playhead > this.to + 1.0 && this.to > 0) {
            // 服务器播放时间超出本地已加载窗口（例如服务器重启后重新起播）：限速重新请求历史延长窗口。
            // 阶段 72：正常循环不再触发重新请求（循环终点固定，客户端窗口覆盖整轮），避免每次回绕都清空重建造成闪断。
            long nowMs = System.currentTimeMillis();
            if (nowMs - this.lastProjectionRequestMs > 3000L && nowMs - this.historyRequestAtMs > 1500L) {
                this.lastProjectionRequestMs = nowMs;
                requestHistory(this.regionId, 0L, Long.MAX_VALUE);
            }
        }
        this.playhead = Math.max(this.from, Math.min(this.to, playhead));
        this.playing = true;
        // 阶段 92：倒放投影——客户端本地也按 -1 tick/tick 往回走。
        this.reverse = reverse;
        this.speed = 1.0;
    }

    /** 阶段 80：整区域重建状态（读当前 playhead，内部会先确保 getBlockDiffs 已更新）。-1 = 未知。 */
    public int[] getFullStates() {
        getBlockDiffs();
        return this.diffStates;
    }

    public int fullMinX() { return this.diffMinX; }
    public int fullMinY() { return this.diffMinY; }
    public int fullMinZ() { return this.diffMinZ; }
    public int fullSizeX() { return this.diffSizeX; }
    public int fullSizeY() { return this.diffSizeY; }
    public int fullSizeZ() { return this.diffSizeZ; }

    /**
     * 阶段 81：被动投影一律以“当前打开的投影仪”为中心——返回把区域中心（录制位置）搬到投影仪中心的平移量（方块对齐）。
     * 非被动投影（回放终端）返回 0，仍在记录原地显示。
     */
    public double[] projectionOffset() {
        if (!this.projectionActive || !this.projectionOnly) {
            return new double[]{0.0, 0.0, 0.0};
        }
        // 阶段 87：按“正在显示的内容（快照边界中心）→ 投影仪中心”平移；记录范围改了以后由服务器触发重播，
        // 客户端重新拉 meta/快照 → 内容是新区间的历史、按新边界居中。
        double cx;
        double cy;
        double cz;
        int[] states = getFullStates();
        if (states != null && this.diffSizeX > 0 && this.diffSizeY > 0 && this.diffSizeZ > 0) {
            cx = this.diffMinX + this.diffSizeX / 2.0;
            cy = this.diffMinY + this.diffSizeY / 2.0;
            cz = this.diffMinZ + this.diffSizeZ / 2.0;
        } else if (this.hasProjectionCenter) {
            cx = this.projectionCenterX;
            cy = this.projectionCenterY;
            cz = this.projectionCenterZ;
        } else {
            return new double[]{0.0, 0.0, 0.0};
        }
        // 阶段 89：设了投影范围（紫色框）时按“记录时在正方体里的位置”对齐——
        // 内容（快照）的最小角 → 投影范围的最小角（相对位置一致；超出范围的部分由 isWithinProjection 裁掉）。
        // 没设置投影范围时，内容居中到投影仪。
        int[] fullStates = getFullStates();
        if (hasProjectionRange() && fullStates != null && this.diffSizeX > 0 && this.diffSizeY > 0
                && this.diffSizeZ > 0) {
            return new double[]{
                    projRangeMinX - this.diffMinX,
                    projRangeMinY - this.diffMinY,
                    projRangeMinZ - this.diffMinZ
            };
        }
        double[] target = projectionTarget();
        return new double[]{
                Math.round(target[0] - cx),
                Math.round(target[1] - cy),
                Math.round(target[2] - cz)
        };
    }

    public boolean isProjectionActive() { return projectionActive; }
    public double getProjectionX() { return projectionX; }
    public double getProjectionY() { return projectionY; }
    public double getProjectionZ() { return projectionZ; }
    public double getProjectionRadius() { return projectionRadius; }
    public float getProjectionAlphaScale() { return projectionAlphaScale; }

    /** 阶段 85：投影范围立方体（紫框）。min==max 表示未设置。 */
    private boolean hasProjectionCenter;
    private double projectionCenterX;
    private double projectionCenterY;
    private double projectionCenterZ;
    private int projRangeMinX;
    private int projRangeMinY;
    private int projRangeMinZ;
    private int projRangeMaxX;
    private int projRangeMaxY;
    private int projRangeMaxZ;

    public void setProjectionRange(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        this.projRangeMinX = minX;
        this.projRangeMinY = minY;
        this.projRangeMinZ = minZ;
        this.projRangeMaxX = maxX;
        this.projRangeMaxY = maxY;
        this.projRangeMaxZ = maxZ;
    }

    public boolean hasProjectionRange() {
        return projRangeMaxX > projRangeMinX || projRangeMaxY > projRangeMinY || projRangeMaxZ > projRangeMinZ;
    }

    /**
     * 阶段 88：投影的落点（中心）——设置了投影范围（紫色立方体）时投影以该立方体中心为中心；
     * 没设置时以投影仪为中心。
     */
    public double[] projectionTarget() {
        if (hasProjectionRange()) {
            return new double[]{
                    (projRangeMinX + projRangeMaxX + 1) / 2.0,
                    (projRangeMinY + projRangeMaxY + 1) / 2.0,
                    (projRangeMinZ + projRangeMaxZ + 1) / 2.0
            };
        }
        return new double[]{this.projectionX, this.projectionY, this.projectionZ};
    }

    /** 幽灵/方块过滤：是否在投影显示半径内（半径 0 表示整个区域，不过滤）+ 是否在投影范围立方体内。 */
    public boolean isWithinProjection(double x, double y, double z) {
        if (!this.projectionActive) {
            return true;
        }
        if (hasProjectionRange()) {
            if (x < projRangeMinX || x > projRangeMaxX + 1.0
                    || y < projRangeMinY || y > projRangeMaxY + 1.0
                    || z < projRangeMinZ || z > projRangeMaxZ + 1.0) {
                return false;
            }
        }
        if (this.projectionRadius <= 0.0) {
            return true;
        }
        double[] target = projectionTarget();
        double dx = x - target[0];
        double dy = y - target[1];
        double dz = z - target[2];
        return dx * dx + dy * dy + dz * dz <= this.projectionRadius * this.projectionRadius;
    }

    public void onSnapshotData(SnapshotDataPacket packet) {
        if (packet.regionId != this.regionId) {
            return;
        }
        this.pendingSnapshots.remove(packet.gameTime);
        if (packet.data.length == 0) {
            return;
        }
        try {
            SnapshotData data = SnapshotStore.read(packet.data);
            this.snapshotData.put(data.gameTime, data);
            this.diffTime = Double.NaN;
        } catch (IOException ignored) {
            // 损坏快照按“无快照”处理
        }
    }

    private void requestSnapshotIfNeeded(double time) {
        SnapshotInfo best = null;
        for (SnapshotInfo info : this.snapshots) {
            if (info.gameTime() <= time && (best == null || info.gameTime() > best.gameTime())) {
                best = info;
            }
        }
        if (best == null) {
            return;
        }
        long gameTime = best.gameTime();
        if (this.snapshotData.containsKey(gameTime) || this.pendingSnapshots.contains(gameTime)) {
            return;
        }
        this.pendingSnapshots.add(gameTime);
        NetworkHandler.sendToServer(new SnapshotRequestPacket(this.regionId, gameTime));
    }

    /** 阶段 60：time 之前最近一次快照的信息（不触发加载）；没有则 null。 */
    public SnapshotInfo baseSnapshotInfo(double time) {
        SnapshotInfo best = null;
        for (SnapshotInfo info : this.snapshots) {
            if (info.gameTime() <= time && (best == null || info.gameTime() > best.gameTime())) {
                best = info;
            }
        }
        return best;
    }

    /** 阶段 60：基础快照数据（已加载）；没有/未加载则 null（不触发加载）。 */
    public SnapshotData baseSnapshotAt(double time) {
        SnapshotInfo info = baseSnapshotInfo(time);
        return info == null ? null : this.snapshotData.get(info.gameTime());
    }

    /** 阶段 60：确保 time 的基础快照已被请求（快照内容界面用；幂等）。 */
    public void ensureSnapshotFor(double time) {
        this.requestSnapshotIfNeeded(time);
    }

    /**
     * 以“playhead 之前最近的快照”为基线，应用其后的 BLOCK_SET 事件，再与客户端当前世界比较，
     * 返回需要叠画的历史方块差异（不改真实世界）。
     */
    public List<BlockDiff> getBlockDiffs() {
        double time = this.playhead;
        if (!Double.isNaN(this.diffTime) && Math.abs(this.diffTime - time) < 1e-9) {
            return this.cachedDiffs;
        }
        double previousTime = this.diffTime;
        this.requestSnapshotIfNeeded(time);
        SnapshotData base = null;
        for (SnapshotInfo info : this.snapshots) {
            if (info.gameTime() > time) {
                continue;
            }
            SnapshotData data = this.snapshotData.get(info.gameTime());
            if (data != null && (base == null || data.gameTime > base.gameTime)) {
                base = data;
            }
        }
        if (base == null) {
            this.diffTime = time;
            this.cachedDiffs = new ArrayList<>();
            return this.cachedDiffs;
        }
        int sizeX = base.maxX - base.minX + 1;
        int sizeY = base.maxY - base.minY + 1;
        int sizeZ = base.maxZ - base.minZ + 1;
        if (sizeX <= 0 || sizeY <= 0 || sizeZ <= 0) {
            this.diffTime = time;
            this.cachedDiffs = new ArrayList<>();
            return this.cachedDiffs;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            this.diffTime = time;
            return this.cachedDiffs;
        }
        // 阶段 72：增量更新。播放时间只向前走一小段（且基础快照/区域尺寸都没变）时，
        // 只把这一小段时间里新出现的 BLOCK_SET 事件套到已有的 diffStates 上并只重判被改的方块，
        // 不再每 tick 对整个区域做一次全量重算（被动投影一直在播放 → 原来每秒 20 次全区域扫描会掉帧）。
        boolean sameBase = this.diffBaseGameTime == base.gameTime
                && this.diffStates != null && this.diffStates.length == base.states.length
                && this.diffMinX == base.minX && this.diffMinY == base.minY && this.diffMinZ == base.minZ
                && this.diffSizeX == sizeX && this.diffSizeY == sizeY && this.diffSizeZ == sizeZ;
        boolean forwardSmall = sameBase && !Double.isNaN(previousTime) && time >= previousTime
                && (time - previousTime) < 400.0;
        if (forwardSmall) {
            int i = this.diffEventIndex;
            for (; i < this.events.size(); i++) {
                ChronoEvent event = this.events.get(i);
                if (event.gameTime() > time) {
                    break;
                }
                if (event.gameTime() <= this.diffBaseGameTime || event.type() != EventType.BLOCK_SET) {
                    continue;
                }
                int lx = event.x() - this.diffMinX;
                int ly = event.y() - this.diffMinY;
                int lz = event.z() - this.diffMinZ;
                if (lx < 0 || lx >= this.diffSizeX || ly < 0 || ly >= this.diffSizeY || lz < 0 || lz >= this.diffSizeZ) {
                    continue;
                }
                int index = (lx * this.diffSizeZ + lz) * this.diffSizeY + ly;
                if (index < 0 || index >= this.diffStates.length) {
                    continue;
                }
                EventPayloads.BlockSet change;
                try {
                    change = EventPayloads.decodeBlockSet(event.data());
                } catch (RuntimeException e) {
                    continue;
                }
                this.diffStates[index] = change.newStateId();
                updateDiffAt(mc, index);
            }
            this.diffEventIndex = i;
            this.cachedDiffs = diffList();
            this.diffTime = time;
            return this.cachedDiffs;
        }
        // 全量重建（首次/回退/基础快照变化/大幅跳转）。
        this.diffBaseGameTime = base.gameTime;
        this.diffMinX = base.minX;
        this.diffMinY = base.minY;
        this.diffMinZ = base.minZ;
        this.diffSizeX = sizeX;
        this.diffSizeY = sizeY;
        this.diffSizeZ = sizeZ;
        int[] states = base.states.clone();
        this.diffStates = states;
        this.diffByPos.clear();
        int eventIndex = 0;
        for (; eventIndex < this.events.size(); eventIndex++) {
            ChronoEvent event = this.events.get(eventIndex);
            if (event.gameTime() > time) {
                break;
            }
            if (event.gameTime() <= base.gameTime || event.type() != EventType.BLOCK_SET) {
                continue;
            }
            EventPayloads.BlockSet change;
            try {
                change = EventPayloads.decodeBlockSet(event.data());
            } catch (RuntimeException e) {
                continue;
            }
            int lx = event.x() - base.minX;
            int ly = event.y() - base.minY;
            int lz = event.z() - base.minZ;
            if (lx < 0 || lx >= sizeX || ly < 0 || ly >= sizeY || lz < 0 || lz >= sizeZ) {
                continue;
            }
            int index = (lx * sizeZ + lz) * sizeY + ly;
            if (index >= 0 && index < states.length) {
                states[index] = change.newStateId();
            }
        }
        this.diffEventIndex = eventIndex;
        for (int i = 0; i < states.length; i++) {
            int stateId = states[i];
            if (stateId < 0) {
                continue;
            }
            int yLocal = i % sizeY;
            int rest = i / sizeY;
            int zLocal = rest % sizeZ;
            int xLocal = rest / sizeZ;
            BlockPos pos = new BlockPos(base.minX + xLocal, base.minY + yLocal, base.minZ + zLocal);
            if (!mc.level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
                continue;
            }
            if (Block.BLOCK_STATE_REGISTRY.getId(mc.level.getBlockState(pos)) == stateId) {
                continue;
            }
            BlockState historical = Block.BLOCK_STATE_REGISTRY.byId(stateId);
            if (historical == null) {
                continue;
            }
            this.diffByPos.put(pos, historical);
            if (this.diffByPos.size() >= 8192) {
                break;
            }
        }
        this.cachedDiffs = diffList();
        this.diffTime = time;
        return this.cachedDiffs;
    }

    /**
     * 阶段 99：重建 time 时刻的方块实体数据（pos -> NBT 字节）。
     * 基线来自录制的 BE_SET 事件；方块被替换/破坏（BLOCK_SET）则清掉该位置；之后的新 BE_SET 再补上。
     */
    public Map<BlockPos, byte[]> blockEntitiesAt(double time) {
        Map<BlockPos, byte[]> map = new LinkedHashMap<>();
        for (ChronoEvent event : this.events) {
            if (event.gameTime() > time) {
                break;
            }
            if (event.type() == EventType.BE_SET) {
                try {
                    EventPayloads.BeSet be = EventPayloads.decodeBeSet(event.data());
                    BlockPos pos = BlockPos.of(be.pos());
                    if (be.nbt().length == 0) {
                        map.remove(pos);
                    } else {
                        map.put(pos, be.nbt());
                    }
                } catch (RuntimeException ignored) {
                }
            } else if (event.type() == EventType.BLOCK_SET) {
                map.remove(new BlockPos(event.x(), event.y(), event.z()));
            }
        }
        return map;
    }

    private double ghostNbtCacheTime = Double.NaN;
    private Map<UUID, byte[]> ghostNbtCache = new HashMap<>();

    /**
     * 阶段 99：某实体在 time 时刻最新的 NBT（去掉位置/运动等易变字段）——模组实体的自定义状态。
     * 回放/投影的幽灵实体会用 {@code entity.load(nbt)} 还原它（缩放、充能、动画态……）。
     */
    public byte[] ghostNbtAt(UUID uuid, double time) {
        if (Double.isNaN(this.ghostNbtCacheTime) || Math.abs(this.ghostNbtCacheTime - time) > 0.001) {
            Map<UUID, byte[]> map = new HashMap<>();
            for (ChronoEvent event : this.events) {
                if (event.gameTime() > time) {
                    break;
                }
                if (event.type() == EventType.ENTITY_NBT) {
                    try {
                        EventPayloads.EntityNbt nbt = EventPayloads.decodeEntityNbt(event.data());
                        map.put(nbt.uuid(), nbt.nbt());
                    } catch (RuntimeException ignored) {
                    }
                }
            }
            this.ghostNbtCache = map;
            this.ghostNbtCacheTime = time;
        }
        return this.ghostNbtCache.get(uuid);
    }

    private List<BlockDiff> diffList() {
        List<BlockDiff> list = new ArrayList<>(this.diffByPos.size());
        for (Map.Entry<BlockPos, BlockState> entry : this.diffByPos.entrySet()) {
            list.add(new BlockDiff(entry.getKey(), entry.getValue()));
        }
        return list;
    }

    /** 阶段 72：增量路径里只重判被事件改到的那个方块（历史状态 vs 当前世界）。 */
    private void updateDiffAt(Minecraft mc, int index) {
        int stateId = this.diffStates[index];
        int yLocal = index % this.diffSizeY;
        int rest = index / this.diffSizeY;
        int zLocal = rest % this.diffSizeZ;
        int xLocal = rest / this.diffSizeZ;
        BlockPos pos = new BlockPos(this.diffMinX + xLocal, this.diffMinY + yLocal, this.diffMinZ + zLocal);
        if (stateId < 0) {
            this.diffByPos.remove(pos);
            return;
        }
        if (!mc.level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
            this.diffByPos.remove(pos);
            return;
        }
        if (Block.BLOCK_STATE_REGISTRY.getId(mc.level.getBlockState(pos)) == stateId) {
            this.diffByPos.remove(pos);
            return;
        }
        BlockState historical = Block.BLOCK_STATE_REGISTRY.byId(stateId);
        if (historical == null) {
            this.diffByPos.remove(pos);
            return;
        }
        if (this.diffByPos.size() < 16384 || this.diffByPos.containsKey(pos)) {
            this.diffByPos.put(pos, historical);
        }
    }

    public void togglePlaying() {
        if (this.active) {
            this.playing = !this.playing;
        }
    }

    public void toggleReverse() {
        this.reverse = !this.reverse;
    }

    /** 跳到当前 playhead 之前/之后最近的一个事件时间点。 */
    public void stepToEvent(int direction) {
        double time = this.playhead;
        Double target = null;
        if (direction > 0) {
            for (ChronoEvent event : this.events) {
                if (event.gameTime() > time) {
                    target = (double) event.gameTime();
                    break;
                }
            }
        } else {
            for (int i = this.events.size() - 1; i >= 0; i--) {
                if (this.events.get(i).gameTime() < time) {
                    target = (double) this.events.get(i).gameTime();
                    break;
                }
            }
        }
        if (target != null) {
            setPlayhead(target);
        }
    }

    public void cycleSpeed() {
        int index = 0;
        for (int i = 0; i < SPEEDS.length; i++) {
            if (Math.abs(SPEEDS[i] - this.speed) < 1e-6) {
                index = i;
            }
        }
        this.speed = SPEEDS[(index + 1) % SPEEDS.length];
    }

    public void setPlayhead(double time) {
        double clamped = Math.max(this.from, Math.min(this.to, time));
        this.playhead = clamped;
        this.diffTime = Double.NaN;
    }

    /**
     * 该时间点是否处于已确认的覆盖区间内（缺口内不显示重建结果，避免伪装成连续历史）。
     */
    public boolean isTimeCovered(double time) {
        for (CoverageSpan span : this.coverage) {
            if (time >= span.start() && time <= span.end()) {
                return true;
            }
        }
        return false;
    }

    /** 阶段 69：是否收到按区块覆盖信息（旧数据没有 → 回放按区域级整段隐藏）。 */
    public boolean hasChunkCoverage() {
        return !this.chunkCoverage.isEmpty();
    }

    /**
     * 阶段 69：按区块判断覆盖——区域级已覆盖直接为真；否则看该方块所在区块是否有覆盖区间包含 time。
     */
    public boolean isChunkCovered(double x, double z, double time) {
        if (isTimeCovered(time)) {
            return true;
        }
        int cx = ((int) Math.floor(x)) >> 4;
        int cz = ((int) Math.floor(z)) >> 4;
        for (com.feiyu.chronoecho.history.HistoryTypes.ChunkCoverageSpan span : this.chunkCoverage) {
            if (span.chunkX() == cx && span.chunkZ() == cz && time >= span.start() && time <= span.end()) {
                return true;
            }
        }
        return false;
    }

    /** 阶段 69：当前时间是否有任意区块处于覆盖中（界面提示用）。 */
    public boolean anyChunkCoveredAt(double time) {
        if (isTimeCovered(time)) {
            return true;
        }
        for (com.feiyu.chronoecho.history.HistoryTypes.ChunkCoverageSpan span : this.chunkCoverage) {
            if (time >= span.start() && time <= span.end()) {
                return true;
            }
        }
        return false;
    }

    public void step(double delta) {
        setPlayhead(this.playhead + delta);
    }

    public boolean isActive() { return active; }
    public boolean isMetaReceived() { return metaReceived; }
    public long getRegionId() { return regionId; }
    public String getDimension() { return dimension; }
    public long getFrom() { return from; }
    public long getTo() { return to; }
    public double getPlayhead() { return playhead; }
    public boolean isPlaying() { return playing; }
    public boolean isReverse() { return reverse; }
    public List<BookmarkInfo> getBookmarks() { return bookmarks; }
    public void setBookmarks(List<BookmarkInfo> bookmarks) {
        this.bookmarks = new ArrayList<>(bookmarks);
    }

    public void setAnalysis(int kind, long regionId, List<String> lines,
                            List<AnalysisResponsePacket.HighlightBox> highlights) {
        this.analysisKind = kind;
        this.analysisRegionId = regionId;
        this.analysisLines = new ArrayList<>(lines);
        this.highlights = new ArrayList<>(highlights);
    }

    public List<String> getAnalysisLines() { return analysisLines; }
    public int getAnalysisKind() { return analysisKind; }
    public long getAnalysisRegionId() { return analysisRegionId; }
    public List<AnalysisResponsePacket.HighlightBox> getHighlights() { return highlights; }
    public boolean isHighlightEnabled() { return highlightEnabled; }
    public void toggleHighlights() { this.highlightEnabled = !this.highlightEnabled; }
    public long getAnalysisMarkA() { return analysisMarkA; }
    public long getAnalysisMarkB() { return analysisMarkB; }
    public void setAnalysisMarkA(long time) { this.analysisMarkA = time; }
    public void setAnalysisMarkB(long time) { this.analysisMarkB = time; }
    public void clearAnalysisMarks() { this.analysisMarkA = -1L; this.analysisMarkB = -1L; }
    public float getBlockAlpha() { return OVERLAY_ALPHAS[blockAlphaIndex]; }
    public void cycleBlockAlpha() { blockAlphaIndex = (blockAlphaIndex + 1) % OVERLAY_ALPHAS.length; }
    public float getEntityAlpha() { return OVERLAY_ALPHAS[entityAlphaIndex]; }
    public void cycleEntityAlpha() { entityAlphaIndex = (entityAlphaIndex + 1) % OVERLAY_ALPHAS.length; }
    public boolean isPlayerOutlineEnabled() { return playerOutlineEnabled; }
    public void togglePlayerOutline() { playerOutlineEnabled = !playerOutlineEnabled; }
    public float[] getOutlineColor() { return OUTLINE_COLORS[outlineColorIndex]; }
    public String getOutlineColorKey() { return OUTLINE_COLOR_KEYS[outlineColorIndex]; }
    public void cycleOutlineColor() { outlineColorIndex = (outlineColorIndex + 1) % OUTLINE_COLORS.length; }
    public int getOutlineIntensity() { return outlineIntensity; }
    public void cycleOutlineIntensity() { outlineIntensity = outlineIntensity >= 3 ? 1 : outlineIntensity + 1; }
    public double getSpeed() { return speed; }
    public boolean isTruncated() { return truncated; }
    public List<ChronoEvent> getEvents() { return events; }
    public List<CoverageSpan> getCoverage() { return coverage; }
    public List<SnapshotInfo> getSnapshots() { return snapshots; }
}
