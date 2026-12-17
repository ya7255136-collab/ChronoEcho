package com.feiyu.chronoecho.event.recorder;

import com.feiyu.chronoecho.capture.BlockActorContext;
import com.feiyu.chronoecho.event.EventCategory;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.region.RegionState;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.UUID;

public final class BlockRecorder {
    private final ServerState state;

    public BlockRecorder(ServerState state) {
        this.state = state;
    }

    public void onBlockSet(ServerLevel level, BlockPos pos, BlockState newState) {
        ResourceLocation dimension = level.dimension().location();
        // 无论该类别是否被过滤，只要位置在“记录中”的区域内，都要更新最后已知状态模型，
        // 否则过滤器关闭期间的变化会让后续事件的旧状态失真。
        boolean covered = false;
        boolean allowed = false;
        for (RegionRecord region : state.regions().forDimension(dimension)) {
            if (region.state() == RegionState.RECORDING
                    && region.bounds().contains(pos.getX(), pos.getY(), pos.getZ())) {
                covered = true;
                if ((region.filterMask() & EventCategory.BLOCK.bit()) != 0) {
                    allowed = true;
                }
            }
        }
        if (!covered) {
            return;
        }
        int newId = Block.BLOCK_STATE_REGISTRY.getId(newState);
        int oldId = state.blockTracker().get(dimension, pos.asLong(), -1);
        state.blockTracker().put(dimension, pos.asLong(), newId);
        if (!allowed || oldId == newId) {
            return;
        }
        UUID actor = BlockActorContext.consume(level.dimension(), pos, level.getGameTime());
        byte[] payload = EventPayloads.blockSet(oldId, newId, actor);
        state.emit(level.dimension(), level.getGameTime(), EventType.BLOCK_SET,
                pos.getX(), pos.getY(), pos.getZ(), payload);
    }
}
