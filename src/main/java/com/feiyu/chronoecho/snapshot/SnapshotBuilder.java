package com.feiyu.chronoecho.snapshot;

import com.feiyu.chronoecho.region.RegionBounds;
import com.feiyu.chronoecho.region.RegionRecord;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;

import java.util.List;

/**
 * 分 tick 采集一个区域的方块状态；全部区块加载时才启动。
 */
public final class SnapshotBuilder {
    public final RegionRecord region;
    public final ServerLevel level;
    public final long gameTime;
    public final int minX;
    public final int minY;
    public final int minZ;
    public final int maxX;
    public final int maxY;
    public final int maxZ;
    public final int sizeX;
    public final int sizeY;
    public final int sizeZ;
    private final int[] states;
    private int cursor;
    public boolean complete = true;

    private SnapshotBuilder(RegionRecord region, ServerLevel level, long gameTime) {
        this.region = region;
        this.level = level;
        this.gameTime = gameTime;
        RegionBounds bounds = region.bounds();
        this.minX = bounds.minX();
        this.maxX = bounds.maxX();
        this.minZ = bounds.minZ();
        this.maxZ = bounds.maxZ();
        this.minY = Math.max(bounds.minY(), level.getMinBuildHeight());
        this.maxY = Math.min(bounds.maxY(), level.getMaxBuildHeight() - 1);
        this.sizeX = maxX - minX + 1;
        this.sizeY = Math.max(0, maxY - minY + 1);
        this.sizeZ = maxZ - minZ + 1;
        this.states = new int[Math.max(0, sizeX * sizeY * sizeZ)];
    }

    public static SnapshotBuilder start(RegionRecord region, ServerLevel level) {
        // 阶段 69：不再要求区域全部区块加载——只要核心所在区块已加载即可开拍；
        // 未加载位置的方块状态记为 -1（未知，回放/差异计算按未知跳过），complete 会标为 false。
        BlockPos core = region.core();
        if (!level.hasChunk(core.getX() >> 4, core.getZ() >> 4)) {
            return null;
        }
        return new SnapshotBuilder(region, level, level.getGameTime());
    }

    /**
     * 推进预算数量的方块采样。
     *
     * @return true 表示采集完成
     */
    public boolean advance(int budget) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int processed = 0;
        while (cursor < states.length && processed < budget) {
            int yLocal = cursor % sizeY;
            int rest = cursor / sizeY;
            int zLocal = rest % sizeZ;
            int xLocal = rest / sizeZ;
            pos.set(minX + xLocal, minY + yLocal, minZ + zLocal);
            if (!level.isLoaded(pos)) {
                states[cursor] = -1;
                complete = false;
            } else {
                states[cursor] = Block.BLOCK_STATE_REGISTRY.getId(level.getBlockState(pos));
            }
            cursor++;
            processed++;
        }
        return cursor >= states.length;
    }

    public SnapshotData toData(List<SnapshotData.EntityState> entities,
                               List<SnapshotData.ContainerState> containers) {
        return new SnapshotData(region.id(), region.dimension().toString(), gameTime,
                minX, minY, minZ, maxX, maxY, maxZ, complete, states, entities, containers);
    }
}
