package com.feiyu.chronoecho.capture;

import com.feiyu.chronoecho.event.EventCategory;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.region.RegionBounds;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.region.RegionState;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * 阶段 99：方块实体（BlockEntity）的 NBT 采样。
 *
 * <p>模组机器、箱子、漏斗、告示牌等的数据（能量、流体、槽位、机器状态……）不在方块状态里。
 * 每 10 刻扫描记录区域内已加载区块的方块实体，NBT 有变化就记一条 {@code BE_SET}（pos + NBT 字节）；
 * 回放/投影端据此还原方块实体，让模组的 BER（方块实体渲染器）把它画出来。</p>
 */
public final class BlockEntitySampler {
    private static final Logger LOGGER = LogManager.getLogger("ChronoEcho");
    private static final int INTERVAL_TICKS = 10;

    private final ServerState state;
    /** key = 维度|pos；value = 上次记录时的 NBT 字节哈希。 */
    private final Map<String, Integer> lastHash = new HashMap<>();
    private int counter;

    public BlockEntitySampler(ServerState state) {
        this.state = state;
    }

    public void clear() {
        lastHash.clear();
        counter = 0;
    }

    public void tick() {
        if (++counter < INTERVAL_TICKS) {
            return;
        }
        counter = 0;
        try {
            poll();
        } catch (Throwable t) {
            LOGGER.debug("BlockEntity NBT polling failed", t);
        }
    }

    private void poll() {
        for (RegionRecord region : state.regions().all()) {
            if (region.state() != RegionState.RECORDING) {
                continue;
            }
            ServerLevel level = state.server().getLevel(ResourceKey.create(Registries.DIMENSION, region.dimension()));
            if (level == null) {
                continue;
            }
            RegionBounds bounds = region.bounds();
            for (int cx = bounds.minX() >> 4; cx <= bounds.maxX() >> 4; cx++) {
                for (int cz = bounds.minZ() >> 4; cz <= bounds.maxZ() >> 4; cz++) {
                    LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                    if (chunk == null) {
                        continue;
                    }
                    for (BlockEntity be : chunk.getBlockEntities().values()) {
                        BlockPos pos = be.getBlockPos();
                        if (!RegionManager.hasRecordingRegionAt(state, level, pos.getX(), pos.getY(), pos.getZ(),
                                EventCategory.BLOCK)) {
                            continue;
                        }
                        if (!bounds.contains(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)) {
                            continue;
                        }
                        if (be.getBlockState().isAir()) {
                            continue;
                        }
                        byte[] bytes;
                        try {
                            CompoundTag tag = be.saveWithFullMetadata();
                            ByteArrayOutputStream bos = new ByteArrayOutputStream();
                            try (DataOutputStream out = new DataOutputStream(bos)) {
                                NbtIo.write(tag, out);
                            }
                            bytes = bos.toByteArray();
                        } catch (Throwable t) {
                            continue;
                        }
                        int hash = Arrays.hashCode(bytes);
                        String key = level.dimension().location() + "|" + pos.asLong();
                        Integer previous = lastHash.get(key);
                        if (previous != null && previous == hash) {
                            continue;
                        }
                        lastHash.put(key, hash);
                        state.emit(level.dimension(), level.getGameTime(), EventType.BE_SET,
                                pos.getX(), pos.getY(), pos.getZ(), EventPayloads.beSet(pos.asLong(), bytes));
                    }
                }
            }
        }
    }
}
