package com.feiyu.chronoecho.server;

import com.feiyu.chronoecho.block.ChronoDeviceBlockEntity;
import com.feiyu.chronoecho.block.ChronoStorageBlock;
import com.feiyu.chronoecho.block.HolographicProjectorBlock;
import com.feiyu.chronoecho.block.RegionExpanderBlock;
import com.feiyu.chronoecho.config.ChronoConfig;
import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.DeviceActionPacket;
import com.feiyu.chronoecho.network.packet.DeviceScreenDataPacket;
import com.feiyu.chronoecho.network.packet.ProjectionSettingsPacket;
import com.feiyu.chronoecho.network.packet.StopReplayPacket;
import com.feiyu.chronoecho.permission.PermissionManager;
import com.feiyu.chronoecho.region.RegionBounds;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.region.RegionRecord;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;

/**
 * 三台高级设备的界面数据与操作处理（阶段 42）：
 * 右键投影器/存储器/扩展器打开各自的设备界面（DeviceScreen），操作通过 DeviceActionPacket 回到这里。
 */
public final class DeviceActions {
    private static final int[] RADII = {0, 4, 8, 16, 32};
    private static final int[] ALPHAS = {100, 75, 50, 25};

    private DeviceActions() {
    }

    public static int[] radii() {
        return RADII;
    }

    public static int[] alphas() {
        return ALPHAS;
    }

    public static DeviceScreenDataPacket buildData(ServerLevel level, BlockPos pos, ServerState state) {
        return buildData(level, pos, state, true);
    }

    private static DeviceScreenDataPacket buildData(ServerLevel level, BlockPos pos, ServerState state, boolean withList) {
        if (!(level.getBlockEntity(pos) instanceof ChronoDeviceBlockEntity be)) {
            return null;
        }
        Block block = level.getBlockState(pos).getBlock();
        int type;
        RegionRecord region = null;
        if (block instanceof HolographicProjectorBlock) {
            type = DeviceScreenDataPacket.TYPE_PROJECTOR;
            region = resolveRegion(state, level, pos, be);
        } else if (block instanceof RegionExpanderBlock) {
            type = DeviceScreenDataPacket.TYPE_EXPANDER;
            region = resolveRegion(state, level, pos, be);
        } else if (block instanceof ChronoStorageBlock) {
            type = DeviceScreenDataPacket.TYPE_STORAGE;
        } else {
            return null;
        }
        boolean hasRegion = region != null;
        return new DeviceScreenDataPacket(pos, type, hasRegion ? region.id() : 0L, be.isActive(),
                be.getProjectionRadius(), be.getProjectionAlpha(), be.isProjectionPersistent(),
                Math.max(1, ChronoConfig.SERVER.expanderRadiusStep.get()),
                be.getUses(), Math.max(1, ChronoConfig.SERVER.expanderUses.get()),
                state.quota().usedBytes(), state.quota().maxBytes(),
                state.logs().dropped(), state.logs().written(),
                ChronoConfig.SERVER.autoCleanup.get(),
                hasRegion,
                hasRegion ? region.bounds().minX() : 0, hasRegion ? region.bounds().minY() : 0,
                hasRegion ? region.bounds().minZ() : 0,
                hasRegion ? region.bounds().maxX() : 0, hasRegion ? region.bounds().maxY() : 0,
                hasRegion ? region.bounds().maxZ() : 0,
                hasRegion ? region.state().ordinal() : -1,
                (type == DeviceScreenDataPacket.TYPE_STORAGE || type == DeviceScreenDataPacket.TYPE_PROJECTOR)
                        ? regionEntries(state) : java.util.List.of(),
                hasRegion ? region.name() : "",
                be.hasProjectionRange() ? be.getProjRangeMinX() : 0,
                be.hasProjectionRange() ? be.getProjRangeMinY() : 0,
                be.hasProjectionRange() ? be.getProjRangeMinZ() : 0,
                be.hasProjectionRange() ? be.getProjRangeMaxX() : 0,
                be.hasProjectionRange() ? be.getProjRangeMaxY() : 0,
                be.hasProjectionRange() ? be.getProjRangeMaxZ() : 0,
                be.isProjectionReverse());
    }

