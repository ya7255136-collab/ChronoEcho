package com.feiyu.chronoecho.snapshot;

import com.feiyu.chronoecho.config.ChronoConfig;
import com.feiyu.chronoecho.region.RegionBounds;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.region.RegionState;
import com.feiyu.chronoecho.server.ServerState;
import com.feiyu.chronoecho.storage.EventLogService;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.registries.ForgeRegistries;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 区域快照调度：记录开始/恢复时请求基线快照，此后按配置间隔拍快照；
 * 方块采样在服务器线程分片进行，编码/写盘在独立 IO 线程。
 */
public final class SnapshotService implements AutoCloseable {
    private static final Logger LOGGER = LogManager.getLogger("ChronoEcho");
    private static final int BLOCK_BUDGET_PER_TICK = 4096;

    private final ServerState state;
    private final Map<Long, SnapshotBuilder> active = new HashMap<>();
    private final Map<Long, Long> lastSnapshotTick = new HashMap<>();
    private final Set<Long> requested = new HashSet<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ChronoEcho-Snapshot-IO");
        t.setDaemon(true);
        return t;
    });

    public SnapshotService(ServerState state) {
        this.state = state;
    }

    public void request(RegionRecord region) {
        requested.add(region.id());
    }

    /**
     * 阶段 69：区域边界变更——旧快照的边界小于新区（旧快照对旧边界/旧时间仍有效，保留不删）；
     * 丢弃正在进行的旧边界采集，并立刻请求按新边界拍一份快照（未加载区块记为 -1，complete=false）。
     */
    public void onRegionExpanded(long regionId) {
        active.remove(regionId);
        requested.remove(regionId);
        lastSnapshotTick.remove(regionId);
        requested.add(regionId);
    }

    public void tick() {
        int interval = ChronoConfig.SERVER.snapshotIntervalTicks.get();
        long now = state.gameTime();
        for (RegionRecord region : state.regions().all()) {
            if (region.state() != RegionState.RECORDING) {
                active.remove(region.id());
                continue;
            }
            Long last = lastSnapshotTick.get(region.id());
            boolean due = requested.contains(region.id()) || last == null || now - last >= interval;
            if (!due) {
                continue;
            }
            SnapshotBuilder builder = active.get(region.id());
            if (builder == null) {
                ServerLevel level = state.server().getLevel(
                        ResourceKey.create(Registries.DIMENSION, region.dimension()));
                if (level == null) {
                    continue;
                }
                builder = SnapshotBuilder.start(region, level);
                if (builder == null) {
                    continue;
                }
                active.put(region.id(), builder);
            }
            if (builder.advance(BLOCK_BUDGET_PER_TICK)) {
                active.remove(region.id());
                requested.remove(region.id());
                lastSnapshotTick.put(region.id(), builder.gameTime);
                finish(builder);
            }
        }
    }

    private void finish(SnapshotBuilder builder) {
        RegionRecord region = builder.region;
        ServerLevel level = builder.level;
        RegionBounds bounds = region.bounds();
        List<SnapshotData.EntityState> entities = new ArrayList<>();
        for (Entity entity : level.getEntities((Entity) null, bounds.toAabb(),
                entity -> !(entity instanceof ItemEntity))) {
            ResourceLocation type = ForgeRegistries.ENTITY_TYPES.getKey(entity.getType());
            if (type == null) {
                continue;
            }
            entities.add(new SnapshotData.EntityState(entity.getUUID(), type.toString(),
                    entity.getX(), entity.getY(), entity.getZ(), entity.getYRot(), entity.getXRot()));
        }
        List<SnapshotData.ContainerState> containers = new ArrayList<>();
        for (int cx = bounds.minX() >> 4; cx <= bounds.maxX() >> 4; cx++) {
            for (int cz = bounds.minZ() >> 4; cz <= bounds.maxZ() >> 4; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) {
                    continue;
                }
                for (BlockPos pos : new ArrayList<>(chunk.getBlockEntitiesPos())) {
                    if (!bounds.contains(pos.getX(), pos.getY(), pos.getZ())) {
                        continue;
                    }
                    BlockEntity blockEntity = level.getBlockEntity(pos);
                    if (!(blockEntity instanceof Container container)) {
                        continue;
                    }
                    List<SnapshotData.ItemEntry> items = new ArrayList<>();
                    for (int slot = 0; slot < container.getContainerSize(); slot++) {
                        ItemStack stack = container.getItem(slot);
                        if (stack.isEmpty()) {
                            items.add(new SnapshotData.ItemEntry("", 0));
                        } else {
                            ResourceLocation itemId = ForgeRegistries.ITEMS.getKey(stack.getItem());
                            items.add(new SnapshotData.ItemEntry(itemId == null ? "" : itemId.toString(), stack.getCount()));
                        }
                    }
                    containers.add(new SnapshotData.ContainerState(pos.asLong(), items));
                }
            }
        }
        SnapshotData data = builder.toData(entities, containers);
        io.execute(() -> {
            try {
                Path root = state.server().getWorldPath(LevelResource.ROOT).resolve("data").resolve("chronoecho");
                SnapshotStore.write(root, data);
                LOGGER.info("Wrote snapshot region={} gameTime={} volume={} complete={} entities={} containers={}",
                        data.regionId, data.gameTime, data.states.length, data.complete,
                        data.entities.size(), data.containers.size());
            } catch (IOException e) {
                LOGGER.warn("Failed to write snapshot for region {} at {}", data.regionId, data.gameTime, e);
            }
        });
    }

    @Override
    public void close() {
        io.shutdown();
        try {
            if (!io.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)) {
                io.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            io.shutdownNow();
        }
    }
}
