package com.feiyu.chronoecho.capture;

import com.feiyu.chronoecho.region.RegionRecord;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 记录器对区域内方块的“最后已知状态”模型。
 * 阶段 69：改为**按区块增量播种**（只扫描已加载的区块、整列全高）——不再等区域全部区块加载才有基线：
 * 重启后玩家/加载器加载到哪个区块，那个区块的旧状态就是准的（之前要等全部区块同时加载，期间方块事件的旧状态是 -1）；
 * 区域扩展后由 {@link #invalidate(long)} 让标记失效，新边界内未播种的区块会被补扫。
 */
public final class BlockStateTracker {
    private final Map<ResourceLocation, Long2IntOpenHashMap> byDimension = new HashMap<>();
    private final Map<ResourceLocation, Set<Long>> seededChunks = new HashMap<>();
    private final Set<Long> seededRegions = new HashSet<>();

    public int get(ResourceLocation dimension, long packedPos, int fallback) {
        Long2IntOpenHashMap map = byDimension.get(dimension);
        return map == null ? fallback : map.getOrDefault(packedPos, fallback);
    }

    public void put(ResourceLocation dimension, long packedPos, int stateId) {
        byDimension.computeIfAbsent(dimension, key -> new Long2IntOpenHashMap()).put(packedPos, stateId);
    }

    public boolean isSeeded(long regionId) {
        return seededRegions.contains(regionId);
    }

    /** 阶段 69：区域边界/内容变化后让“全部区块已播种”标记失效（已播种的区块保留，新边界内的新区块会补扫）。 */
    public void invalidate(long regionId) {
        seededRegions.remove(regionId);
    }

    /**
     * 区域覆盖的区块里，把已加载且尚未播种的区块扫一遍（整块 16×16、全高）。
     *
     * @return true 表示区域的区块都已播种（本次完成或之前已完成）
     */
    public boolean seedIfLoaded(ServerLevel level, RegionRecord region) {
        ResourceLocation dimension = level.dimension().location();
        Long2IntOpenHashMap map = byDimension.computeIfAbsent(dimension, key -> new Long2IntOpenHashMap());
        Set<Long> chunks = seededChunks.computeIfAbsent(dimension, key -> new HashSet<>());
        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight() - 1;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean all = true;
        int minChunkX = region.bounds().minX() >> 4;
        int maxChunkX = region.bounds().maxX() >> 4;
        int minChunkZ = region.bounds().minZ() >> 4;
        int maxChunkZ = region.bounds().maxZ() >> 4;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                long chunkKey = ((long) cx << 32) ^ (cz & 0xffffffffL);
                if (chunks.contains(chunkKey)) {
                    continue;
                }
                if (!level.hasChunk(cx, cz)) {
                    all = false;
                    continue;
                }
                for (int x = cx << 4; x <= (cx << 4) + 15; x++) {
                    for (int z = cz << 4; z <= (cz << 4) + 15; z++) {
                        for (int y = minY; y <= maxY; y++) {
                            pos.set(x, y, z);
                            map.put(pos.asLong(), Block.BLOCK_STATE_REGISTRY.getId(level.getBlockState(pos)));
                        }
                    }
                }
                chunks.add(chunkKey);
            }
        }
        if (all) {
            seededRegions.add(region.id());
        }
        return all;
    }
}
