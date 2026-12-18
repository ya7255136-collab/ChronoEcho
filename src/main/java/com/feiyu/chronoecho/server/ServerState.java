package com.feiyu.chronoecho.server;

import com.feiyu.chronoecho.capture.BlockStateTracker;
import com.feiyu.chronoecho.capture.AdapterSampler;
import com.feiyu.chronoecho.capture.BlockEntitySampler;
import com.feiyu.chronoecho.capture.EntitySampler;
import com.feiyu.chronoecho.event.ChronoEvent;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.event.recorder.BlockRecorder;
import com.feiyu.chronoecho.event.recorder.ContainerRecorder;
import com.feiyu.chronoecho.event.recorder.EntityRecorder;
import com.feiyu.chronoecho.event.recorder.EnvironmentRecorder;
import com.feiyu.chronoecho.event.recorder.ItemRecorder;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.region.RegionSavedData;
import java.nio.file.Path;
import com.feiyu.chronoecho.region.RegionState;
import com.feiyu.chronoecho.snapshot.SnapshotService;
import com.feiyu.chronoecho.storage.EventLogService;
import com.feiyu.chronoecho.storage.StorageQuota;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class ServerState {
    private static final Logger LOGGER = LogManager.getLogger("ChronoEcho");
    private static final Map<MinecraftServer, ServerState> BY_SERVER = new IdentityHashMap<>();

    private final MinecraftServer server;
    private final RegionSavedData regions;
    private final EventLogService logs;
    private final Path dataDir;
    private final BlockStateTracker blockTracker = new BlockStateTracker();
    private final Map<UUID, Set<Long>> playerRegions = new HashMap<>();
    private final BlockRecorder blockRecorder;
    private final EntitySampler entitySampler;
    private final EntityRecorder entityRecorder;
    private final ItemRecorder itemRecorder;
    private final ContainerRecorder containerRecorder;
    private final AdapterSampler adapterSampler;
    private final BlockEntitySampler blockEntitySampler;
    private final EnvironmentRecorder environmentRecorder;
    private final CoverageTracker coverage;
    private final SnapshotService snapshots;
    private final StorageQuota quota;
    private final ProjectionManager projections;
    private final Map<UUID, Deque<Long>> historyRequestTimes = new HashMap<>();

    private ServerState(MinecraftServer server) {
        this.server = server;
        this.regions = RegionSavedData.get(server);
        this.dataDir = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("chronoecho");
        this.logs = new EventLogService(dataDir);
        this.blockRecorder = new BlockRecorder(this);
        this.entitySampler = new EntitySampler(this);
        this.entityRecorder = new EntityRecorder(this);
        this.itemRecorder = new ItemRecorder(this);
        this.containerRecorder = new ContainerRecorder(this);
        this.adapterSampler = new AdapterSampler(this);
        this.blockEntitySampler = new BlockEntitySampler(this);
        this.environmentRecorder = new EnvironmentRecorder(this);
        this.coverage = new CoverageTracker(this);
        this.snapshots = new SnapshotService(this);
        this.quota = new StorageQuota(this);
        this.projections = new ProjectionManager(this, dataDir);
    }

    public static synchronized ServerState create(MinecraftServer server) {
        ServerState state = new ServerState(server);
        BY_SERVER.put(server, state);
        return state;
    }

    public static synchronized ServerState get(MinecraftServer server) {
        return BY_SERVER.computeIfAbsent(server, ServerState::new);
    }

    public static synchronized ServerState getIfPresent(MinecraftServer server) {
        return server == null ? null : BY_SERVER.get(server);
    }

    public static synchronized void shutdown(MinecraftServer server) {
        ServerState state = BY_SERVER.remove(server);
        if (state != null) {
            state.projections.saveNow();
            state.coverage.onServerStopping();
            state.adapterSampler.clear();
            state.blockEntitySampler.clear();
            state.snapshots.close();
            state.logs.close();
        }
    }

    public MinecraftServer server() { return server; }
    public RegionSavedData regions() { return regions; }
    public EventLogService logs() { return logs; }
    public Path dataDir() { return dataDir; }
    public BlockStateTracker blockTracker() { return blockTracker; }
    public Map<UUID, Set<Long>> playerRegions() { return playerRegions; }
    public BlockRecorder blockRecorder() { return blockRecorder; }
    public EntitySampler entitySampler() { return entitySampler; }
    public EntityRecorder entityRecorder() { return entityRecorder; }
    public ItemRecorder itemRecorder() { return itemRecorder; }
    public ContainerRecorder containerRecorder() { return containerRecorder; }
    public AdapterSampler adapterSampler() { return adapterSampler; }
    public BlockEntitySampler blockEntitySampler() { return blockEntitySampler; }
    public EnvironmentRecorder environmentRecorder() { return environmentRecorder; }
    public CoverageTracker coverage() { return coverage; }
    public SnapshotService snapshots() { return snapshots; }
    public StorageQuota quota() { return quota; }
    public ProjectionManager projections() { return projections; }

    public long gameTime() {
        return server.overworld().getGameTime();
    }

    public void tick() {
        coverage.tick();
        entitySampler.tick();
        adapterSampler.tick();
        blockEntitySampler.tick();
        snapshots.tick();
        quota.tick();
        projections.tick();
        handleIoOverload();
    }

    /**
     * 历史/快照请求限流：每个玩家在配置时间窗内最多允许固定次数请求。
     */
    public boolean allowHistoryRequest(ServerPlayer player) {
        long now = gameTime();
        long window = com.feiyu.chronoecho.config.ChronoConfig.SERVER.historyRequestWindowTicks.get();
        int max = com.feiyu.chronoecho.config.ChronoConfig.SERVER.historyRequestsPerWindow.get();
        Deque<Long> times = historyRequestTimes.computeIfAbsent(player.getUUID(), key -> new ArrayDeque<>());
        while (!times.isEmpty() && times.peekFirst() < now - window) {
            times.pollFirst();
        }
        if (times.size() >= max) {
            return false;
        }
        times.addLast(now);
        return true;
    }

    private void handleIoOverload() {
        if (!logs.isOverloaded()) {
            return;
        }
        logs.clearOverloadFlag();
        long now = gameTime();
        int paused = 0;
        for (RegionRecord region : regions.all()) {
            if (region.state() == RegionState.RECORDING) {
                region.setState(RegionState.STORAGE_ERROR);
                paused++;
                emit(ResourceKey.create(Registries.DIMENSION, region.dimension()), now,
                        EventType.COVERAGE_GAP, region.core().getX(), region.core().getY(),
                        region.core().getZ(), EventPayloads.coverageGap(now));
            }
        }
        if (paused > 0) {
            regions.setDirty();
            LOGGER.error("ChronoEcho event queue overloaded (dropped={}); recording paused for {} region(s) (STORAGE_ERROR)",
                    logs.dropped(), paused);
        }
    }

    public ChronoEvent emit(ResourceKey<Level> dimension, long gameTime, EventType type,
                            int x, int y, int z, @Nullable byte[] payload) {
        long seq = logs.nextSeq(dimension);
        ChronoEvent event = new ChronoEvent(gameTime, seq, type, x, y, z,
                payload == null ? new byte[0] : payload);
        logs.submit(dimension, event);
        return event;
    }
}
