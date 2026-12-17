package com.feiyu.chronoecho.block;

import com.feiyu.chronoecho.registry.ChronoBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public class ReplayTerminalBlockEntity extends BlockEntity {
    private long regionId;

    public ReplayTerminalBlockEntity(BlockPos pos, BlockState state) {
        super(ChronoBlockEntities.REPLAY_TERMINAL.get(), pos, state);
    }

    public long getRegionId() {
        return regionId;
    }

    public void setRegionId(long regionId) {
        this.regionId = regionId;
        setChanged();
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        this.regionId = tag.getLong("RegionId");
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putLong("RegionId", regionId);
    }
}
