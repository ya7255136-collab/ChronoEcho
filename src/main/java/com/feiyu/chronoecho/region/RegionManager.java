package com.feiyu.chronoecho.region;

import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.event.EventCategory;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

public final class RegionManager {
    public enum Action {
        START,
        PAUSE,
        RESUME,
        STOP,
        SHOW_BOUNDARY,
        REFRESH;

        public static Action byId(int id) {
            Action[] values = values();
            return id >= 0 && id < values.length ? values[id] : null;
        }
    }

    private RegionManager() {
    }

    public static RegionRecord createRegion(ServerState state, ServerLevel level, BlockPos core) {
        int maxRadius = com.feiyu.chronoecho.config.ChronoConfig.SERVER.regionRadiusMax.get();
        int radius = Math.min(com.feiyu.chronoecho.config.ChronoConfig.SERVER.regionRadiusDefault.get(), maxRadius);
        RegionRecord region = state.regions().create(level.dimension().location(), core,
                RegionBounds.around(core, radius), level.getGameTime());
        state.blockTracker().seedIfLoaded(level, region);
        return region;
    }

    public static RegionRecord find(ServerState state, long id) {
        return state.regions().find(id);
    }

    /**
     * 回放终端绑定区域：优先包含该位置的区域，否则选同维度最近核心的区域。
     */
    public static @Nullable RegionRecord findForTerminal(ServerState state, ServerLevel level, BlockPos pos) {
        RegionRecord nearest = null;
        double best = Double.MAX_VALUE;
        for (RegionRecord region : state.regions().forDimension(level.dimension().location())) {
            if (region.bounds().contains(pos.getX(), pos.getY(), pos.getZ())) {
                return region;
            }
            double distance = region.core().distSqr(pos);
            if (distance < best) {
                best = distance;
                nearest = region;
            }
        }
        return nearest;
    }

    public static boolean expandRegion(ServerState state, RegionRecord region, int delta) {
        int max = com.feiyu.chronoecho.config.ChronoConfig.SERVER.regionRadiusMax.get();
        RegionBounds bounds = region.bounds();
        BlockPos core = region.core();
        int current = Math.max(
                Math.max(bounds.maxX() - core.getX(), core.getX() - bounds.minX()),
                Math.max(bounds.maxY() - core.getY(), core.getY() - bounds.minY()));
        // 阶段 76：支持缩小（delta 为负）；半径最小 1、最大 regionRadiusMax。
        int next = Math.max(1, Math.min(max, current + delta));
        if (next == current) {
            return false;
        }
        region.setBounds(RegionBounds.around(core, next));
        state.regions().setDirty();
        // 阶段 69：旧快照边界小于新区（旧快照保留，对旧边界/旧时间仍有效）→ 立刻请求按新边界拍新快照；方块基线按新区块增量补扫。
        state.blockTracker().invalidate(region.id());
        state.snapshots().onRegionExpanded(region.id());
        return true;
    }

    /**
     * 阶段 76：选择记录范围——把区域中心移到 (centerX, centerZ)（高度保持原中心）并设置半径。
     * 会丢弃进行中的旧基线采集并按新边界请求新快照（旧快照保留但对新边界之外无效）。
     */
    public static boolean setZone(ServerState state, RegionRecord region, int centerX, int centerY, int centerZ,
                                  int radius) {
        int max = com.feiyu.chronoecho.config.ChronoConfig.SERVER.regionRadiusMax.get();
        int r = Math.max(1, Math.min(max, radius));
        BlockPos newCore = new BlockPos(centerX, centerY, centerZ);
        if (newCore.equals(region.core()) && region.bounds().equals(RegionBounds.around(newCore, r))) {
            return false;
        }
        region.setCore(newCore);
        region.setBounds(RegionBounds.around(newCore, r));
        state.regions().setDirty();
        state.blockTracker().invalidate(region.id());
        state.snapshots().onRegionExpanded(region.id());
        return true;
    }

    public static boolean addLock(RegionRecord region, long from, long to) {
        long start = Math.min(from, to);
        long end = Math.max(from, to);
        if (end <= start) {
            return false;
        }
        for (long[] lock : region.locks()) {
            if (lock[0] == start && lock[1] == end) {
                return false;
            }
        }
        region.locks().add(new long[]{start, end});
        return true;
    }

    public static boolean removeLock(RegionRecord region, int index) {
        if (index < 0 || index >= region.locks().size()) {
            return false;
        }
        region.locks().remove(index);
        return true;
    }

    public static List<RegionRecord> list(ServerState state) {
        return new ArrayList<>(state.regions().all());
    }

    public static boolean hasRecordingRegionAt(ServerState state, ServerLevel level,
                                               double x, double y, double z, EventCategory category) {
        for (RegionRecord region : state.regions().forDimension(level.dimension().location())) {
            if (region.state() == RegionState.RECORDING
                    && (region.filterMask() & category.bit()) != 0
                    && region.bounds().contains(x, y, z)) {
                return true;
            }
        }
        return false;
    }

