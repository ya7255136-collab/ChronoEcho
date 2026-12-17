package com.feiyu.chronoecho.block;

import com.feiyu.chronoecho.registry.ChronoBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** 通用设备 BlockEntity：保存绑定的区域与开关状态（投影器/扩展器/存储器共用）。 */
public class ChronoDeviceBlockEntity extends BlockEntity {
    private long regionId;
    private boolean active;
    private int uses;
    private int projectionRadius;
    private int projectionAlpha = 100;
    private boolean projectionPersistent;
    /** 阶段 85：投影范围（紫色正方体）——投影只显示这个立方体里的内容；未设置时全不限制。 */
    private int projRangeMinX;
    private int projRangeMinY;
    private int projRangeMinZ;
    private int projRangeMaxX;
    private int projRangeMaxY;
    private int projRangeMaxZ;
    /** 阶段 92：投影倒放（从最后录到的时刻往回播到最新快照）。 */
    private boolean projectionReverse;

    public ChronoDeviceBlockEntity(BlockPos pos, BlockState state) {
        super(ChronoBlockEntities.CHRONO_DEVICE.get(), pos, state);
    }

    public long getRegionId() { return regionId; }
    public void setRegionId(long regionId) { this.regionId = regionId; setChanged(); }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; setChanged(); }
    public int getUses() { return uses; }
    public void setUses(int uses) { this.uses = uses; setChanged(); }
    /** 投影显示半径（格）；0 表示整个区域。 */
    public int getProjectionRadius() { return projectionRadius; }
    public void setProjectionRadius(int radius) { this.projectionRadius = Math.max(0, radius); setChanged(); }
    /** 投影整体透明度百分比：100/75/50/25。 */
    public int getProjectionAlpha() { return projectionAlpha; }
    public void setProjectionAlpha(int alpha) { this.projectionAlpha = alpha; setChanged(); }
    /** 常驻投影：附近玩家自动开启、离开范围自动关闭、服务器重启后自动恢复。 */
    public boolean isProjectionPersistent() { return projectionPersistent; }
    public void setProjectionPersistent(boolean persistent) { this.projectionPersistent = persistent; setChanged(); }

    public boolean hasProjectionRange() {
        return projRangeMaxX > projRangeMinX || projRangeMaxY > projRangeMinY || projRangeMaxZ > projRangeMinZ;
    }

    public void setProjectionRange(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        this.projRangeMinX = minX;
        this.projRangeMinY = minY;
        this.projRangeMinZ = minZ;
        this.projRangeMaxX = maxX;
        this.projRangeMaxY = maxY;
        this.projRangeMaxZ = maxZ;
        setChanged();
    }

    public int getProjRangeMinX() { return projRangeMinX; }
    public int getProjRangeMinY() { return projRangeMinY; }
    public int getProjRangeMinZ() { return projRangeMinZ; }
    public int getProjRangeMaxX() { return projRangeMaxX; }
    public int getProjRangeMaxY() { return projRangeMaxY; }
    public int getProjRangeMaxZ() { return projRangeMaxZ; }
    public boolean isProjectionReverse() { return projectionReverse; }
    public void setProjectionReverse(boolean reverse) { this.projectionReverse = reverse; setChanged(); }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        this.regionId = tag.getLong("RegionId");
        this.active = tag.getBoolean("Active");
        this.uses = tag.getInt("Uses");
        this.projectionRadius = tag.getInt("ProjRadius");
        this.projectionAlpha = tag.contains("ProjAlpha") ? tag.getInt("ProjAlpha") : 100;
        this.projectionPersistent = tag.getBoolean("ProjPersistent");
        this.projRangeMinX = tag.getInt("ProjRangeMinX");
        this.projRangeMinY = tag.getInt("ProjRangeMinY");
        this.projRangeMinZ = tag.getInt("ProjRangeMinZ");
        this.projRangeMaxX = tag.getInt("ProjRangeMaxX");
        this.projRangeMaxY = tag.getInt("ProjRangeMaxY");
        this.projRangeMaxZ = tag.getInt("ProjRangeMaxZ");
        this.projectionReverse = tag.getBoolean("ProjReverse");
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putLong("RegionId", regionId);
        tag.putBoolean("Active", active);
        tag.putInt("Uses", uses);
        tag.putInt("ProjRadius", projectionRadius);
        tag.putInt("ProjAlpha", projectionAlpha);
        tag.putBoolean("ProjPersistent", projectionPersistent);
        tag.putInt("ProjRangeMinX", projRangeMinX);
        tag.putInt("ProjRangeMinY", projRangeMinY);
        tag.putInt("ProjRangeMinZ", projRangeMinZ);
        tag.putInt("ProjRangeMaxX", projRangeMaxX);
        tag.putInt("ProjRangeMaxY", projRangeMaxY);
        tag.putInt("ProjRangeMaxZ", projRangeMaxZ);
        tag.putBoolean("ProjReverse", projectionReverse);
    }
}