    /** 阶段 77：存储器界面用——列出所有记录区域（id/范围/状态/快照数/占用字节）。 */
    private static java.util.List<DeviceScreenDataPacket.RegionEntry> regionEntries(ServerState state) {
        java.util.List<DeviceScreenDataPacket.RegionEntry> list = new java.util.ArrayList<>();
        for (RegionRecord region : state.regions().all()) {
            int snapshots = 0;
            long bytes = 0;
            try {
                java.nio.file.Path dir = state.server()
                        .getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                        .resolve("data").resolve("chronoecho")
                        .resolve("regions").resolve("region_" + region.id());
                if (java.nio.file.Files.isDirectory(dir)) {
                    try (java.util.stream.Stream<java.nio.file.Path> walk = java.nio.file.Files.walk(dir)) {
                        for (java.nio.file.Path file : (Iterable<java.nio.file.Path>) walk::iterator) {
                            if (java.nio.file.Files.isRegularFile(file)) {
                                bytes += java.nio.file.Files.size(file);
                                if (file.getFileName().toString().endsWith(".chs")) {
                                    snapshots++;
                                }
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            RegionBounds b = region.bounds();
            list.add(new DeviceScreenDataPacket.RegionEntry(region.id(), b.minX(), b.minY(), b.minZ(),
                    b.maxX(), b.maxY(), b.maxZ(), region.state().ordinal(), snapshots, bytes, region.name()));
        }
        return list;
    }

    public static void openScreen(ServerPlayer player, ServerLevel level, BlockPos pos) {
        ServerState state = ServerState.getIfPresent(level.getServer());
        if (state == null) {
            return;
        }
        DeviceScreenDataPacket data = buildData(level, pos, state);
        if (data != null) {
            NetworkHandler.sendToPlayer(player, data);
        }
    }

    private static RegionRecord resolveRegion(ServerState state, ServerLevel level, BlockPos pos, ChronoDeviceBlockEntity be) {
        RegionRecord region = be.getRegionId() != 0L ? RegionManager.find(state, be.getRegionId()) : null;
        if (region == null) {
            region = RegionManager.findForTerminal(state, level, pos);
        }
        return region;
    }

    public static void handle(ServerPlayer player, ServerLevel level, ServerState state, BlockPos pos, int action) {
        handle(player, level, state, pos, action, 0L);
    }

    public static void handle(ServerPlayer player, ServerLevel level, ServerState state, BlockPos pos, int action,
                              long regionId) {
        if (!(level.getBlockEntity(pos) instanceof ChronoDeviceBlockEntity be)) {
            return;
        }
        Block block = level.getBlockState(pos).getBlock();
        boolean refresh = true;
        // 阶段 79：存储器并入投影仪——存储类操作对任何设备（投影仪/旧存储器）都生效。
        if (action == DeviceActionPacket.STORAGE_REFRESH || action == DeviceActionPacket.STORAGE_CLEAN_ONE
                || action == DeviceActionPacket.STORAGE_CLEAN_TO_80
                || action == DeviceActionPacket.STORAGE_DELETE_REGION) {
            if (action == DeviceActionPacket.STORAGE_DELETE_REGION) {
                if (!PermissionManager.canManageRegions(player)) {
                    refresh = false;
                } else {
                    RegionRecord target = RegionManager.find(state, regionId);
                    if (target == null) {
                        player.displayClientMessage(Component.translatable("chronoecho.msg.no_region"), false);
                    } else {
                        boolean ok = RegionManager.deleteRegion(state, target.id());
                        player.displayClientMessage(Component.translatable(
                                ok ? "chronoecho.msg.region_deleted" : "chronoecho.msg.region_delete_failed",
                                target.id()), false);
                    }
                }
            } else if (action == DeviceActionPacket.STORAGE_CLEAN_ONE
                    || action == DeviceActionPacket.STORAGE_CLEAN_TO_80) {
                if (!PermissionManager.canManageRegions(player)) {
                    refresh = false;
                } else {
                    long[] result = action == DeviceActionPacket.STORAGE_CLEAN_ONE
                            ? state.quota().cleanupManual(1)
                            : state.quota().cleanupToPercent(80);
                    player.displayClientMessage(Component.translatable("chronoecho.msg.storage_cleaned",
                            result[0], String.format(java.util.Locale.ROOT, "%.2f", result[1] / 1048576.0),
                            String.format(java.util.Locale.ROOT, "%.2f", state.quota().usedBytes() / 1048576.0),
                            String.format(java.util.Locale.ROOT, "%.2f", state.quota().maxBytes() / 1048576.0)), false);
                }
            }
            if (refresh) {
                NetworkHandler.sendToPlayer(player, buildData(level, pos, state));
            }
            return;
        }
        if (block instanceof HolographicProjectorBlock) {
            RegionRecord region = resolveRegion(state, level, pos, be);
            switch (action) {
                case DeviceActionPacket.PROJECTOR_TOGGLE -> {
                    if (be.isActive()) {
                        be.setActive(false);
                        state.projections().deactivate(level, pos);
                        // 阶段 75：投影停止由 deactivate 给每个观看者发 ProjectionSettings(false) 完成（不再清空回放终端）。
                        if (region != null) {
                            player.displayClientMessage(Component.translatable("chronoecho.msg.projector_off", region.id()), false);
                        }
                    } else if (region == null) {
                        player.displayClientMessage(Component.translatable("chronoecho.msg.no_region"), false);
                    } else {
                        be.setRegionId(region.id());
                        be.setActive(true);
                        state.projections().activate(player, level, pos, be, region);
                        // 阶段 71：开启投影不再打开回放界面（改为世界内被动投影），设备界面留在原处并刷新一次，
                        // 让按钮从“开启投影”变成“关闭投影”。
                    }
                }
                case DeviceActionPacket.PROJECTOR_NEXT_RADIUS -> be.setProjectionRadius(next(RADII, be.getProjectionRadius()));
                case DeviceActionPacket.PROJECTOR_NEXT_ALPHA -> be.setProjectionAlpha(next(ALPHAS, be.getProjectionAlpha()));
                case DeviceActionPacket.PROJECTOR_TOGGLE_PERSISTENT -> be.setProjectionPersistent(!be.isProjectionPersistent());
                case DeviceActionPacket.PROJECTOR_TOGGLE_REVERSE -> {
                    be.setProjectionReverse(!be.isProjectionReverse());
                    if (be.isActive() && region != null) {
                        // 正在投影：重启这一轮，用新方向播。
                        state.projections().restartForRegion(region.id());
                    }
                }
                case DeviceActionPacket.RECORD_START, DeviceActionPacket.RECORD_PAUSE,
                        DeviceActionPacket.RECORD_RESUME, DeviceActionPacket.RECORD_STOP -> {
                    if (region == null) {
                        player.displayClientMessage(Component.translatable("chronoecho.msg.no_region"), false);
                    } else if (!PermissionManager.canManageRegions(player)) {
                        refresh = false;
                    } else {
                        RegionManager.Action act = switch (action) {
                            case DeviceActionPacket.RECORD_START -> RegionManager.Action.START;
                            case DeviceActionPacket.RECORD_PAUSE -> RegionManager.Action.PAUSE;
                            case DeviceActionPacket.RECORD_RESUME -> RegionManager.Action.RESUME;
                            default -> RegionManager.Action.STOP;
                        };
                        RegionManager.onAction(state, region, act, player);
                    }
                }
                case DeviceActionPacket.SHOW_BOUNDARY -> {
                    if (region == null) {
                        player.displayClientMessage(Component.translatable("chronoecho.msg.no_region"), false);
                    } else if (!PermissionManager.canViewHistory(player)) {
                        refresh = false;
                    } else {
                        RegionManager.onAction(state, region, RegionManager.Action.SHOW_BOUNDARY, player);
                    }
                }
                // 阶段 76：投影仪上的扩大/缩小半径（每次 ±2 格，替代原来的区域扩展器）。
                case DeviceActionPacket.PROJECTOR_RADIUS_UP, DeviceActionPacket.PROJECTOR_RADIUS_DOWN -> {
                    if (region == null) {
                        player.displayClientMessage(Component.translatable("chronoecho.msg.no_region"), false);
                    } else if (!PermissionManager.canManageRegions(player)) {
                        refresh = false;
                    } else {
                        int delta = action == DeviceActionPacket.PROJECTOR_RADIUS_UP ? 2 : -2;
                        if (RegionManager.expandRegion(state, region, delta)) {
                            player.displayClientMessage(Component.translatable("chronoecho.msg.radius_changed",
                                    region.bounds().toString(),
                                    (region.bounds().maxX() - region.bounds().minX()) / 2), false);
                        } else {
                            player.displayClientMessage(Component.translatable("chronoecho.msg.radius_limit"), false);
                        }
                    }
                }
                // 阶段 79：选择一条记录的投影并播放（优先显示命名在客户端列表里；这里只负责绑定+开启）。
                case DeviceActionPacket.PLAY_RECORDING -> {
                    RegionRecord selected = RegionManager.find(state, regionId);
                    if (selected == null) {
                        player.displayClientMessage(Component.translatable("chronoecho.msg.no_region"), false);
                        refresh = false;
                    } else if (!PermissionManager.canViewHistory(player)) {
                        refresh = false;
                    } else {
                        if (be.isActive()) {
                            state.projections().deactivate(level, pos);
                        }
                        be.setRegionId(selected.id());
                        be.setActive(true);
                        state.projections().activate(player, level, pos, be, selected);
                        player.displayClientMessage(Component.translatable("chronoecho.msg.projector_on",
                                selected.name().isEmpty() ? String.valueOf(selected.id())
                                        : selected.name() + " (#" + selected.id() + ")"), false);
                    }
                }
                // 阶段 78：关闭边界显示（边界一直显示直到关闭，不再 30 秒自动消失）。
                case DeviceActionPacket.HIDE_BOUNDARY -> {
                    if (region == null) {
                        player.displayClientMessage(Component.translatable("chronoecho.msg.no_region"), false);
                    } else {
                        NetworkHandler.sendToPlayer(player, new com.feiyu.chronoecho.network.packet.RegionBoundaryPacket(
                                0, 0, 0, 0, 0, 0, false));
                    }
                }
                // 阶段 77：回放终端并入投影仪——从投影仪界面直接打开回放终端（与旧回放终端方块同一入口）。
                case DeviceActionPacket.OPEN_REPLAY_TERMINAL -> {
                    if (region == null) {
                        player.displayClientMessage(Component.translatable("chronoecho.msg.no_region"), false);
                    } else if (!PermissionManager.canViewHistory(player)) {
                        refresh = false;
                    } else {
                        NetworkHandler.sendToPlayer(player,
                                new com.feiyu.chronoecho.network.packet.OpenReplayPacket(
                                        region.id(), region.dimension().toString()));
                        refresh = false; // 客户端已切到回放界面
                    }
                }
                default -> refresh = false;
            }
            if (refresh && be.isActive() && action != DeviceActionPacket.PROJECTOR_TOGGLE) {
                state.projections().refresh(level, pos, be);
            }
        } else if (block instanceof RegionExpanderBlock) {
            if (action != DeviceActionPacket.EXPANDER_EXPAND) {
                refresh = false;
            } else {
                RegionRecord region = resolveRegion(state, level, pos, be);
                if (region == null) {
                    player.displayClientMessage(Component.translatable("chronoecho.msg.no_region"), false);
                } else {
                    int maxUses = Math.max(1, ChronoConfig.SERVER.expanderUses.get());
                    int step = Math.max(1, ChronoConfig.SERVER.expanderRadiusStep.get());
                    boolean legacyUsed = be.isActive() && be.getUses() == 0;
                    if (legacyUsed || be.getUses() >= maxUses) {
                        player.displayClientMessage(Component.translatable("chronoecho.msg.expander_used_up", maxUses), false);
                    } else if (RegionManager.expandRegion(state, region, step)) {
                        be.setRegionId(region.id());
                        be.setUses(be.getUses() + 1);
                        if (be.getUses() >= maxUses) {
                            be.setActive(true);
                        }
                        player.displayClientMessage(Component.translatable("chronoecho.msg.expander_ok_uses",
                                region.bounds().toString(), be.getUses(), maxUses), false);
                    } else {
                        player.displayClientMessage(Component.translatable("chronoecho.msg.expander_max"), false);
                    }
                }
            }
        } else if (block instanceof ChronoStorageBlock) {
            if (action == DeviceActionPacket.STORAGE_DELETE_REGION) {
                if (!PermissionManager.canManageRegions(player)) {
                    refresh = false;
                } else {
                    RegionRecord target = RegionManager.find(state, regionId);
                    if (target == null) {
                        player.displayClientMessage(Component.translatable("chronoecho.msg.no_region"), false);
                    } else {
                        boolean ok = RegionManager.deleteRegion(state, target.id());
                        player.displayClientMessage(Component.translatable(
                                ok ? "chronoecho.msg.region_deleted" : "chronoecho.msg.region_delete_failed",
                                target.id()), false);
                    }
                }
            } else if (action == DeviceActionPacket.STORAGE_CLEAN_ONE || action == DeviceActionPacket.STORAGE_CLEAN_TO_80) {
                if (!PermissionManager.canManageRegions(player)) {
                    refresh = false;
                } else {
                    long[] result = action == DeviceActionPacket.STORAGE_CLEAN_ONE
                            ? state.quota().cleanupManual(1)
                            : state.quota().cleanupToPercent(80);
                    player.displayClientMessage(Component.translatable("chronoecho.msg.storage_cleaned",
                            result[0], String.format(java.util.Locale.ROOT, "%.2f", result[1] / 1048576.0),
                            String.format(java.util.Locale.ROOT, "%.2f", state.quota().usedBytes() / 1048576.0),
                            String.format(java.util.Locale.ROOT, "%.2f", state.quota().maxBytes() / 1048576.0)), false);
                }
            } else if (action != DeviceActionPacket.STORAGE_REFRESH) {
                refresh = false;
            }
        } else {
            refresh = false;
        }
        if (refresh) {
            DeviceScreenDataPacket data = buildData(level, pos, state);
            if (data != null) {
                NetworkHandler.sendToPlayer(player, data);
            }
        }
    }

    private static int next(int[] values, int current) {
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                return values[(i + 1) % values.length];
            }
        }
        return values[0];
    }
}