    public static List<RegionRecord> recordingRegions(ServerState state, ServerLevel level) {
        List<RegionRecord> result = new ArrayList<>();
        for (RegionRecord region : state.regions().forDimension(level.dimension().location())) {
            if (region.state() == RegionState.RECORDING) {
                result.add(region);
            }
        }
        return result;
    }

    public static boolean onAction(ServerState state, RegionRecord region, Action action,
                                   @Nullable ServerPlayer player) {
        switch (action) {
            case START -> {
                if (region.state() == RegionState.STORAGE_ERROR && !state.quota().hasSpace()) {
                    return false;
                }
                if (region.state() != RegionState.NOT_STARTED && region.state() != RegionState.STOPPED
                        && region.state() != RegionState.STORAGE_ERROR) {
                    return false;
                }
                transition(state, region, RegionState.RECORDING, EventType.START);
                ensureSeeded(state, region);
                state.snapshots().request(region);
                return true;
            }
            case PAUSE -> {
                if (region.state() != RegionState.RECORDING) {
                    return false;
                }
                transition(state, region, RegionState.PAUSED, EventType.PAUSE);
                return true;
            }
            case RESUME -> {
                if (region.state() != RegionState.PAUSED) {
                    return false;
                }
                transition(state, region, RegionState.RECORDING, EventType.RESUME);
                ensureSeeded(state, region);
                state.snapshots().request(region);
                return true;
            }
            case STOP -> {
                if (region.state() != RegionState.RECORDING && region.state() != RegionState.PAUSED
                        && region.state() != RegionState.STORAGE_ERROR) {
                    return false;
                }
                transition(state, region, RegionState.STOPPED, EventType.STOP);
                return true;
            }
            case SHOW_BOUNDARY -> {
                if (player == null) {
                    return false;
                }
                // 阶段 74：不再发 END_ROD 粒子（又短又不明显）——改发坐标给客户端画淡蓝色边界线框（30 秒）。
                com.feiyu.chronoecho.region.RegionBounds bounds = region.bounds();
                com.feiyu.chronoecho.network.NetworkHandler.sendToPlayer(player,
                        new com.feiyu.chronoecho.network.packet.RegionBoundaryPacket(
                                bounds.minX(), bounds.minY(), bounds.minZ(),
                                bounds.maxX(), bounds.maxY(), bounds.maxZ()));
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable("chronoecho.msg.boundary_shown", region.id()), false);
                return true;
            }
            case REFRESH -> {
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    /** 阶段 77：删除一个区域——停记录、停绑定的投影、删快照目录、删区域记录（共享事件日志分段不删，用存储器“清理最旧”释放）。 */
    public static boolean deleteRegion(ServerState state, long regionId) {
        RegionRecord region = find(state, regionId);
        if (region == null) {
            return false;
        }
        stopForCore(state, regionId);
        state.projections().removeForRegion(regionId);
        // 丢弃进行中的旧边界采集，再删快照目录。
        state.snapshots().onRegionExpanded(regionId);
        try {
            java.nio.file.Path dir = state.server()
                    .getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                    .resolve("data").resolve("chronoecho")
                    .resolve("regions").resolve("region_" + regionId);
            if (java.nio.file.Files.isDirectory(dir)) {
                try (java.util.stream.Stream<java.nio.file.Path> walk = java.nio.file.Files.walk(dir)) {
                    walk.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                        try {
                            java.nio.file.Files.deleteIfExists(path);
                        } catch (java.io.IOException ignored) {
                        }
                    });
                }
            }
        } catch (Exception ignored) {
        }
        state.blockTracker().invalidate(regionId);
        state.regions().remove(regionId);
        return true;
    }

    public static void stopForCore(ServerState state, long regionId) {
        RegionRecord region = find(state, regionId);
        if (region != null && (region.state() == RegionState.RECORDING || region.state() == RegionState.PAUSED)) {
            transition(state, region, RegionState.STOPPED, EventType.STOP);
        }
    }

    /**
     * 修改区域事件过滤器；只影响修改之后捕获的事件，已写入的历史不变。
     */
    public static boolean setFilter(ServerState state, RegionRecord region,
                                    EventCategory category, boolean enabled) {
        int oldMask = region.filterMask();
        int newMask = enabled ? (oldMask | category.bit()) : (oldMask & ~category.bit());
        if (newMask == oldMask) {
            return false;
        }
        region.setFilterMask(newMask);
        state.regions().setDirty();
        state.emit(levelKey(region), state.gameTime(), EventType.FILTER_CHANGE,
                region.core().getX(), region.core().getY(), region.core().getZ(),
                EventPayloads.filterChange(oldMask, newMask));
        return true;
    }

    private static void ensureSeeded(ServerState state, RegionRecord region) {
        ServerLevel level = state.server().getLevel(levelKey(region));
        if (level != null) {
            state.blockTracker().seedIfLoaded(level, region);
        }
    }

    private static void transition(ServerState state, RegionRecord region, RegionState next, EventType type) {
        region.setState(next);
        state.regions().setDirty();
        state.emit(levelKey(region), state.gameTime(), type,
                region.core().getX(), region.core().getY(), region.core().getZ(), null);
    }

    private static ResourceKey<Level> levelKey(RegionRecord region) {
        return ResourceKey.create(Registries.DIMENSION, region.dimension());
    }
}
