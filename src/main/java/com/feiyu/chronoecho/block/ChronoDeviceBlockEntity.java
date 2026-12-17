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
    /** 阶段 95：视频播放（文件在客户端 .minecraft/chronoecho/videos/）。 */
    private String videoName = "";
    private boolean videoPlaying;
    private long videoPlayheadMs;
    private long videoStartEpochMs;
    private int videoVolume = 80;
    private boolean videoLoop;
    /** 阶段 97：倍速，百分比（75 / 100 / 125）。 */
    private int videoSpeed = 100;
    /** 阶段 97（final64）：视频片长（毫秒），由客户端解码后告知；0 = 未知。 */
    private long videoDurationMs;
    /** 阶段 95：视频播放范围（一面竖直的墙）：中心方块坐标、宽高（格）、面向 0=南(+Z) 1=北(-Z) 2=东(+X) 3=西(-X)。 */
    private int wallCx;
    private int wallCy;
    private int wallCz;
    private int wallW;
    private int wallH;
    private int wallFacing = 1;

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
    public String getVideoName() { return videoName == null ? "" : videoName; }
    public void setVideoName(String name) { this.videoName = name == null ? "" : name; setChanged(); }
    public boolean isVideoPlaying() { return videoPlaying; }
    public void setVideoPlaying(boolean playing) { this.videoPlaying = playing; setChanged(); }
    public long getVideoPlayheadMs() { return videoPlayheadMs; }
    public void setVideoPlayheadMs(long ms) { this.videoPlayheadMs = Math.max(0, ms); setChanged(); }
    public long getVideoStartEpochMs() { return videoStartEpochMs; }
    public void setVideoStartEpochMs(long ms) { this.videoStartEpochMs = ms; setChanged(); }
    public int getVideoVolume() { return videoVolume; }
    public int getVideoSpeed() { return videoSpeed <= 0 ? 100 : videoSpeed; }
    public long getVideoDurationMs() { return videoDurationMs; }
    public void setVideoDurationMs(long ms) { this.videoDurationMs = Math.max(0, ms); setChanged(); }
    public void setVideoSpeed(int percent) { this.videoSpeed = Math.max(25, Math.min(400, percent)); setChanged(); }
    public void setVideoVolume(int volume) { this.videoVolume = Math.max(0, Math.min(100, volume)); setChanged(); }
    public boolean isVideoLoop() { return videoLoop; }
    public void setVideoLoop(boolean loop) { this.videoLoop = loop; setChanged(); }
    public int getWallCx() { return wallCx; }
    public int getWallCy() { return wallCy; }
    public int getWallCz() { return wallCz; }
    public int getWallW() { return wallW; }
    public int getWallH() { return wallH; }
    public int getWallFacing() { return wallFacing; }
    public boolean hasVideoWall() { return wallW > 0 && wallH > 0; }
    public void setVideoWall(int cx, int cy, int cz, int w, int h, int facing) {
        this.wallCx = cx;
        this.wallCy = cy;
        this.wallCz = cz;
        this.wallW = Math.max(0, Math.min(32, w));
        this.wallH = Math.max(0, Math.min(24, h));
        this.wallFacing = facing & 3;
        setChanged();
    }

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
        this.videoName = tag.getString("VideoName");
        // 阶段 97：播放状态不跨存档保留。投影仪“在播放”时服务器按挂钟时间算播放位置；
        // 若存档里还留着 playing=true，关游戏这段时间也会被算进去（上一局放了 10 分钟 → 再进来就从 600 秒开始/直接越过片长）。
        // 读档时一律按“暂停”处理，停在存档里记的位置；真正的播放由投影仪（方块实体）的播放状态驱动。
        this.videoPlaying = false;
        this.videoPlayheadMs = Math.max(0, tag.getLong("VideoPlayheadMs"));
        this.videoStartEpochMs = tag.getLong("VideoStartMs");
        this.videoDurationMs = Math.max(0, tag.getLong("VideoDuration"));
        if (this.videoDurationMs > 0 && this.videoPlayheadMs > this.videoDurationMs) {
            this.videoPlayheadMs = this.videoDurationMs;
        }
        this.videoSpeed = Math.max(25, Math.min(400, tag.getInt("VideoSpeed") <= 0 ? 100 : tag.getInt("VideoSpeed")));
        this.videoVolume = tag.contains("VideoVolume") ? tag.getInt("VideoVolume") : 80;
        this.videoLoop = tag.getBoolean("VideoLoop");
        this.wallCx = tag.getInt("WallCx");
        this.wallCy = tag.getInt("WallCy");
        this.wallCz = tag.getInt("WallCz");
        this.wallW = tag.getInt("WallW");
        this.wallH = tag.getInt("WallH");
        this.wallFacing = tag.getInt("WallFacing");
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
        tag.putString("VideoName", videoName == null ? "" : videoName);
        tag.putBoolean("VideoPlaying", videoPlaying);
        tag.putLong("VideoPlayheadMs", videoPlayheadMs);
        tag.putLong("VideoStartMs", videoStartEpochMs);
        tag.putInt("VideoSpeed", videoSpeed);
        tag.putLong("VideoDuration", videoDurationMs);
        tag.putInt("VideoVolume", videoVolume);
        tag.putBoolean("VideoLoop", videoLoop);
        tag.putInt("WallCx", wallCx);
        tag.putInt("WallCy", wallCy);
        tag.putInt("WallCz", wallCz);
        tag.putInt("WallW", wallW);
        tag.putInt("WallH", wallH);
        tag.putInt("WallFacing", wallFacing);
    }
}
