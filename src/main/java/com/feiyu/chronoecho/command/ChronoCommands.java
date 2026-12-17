package com.feiyu.chronoecho.command;

import com.feiyu.chronoecho.block.RecordingCoreBlockEntity;
import com.feiyu.chronoecho.event.ChronoEvent;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.region.BookmarkOps;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.server.ServerState;
import com.feiyu.chronoecho.storage.EventLogCache;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.arguments.EntityArgument;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Path;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import com.feiyu.chronoecho.snapshot.SnapshotStore;
import com.feiyu.chronoecho.event.EventCategory;
import com.feiyu.chronoecho.server.HistoryQueryService;
import com.feiyu.chronoecho.network.packet.HistoryRequestPacket;
import com.feiyu.chronoecho.permission.PermissionManager;
import com.feiyu.chronoecho.server.ArchiveManager;
import com.feiyu.chronoecho.server.AnalysisService;
import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.CoreScreenDataPacket;
import com.feiyu.chronoecho.network.packet.OpenReplayPacket;

public final class ChronoCommands {
    private ChronoCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("chronoecho").requires(ChronoCommands::canView)
                .then(Commands.literal("list").executes(ChronoCommands::list))
                .then(Commands.literal("status")
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .executes(ctx -> status(ctx, LongArgumentType.getLong(ctx, "id")))))
                .then(Commands.literal("start").requires(ChronoCommands::canManage)
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .executes(ctx -> action(ctx, LongArgumentType.getLong(ctx, "id"),
                                        RegionManager.Action.START))))
                .then(Commands.literal("pause").requires(ChronoCommands::canManage)
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .executes(ctx -> action(ctx, LongArgumentType.getLong(ctx, "id"),
                                        RegionManager.Action.PAUSE))))
                .then(Commands.literal("resume").requires(ChronoCommands::canManage)
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .executes(ctx -> action(ctx, LongArgumentType.getLong(ctx, "id"),
                                        RegionManager.Action.RESUME))))
                .then(Commands.literal("stop").requires(ChronoCommands::canManage)
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .executes(ctx -> action(ctx, LongArgumentType.getLong(ctx, "id"),
                                        RegionManager.Action.STOP))))
                .then(Commands.literal("boundary").requires(ChronoCommands::canManage)
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .executes(ctx -> action(ctx, LongArgumentType.getLong(ctx, "id"),
                                        RegionManager.Action.SHOW_BOUNDARY))))
                .then(Commands.literal("create").requires(ChronoCommands::canManage)
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .executes(ChronoCommands::create)))
                .then(Commands.literal("events")
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .executes(ctx -> events(ctx, LongArgumentType.getLong(ctx, "id"), 50))
                                .then(Commands.argument("limit", IntegerArgumentType.integer(1, 500))
                                        .executes(ctx -> events(ctx, LongArgumentType.getLong(ctx, "id"),
                                                IntegerArgumentType.getInteger(ctx, "limit"))))))
                .then(Commands.literal("filter").requires(ChronoCommands::canManage)
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .then(Commands.argument("category", StringArgumentType.word())
                                        .then(Commands.argument("onoff", StringArgumentType.word())
                                                .executes(ctx -> filter(ctx,
                                                        LongArgumentType.getLong(ctx, "id"),
                                                        StringArgumentType.getString(ctx, "category"),
                                                        StringArgumentType.getString(ctx, "onoff")))))))
                .then(Commands.literal("snapshots")
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .executes(ctx -> snapshots(ctx, LongArgumentType.getLong(ctx, "id")))))
                .then(Commands.literal("coverage")
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .executes(ctx -> coverage(ctx, LongArgumentType.getLong(ctx, "id")))))
                .then(Commands.literal("history")
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .executes(ctx -> history(ctx, LongArgumentType.getLong(ctx, "id")))))
                .then(Commands.literal("lock").requires(ChronoCommands::canManage)
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .then(Commands.argument("from", LongArgumentType.longArg())
                                        .then(Commands.argument("to", LongArgumentType.longArg())
                                                .executes(ctx -> lock(ctx,
                                                        LongArgumentType.getLong(ctx, "id"),
                                                        LongArgumentType.getLong(ctx, "from"),
                                                        LongArgumentType.getLong(ctx, "to")))))))
                .then(Commands.literal("unlock").requires(ChronoCommands::canManage)
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .then(Commands.argument("index", IntegerArgumentType.integer(0))
                                        .executes(ctx -> unlock(ctx,
                                                LongArgumentType.getLong(ctx, "id"),
                                                IntegerArgumentType.getInteger(ctx, "index"))))))
                .then(Commands.literal("locks")
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .executes(ctx -> locks(ctx, LongArgumentType.getLong(ctx, "id")))))
                .then(Commands.literal("bookmark")
                        .then(Commands.literal("add")
                                .then(Commands.argument("id", LongArgumentType.longArg())
                                        .then(Commands.argument("time", LongArgumentType.longArg())
                                                .then(Commands.argument("name", StringArgumentType.word())
                                                        .executes(ctx -> bookmarkAdd(ctx,
                                                                LongArgumentType.getLong(ctx, "id"),
                                                                LongArgumentType.getLong(ctx, "time"),
                                                                StringArgumentType.getString(ctx, "name")))))))
                        .then(Commands.literal("list")
                                .then(Commands.argument("id", LongArgumentType.longArg())
                                        .executes(ctx -> bookmarkList(ctx, LongArgumentType.getLong(ctx, "id")))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("id", LongArgumentType.longArg())
                                        .then(Commands.argument("index", IntegerArgumentType.integer(0))
                                                .executes(ctx -> bookmarkRemove(ctx,
                                                        LongArgumentType.getLong(ctx, "id"),
                                                        IntegerArgumentType.getInteger(ctx, "index")))))))
                .then(Commands.literal("archive").requires(ChronoCommands::canManage)
                        .then(Commands.literal("delete")
                                .then(Commands.argument("id", LongArgumentType.longArg())
                                        .then(Commands.argument("name", StringArgumentType.word())
                                                .executes(ctx -> archiveDelete(ctx,
                                                        LongArgumentType.getLong(ctx, "id"),
                                                        StringArgumentType.getString(ctx, "name"))))))
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .then(Commands.argument("from", LongArgumentType.longArg())
                                                .then(Commands.argument("to", LongArgumentType.longArg())
                                                        .executes(ctx -> archive(ctx,
                                                                LongArgumentType.getLong(ctx, "id"),
                                                                StringArgumentType.getString(ctx, "name"),
                                                                LongArgumentType.getLong(ctx, "from"),
                                                                LongArgumentType.getLong(ctx, "to"))))))))
                .then(Commands.literal("archives")
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .executes(ctx -> archives(ctx, LongArgumentType.getLong(ctx, "id")))))
                .then(Commands.literal("restore").requires(ChronoCommands::canManage)
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(ctx -> restore(ctx,
                                                LongArgumentType.getLong(ctx, "id"),
                                                StringArgumentType.getString(ctx, "name"))))))
                .then(Commands.literal("diff")
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .then(Commands.argument("a", LongArgumentType.longArg())
                                        .then(Commands.argument("b", LongArgumentType.longArg())
                                                .executes(ctx -> diff(ctx,
                                                        LongArgumentType.getLong(ctx, "id"),
                                                        LongArgumentType.getLong(ctx, "a"),
                                                        LongArgumentType.getLong(ctx, "b")))))))
                .then(Commands.literal("heatmap")
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .then(Commands.argument("from", LongArgumentType.longArg())
                                        .then(Commands.argument("to", LongArgumentType.longArg())
                                                .then(Commands.argument("category", StringArgumentType.word())
                                                        .executes(ctx -> heatmap(ctx,
                                                                LongArgumentType.getLong(ctx, "id"),
                                                                LongArgumentType.getLong(ctx, "from"),
                                                                LongArgumentType.getLong(ctx, "to"),
                                                                StringArgumentType.getString(ctx, "category"))))))))
                .then(Commands.literal("storage")
                        .executes(ChronoCommands::storage))
                .then(Commands.literal("openreplay").requires(ChronoCommands::canManage)
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .then(Commands.argument("player", EntityArgument.player())
                                        .executes(ctx -> openReplay(ctx,
                                                LongArgumentType.getLong(ctx, "id"),
                                                EntityArgument.getPlayer(ctx, "player"))))))
                .then(Commands.literal("opencore").requires(ChronoCommands::canManage)
                        .then(Commands.argument("id", LongArgumentType.longArg())
                                .then(Commands.argument("player", EntityArgument.player())
                                        .executes(ctx -> openCore(ctx,
                                                LongArgumentType.getLong(ctx, "id"),
                                                EntityArgument.getPlayer(ctx, "player")))))));
    }

    private static ServerState state(CommandSourceStack source) {
        return ServerState.get(source.getServer());
    }

    private static boolean canView(CommandSourceStack source) {
        return !(source.getEntity() instanceof ServerPlayer player) || PermissionManager.canViewHistory(player);
    }

    private static boolean canManage(CommandSourceStack source) {
        return !(source.getEntity() instanceof ServerPlayer player) || PermissionManager.canManageRegions(player);
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        List<RegionRecord> regions = RegionManager.list(state(source));
        source.sendSuccess(() -> Component.literal("时空记录区域：共 " + regions.size()), false);
        for (RegionRecord region : regions) {
            source.sendSuccess(() -> Component.literal("#" + region.id() + " " + region.dimension()
                    + " 核心=" + region.core().toShortString() + " 范围=" + region.bounds()
                    + " 状态=" + region.state()), false);
        }
        return regions.size();
    }

    private static int status(CommandContext<CommandSourceStack> ctx, long id) {
        CommandSourceStack source = ctx.getSource();
        RegionRecord region = RegionManager.find(state(source), id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("区域 #" + region.id()
                + " 维度=" + region.dimension()
                + " 核心=" + region.core().toShortString()
                + " 范围=" + region.bounds()
                + " 状态=" + region.state()
                + " 创建于=" + region.createdAt()), false);
        return 1;
    }

    private static int action(CommandContext<CommandSourceStack> ctx, long id, RegionManager.Action action) {
        CommandSourceStack source = ctx.getSource();
        ServerState state = state(source);
        RegionRecord region = RegionManager.find(state, id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        boolean ok = RegionManager.onAction(state, region, action, player);
        if (!ok) {
            source.sendFailure(Component.literal("操作 " + action + " 失败，当前状态=" + region.state()));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("区域 #" + id + " → " + region.state()
                + " (" + action + ")"), false);
        return 1;
    }

    private static int create(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        ServerLevel level = source.getLevel();
        BlockPos pos;
        try {
            pos = BlockPosArgument.getLoadedBlockPos(ctx, "pos");
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            source.sendFailure(Component.literal("坐标无效：" + e.getMessage()));
            return 0;
        }
        if (!(level.getBlockEntity(pos) instanceof RecordingCoreBlockEntity be)) {
            source.sendFailure(Component.literal("该位置没有记录核心方块实体：" + pos.toShortString()));
            return 0;
        }
        if (be.getRegionId() != 0L) {
            source.sendFailure(Component.literal("记录核心已绑定到区域 " + be.getRegionId()));
            return 0;
        }
        ServerState state = state(source);
        RegionRecord region = RegionManager.createRegion(state, level, pos);
        be.setRegionId(region.id());
        source.sendSuccess(() -> Component.literal("已创建区域 #" + region.id()
                + "，位置 " + pos.toShortString() + " 范围=" + region.bounds()), false);
        return 1;
    }

    private static int events(CommandContext<CommandSourceStack> ctx, long id, int limit) {
        CommandSourceStack source = ctx.getSource();
        ServerState state = state(source);
        RegionRecord region = RegionManager.find(state, id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        state.logs().flushPending();
        Path root = source.getServer().getWorldPath(LevelResource.ROOT)
                .resolve("data").resolve("chronoecho");
        List<ChronoEvent> all;
        try {
            all = EventLogCache.readDimension(root, region.dimension());
        } catch (Exception e) {
            source.sendFailure(Component.literal("读取事件日志失败：" + e));
            return 0;
        }
        List<ChronoEvent> filtered = new ArrayList<>();
        for (ChronoEvent event : all) {
            if (region.bounds().contains(event.x(), event.y(), event.z())) {
                filtered.add(event);
            }
        }
        int from = Math.max(0, filtered.size() - limit);
        source.sendSuccess(() -> Component.literal("区域 #" + id + " 的事件：总数="
                + filtered.size() + " 显示=" + (filtered.size() - from)), false);
        for (int i = from; i < filtered.size(); i++) {
            ChronoEvent event = filtered.get(i);
            String line = "#" + event.seq() + " 时间=" + event.gameTime() + " " + event.type()
                    + " (" + event.x() + "," + event.y() + "," + event.z() + ") "
                    + EventPayloads.describe(event);
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return filtered.size();
    }

    private static int filter(CommandContext<CommandSourceStack> ctx, long id, String categoryName, String onOff) {
        CommandSourceStack source = ctx.getSource();
        ServerState state = state(source);
        RegionRecord region = RegionManager.find(state, id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        EventCategory category = EventCategory.byName(categoryName);
        if (category == null) {
            source.sendFailure(Component.literal("未知分类：" + categoryName
                    + "（可用：entity|block|item|environment|container）"));
            return 0;
        }
        boolean enabled;
        if ("on".equalsIgnoreCase(onOff) || "true".equalsIgnoreCase(onOff)) {
            enabled = true;
        } else if ("off".equalsIgnoreCase(onOff) || "false".equalsIgnoreCase(onOff)) {
            enabled = false;
        } else {
            source.sendFailure(Component.literal("需要 on 或 off"));
            return 0;
        }
        boolean changed = RegionManager.setFilter(state, region, category, enabled);
        int mask = region.filterMask();
        source.sendSuccess(() -> Component.literal("区域 #" + id + " 过滤器." + category.name().toLowerCase()
                + "=" + enabled + " 掩码=" + mask + (changed ? "" : "（未变化）")), false);
        return changed ? 1 : 0;
    }

    private static int snapshots(CommandContext<CommandSourceStack> ctx, long id) {
        CommandSourceStack source = ctx.getSource();
        ServerState state = state(source);
        RegionRecord region = RegionManager.find(state, id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        Path dir = source.getServer().getWorldPath(LevelResource.ROOT).resolve("data").resolve("chronoecho")
                .resolve("regions").resolve("region_" + id).resolve("snapshots");
        if (!Files.isDirectory(dir)) {
            source.sendSuccess(() -> Component.literal("区域 #" + id + " 没有快照"), false);
            return 0;
        }
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "snap_*.chs")) {
            for (Path file : stream) {
                files.add(file);
            }
        } catch (IOException e) {
            source.sendFailure(Component.literal("读取快照列表失败：" + e));
            return 0;
        }
        files.sort(Comparator.comparing(path -> path.getFileName().toString()));
        source.sendSuccess(() -> Component.literal("区域 #" + id + " 的快照：" + files.size()), false);
        for (Path file : files) {
            try {
                SnapshotStore.Summary summary = SnapshotStore.readSummary(file);
                long size = Files.size(file);
                String line = file.getFileName() + " 时间=" + summary.gameTime()
                        + " 体积=" + summary.volume() + " 完整=" + summary.complete()
                        + " 调色板=" + summary.paletteSize()
                        + " 实体=" + summary.entityCount() + " 容器=" + summary.containerCount()
                        + " 字节=" + size;
                source.sendSuccess(() -> Component.literal(line), false);
            } catch (IOException e) {
                source.sendFailure(Component.literal("快照损坏：" + file.getFileName() + ": " + e));
            }
        }
        return files.size();
    }

    private static int coverage(CommandContext<CommandSourceStack> ctx, long id) {
        CommandSourceStack source = ctx.getSource();
        ServerState state = state(source);
        RegionRecord region = RegionManager.find(state, id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        List<RegionRecord.CoverageInterval> intervals = region.coverage();
        long now = state.gameTime();
        source.sendSuccess(() -> Component.literal("区域 #" + id
                + " 的覆盖：段数=" + intervals.size() + " 当前=" + now), false);
        long previousEnd = Long.MIN_VALUE;
        for (RegionRecord.CoverageInterval interval : intervals) {
            if (previousEnd != Long.MIN_VALUE && previousEnd < interval.start()) {
                long gapStart = previousEnd;
                long gapEnd = interval.start();
                source.sendSuccess(() -> Component.literal("缺口 " + gapStart + ".." + gapEnd), false);
            }
            String line = "已覆盖 " + interval.start() + ".." + interval.end() + " 原因=" + interval.reason();
            source.sendSuccess(() -> Component.literal(line), false);
            previousEnd = interval.end();
        }
        Long openStart = state.coverage().openStart(id);
        if (openStart != null) {
            if (previousEnd != Long.MIN_VALUE && previousEnd < openStart) {
                long gapStart = previousEnd;
                long gapEnd = openStart;
                source.sendSuccess(() -> Component.literal("缺口 " + gapStart + ".." + gapEnd), false);
            }
            long open = openStart;
            long current = now;
            source.sendSuccess(() -> Component.literal("已覆盖 " + open + ".." + current + "（进行中）"), false);
        } else if (previousEnd != Long.MIN_VALUE && previousEnd < now) {
            long gapStart = previousEnd;
            long current = now;
            source.sendSuccess(() -> Component.literal("缺口 " + gapStart + ".." + current + "（进行中/当前）"), false);
        }
        // 阶段 62：按区块的覆盖缺口摘要（区块独立记录，持久化于 ChunkCoverage）
        int chunksWithGaps = 0;
        int chunkGapIntervals = 0;
        for (java.util.Map.Entry<Long, List<RegionRecord.CoverageInterval>> entry
                : region.chunkCoverage().entrySet()) {
            if (!entry.getValue().isEmpty()) {
                chunksWithGaps++;
                chunkGapIntervals += entry.getValue().size();
            }
        }
        final int fChunks = chunksWithGaps;
        final int fIntervals = chunkGapIntervals;
        source.sendSuccess(() -> Component.literal("按区块缺口：有缺口区块=" + fChunks
                + " 区间数=" + fIntervals + " 当前覆盖中区块=" + state.coverage().openChunkCount(id)), false);
        int shown = 0;
        for (java.util.Map.Entry<Long, List<RegionRecord.CoverageInterval>> entry
                : region.chunkCoverage().entrySet()) {
            List<RegionRecord.CoverageInterval> list = entry.getValue();
            if (list.isEmpty()) {
                continue;
            }
            if (shown >= 5) {
                source.sendSuccess(() -> Component.literal("…（其余区块省略）"), false);
                break;
            }
            RegionRecord.CoverageInterval first = list.get(0);
            String line = "区块 (" + RegionRecord.chunkKeyX(entry.getKey()) + "," + RegionRecord.chunkKeyZ(entry.getKey())
                    + ") 段=" + list.size() + " 首段=" + first.start() + ".." + first.end()
                    + " 原因=" + first.reason();
            source.sendSuccess(() -> Component.literal(line), false);
            shown++;
        }
        return intervals.size();
    }

    private static int history(CommandContext<CommandSourceStack> ctx, long id) {
        CommandSourceStack source = ctx.getSource();
        ServerState state = state(source);
        RegionRecord region = RegionManager.find(state, id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        try {
            HistoryQueryService.Window window = HistoryQueryService.build(state, region, 0L,
                    Long.MAX_VALUE, HistoryRequestPacket.MAX_EVENTS);
            source.sendSuccess(() -> Component.literal("历史 #" + id
                    + " 范围=" + window.from() + ".." + window.to()
                    + " 事件=" + window.events().size()
                    + " 截断=" + window.truncated()
                    + " 覆盖段=" + window.coverage().size()
                    + " 快照=" + window.snapshots().size()), false);
        } catch (Exception e) {
            source.sendFailure(Component.literal("历史查询失败：" + e));
            return 0;
        }
        return 1;
    }

    private static int lock(CommandContext<CommandSourceStack> ctx, long id, long from, long to) {
        CommandSourceStack source = ctx.getSource();
        ServerState state = state(source);
        RegionRecord region = RegionManager.find(state, id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        boolean added = RegionManager.addLock(region, from, to);
        if (added) {
            state.regions().setDirty();
        }
        source.sendSuccess(() -> Component.literal("区域 #" + id + " 锁=" + region.locks().size()
                + (added ? "（新增 " + Math.min(from, to) + ".." + Math.max(from, to) + ")" : "（未变化）")), false);
        return added ? 1 : 0;
    }

    private static int unlock(CommandContext<CommandSourceStack> ctx, long id, int index) {
        CommandSourceStack source = ctx.getSource();
        ServerState state = state(source);
        RegionRecord region = RegionManager.find(state, id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        boolean removed = RegionManager.removeLock(region, index);
        if (removed) {
            state.regions().setDirty();
        }
        source.sendSuccess(() -> Component.literal("区域 #" + id + " 解锁 #" + index + "：" + removed), false);
        return removed ? 1 : 0;
    }

    private static int locks(CommandContext<CommandSourceStack> ctx, long id) {
        CommandSourceStack source = ctx.getSource();
        RegionRecord region = RegionManager.find(state(source), id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("区域 #" + id + " 的锁定：" + region.locks().size()), false);
        for (int i = 0; i < region.locks().size(); i++) {
            long[] lock = region.locks().get(i);
            int idx = i;
            source.sendSuccess(() -> Component.literal("#" + idx + " " + lock[0] + ".." + lock[1]), false);
        }
        return region.locks().size();
    }

    private static int bookmarkAdd(CommandContext<CommandSourceStack> ctx, long id, long time, String name) {
        CommandSourceStack source = ctx.getSource();
        ServerState state = state(source);
        RegionRecord region = RegionManager.find(state, id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        UUID creator = source.getEntity() instanceof ServerPlayer player
                ? player.getUUID() : new UUID(0L, 0L);
        BookmarkOps.add(region.bookmarks(), creator, time, name, state.gameTime());
        state.regions().setDirty();
        com.feiyu.chronoecho.network.packet.BookmarkActionPacket.broadcastList(source.getServer(), region);
        int index = region.bookmarks().size() - 1;
        source.sendSuccess(() -> Component.literal("已添加书签 #" + index + "，时间 " + time + "：" + name), false);
        return 1;
    }

    private static int bookmarkList(CommandContext<CommandSourceStack> ctx, long id) {
        CommandSourceStack source = ctx.getSource();
        RegionRecord region = RegionManager.find(state(source), id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("区域 #" + id + " 的书签：" + region.bookmarks().size()), false);
        for (int i = 0; i < region.bookmarks().size(); i++) {
            int idx = i;
            RegionRecord.Bookmark bookmark = region.bookmarks().get(i);
            source.sendSuccess(() -> Component.literal("#" + idx + " 时间=" + bookmark.gameTime()
                    + " 名称=" + bookmark.name() + " 创建者=" + bookmark.creator()), false);
        }
        return region.bookmarks().size();
    }

    private static int bookmarkRemove(CommandContext<CommandSourceStack> ctx, long id, int index) {
        CommandSourceStack source = ctx.getSource();
        ServerState state = state(source);
        RegionRecord region = RegionManager.find(state, id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        if (!BookmarkOps.remove(region.bookmarks(), index)) {
            source.sendFailure(Component.literal("书签序号超出范围"));
            return 0;
        }
        state.regions().setDirty();
        com.feiyu.chronoecho.network.packet.BookmarkActionPacket.broadcastList(source.getServer(), region);
        source.sendSuccess(() -> Component.literal("已移除书签 #" + index), false);
        return 1;
    }

    private static int archive(CommandContext<CommandSourceStack> ctx, long id, String name, long from, long to) {
        CommandSourceStack source = ctx.getSource();
        ServerState state = state(source);
        RegionRecord region = RegionManager.find(state, id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        try {
            int segments = ArchiveManager.archive(state, region, name, from, to);
            source.sendSuccess(() -> Component.literal("已归档区域 #" + id + " 为 " + name
                    + "（" + segments + " 段，范围 " + Math.min(from, to) + ".." + Math.max(from, to) + "）"), false);
            return segments;
        } catch (IOException e) {
            source.sendFailure(Component.literal("归档失败：" + e.getMessage()));
            return 0;
        }
    }

    private static int archiveDelete(CommandContext<CommandSourceStack> ctx, long id, String name) {
        CommandSourceStack source = ctx.getSource();
        ServerState state = state(source);
        RegionRecord region = RegionManager.find(state, id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        try {
            int released = ArchiveManager.delete(state, region, name);
            source.sendSuccess(() -> Component.literal("已删除归档 " + name
                    + "（解除 " + released + " 个分段引用）"), false);
            return 1;
        } catch (IOException e) {
            source.sendFailure(Component.literal("删除归档失败：" + e.getMessage()));
            return 0;
        }
    }

    private static int archives(CommandContext<CommandSourceStack> ctx, long id) {
        CommandSourceStack source = ctx.getSource();
        try {
            List<String> names = ArchiveManager.list(state(source), id);
            source.sendSuccess(() -> Component.literal("区域 #" + id + " 的归档：" + String.join("、", names)), false);
            return names.size();
        } catch (IOException e) {
            source.sendFailure(Component.literal("读取归档列表失败：" + e));
            return 0;
        }
    }

    private static int restore(CommandContext<CommandSourceStack> ctx, long id, String name) {
        CommandSourceStack source = ctx.getSource();
        ServerState state = state(source);
        RegionRecord region = RegionManager.find(state, id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        try {
            int restored = ArchiveManager.restore(state, region, name);
            source.sendSuccess(() -> Component.literal("已从归档 " + name + " 恢复 " + restored + " 个文件"), false);
            return restored;
        } catch (IOException e) {
            source.sendFailure(Component.literal("恢复失败：" + e.getMessage()));
            return 0;
        }
    }

    private static int diff(CommandContext<CommandSourceStack> ctx, long id, long timeA, long timeB) {
        CommandSourceStack source = ctx.getSource();
        ServerState state = state(source);
        RegionRecord region = RegionManager.find(state, id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        try {
            AnalysisService.DiffResult result = AnalysisService.diff(state, region, timeA, timeB);
            source.sendSuccess(() -> Component.literal("差异 #" + id + " " + timeA + ".." + timeB
                    + " 新增=" + result.added() + " 移除=" + result.removed() + " 变更=" + result.changed()
                    + " 缺口风险=" + result.coverageGapRisk() + " 不完整=" + result.incomplete()), false);
            int limit = Math.min(result.samples().size(), 8);
            for (int i = 0; i < limit; i++) {
                String sample = result.samples().get(i);
                source.sendSuccess(() -> Component.literal("  " + sample), false);
            }
            return 1;
        } catch (IOException e) {
            source.sendFailure(Component.literal("对比失败：" + e));
            return 0;
        }
    }

    private static int heatmap(CommandContext<CommandSourceStack> ctx, long id, long from, long to, String category) {
        CommandSourceStack source = ctx.getSource();
        ServerState state = state(source);
        RegionRecord region = RegionManager.find(state, id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        try {
            List<AnalysisService.HeatCell> cells = AnalysisService.heatmap(state, region, from, to, category);
            source.sendSuccess(() -> Component.literal("热力图 #" + id + " " + from + ".." + to
                    + " 分类=" + category + " 格数=" + cells.size()), false);
            int limit = Math.min(cells.size(), 8);
            for (int i = 0; i < limit; i++) {
                AnalysisService.HeatCell cell = cells.get(i);
                source.sendSuccess(() -> Component.literal("  区块 (" + cell.chunkX() + "," + cell.chunkZ()
                        + ") 次数=" + cell.count()), false);
            }
            return cells.size();
        } catch (IOException e) {
            source.sendFailure(Component.literal("热力图分析失败：" + e));
            return 0;
        }
    }

    private static int storage(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        ServerState state = state(source);
        long used = state.quota().usedBytes();
        long max = state.quota().maxBytes();
        source.sendSuccess(() -> Component.literal(String.format(java.util.Locale.ROOT,
                "存储 %.2f / %.2f MB，丢弃=%d，已写入=%d",
                used / 1048576.0, max / 1048576.0, state.logs().dropped(), state.logs().written())), false);
        source.sendSuccess(() -> Component.literal("事件缓存：命中=" + EventLogCache.hits()
                + " 未命中=" + EventLogCache.misses() + " 条目=" + EventLogCache.size()), false);
        return 1;
    }

    private static int openReplay(CommandContext<CommandSourceStack> ctx, long id, ServerPlayer target) {
        CommandSourceStack source = ctx.getSource();
        RegionRecord region = RegionManager.find(state(source), id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        if (!PermissionManager.canViewHistory(target)) {
            source.sendFailure(Component.literal("目标玩家没有查看历史的权限"));
            return 0;
        }
        NetworkHandler.sendToPlayer(target, new OpenReplayPacket(region.id(), region.dimension().toString()));
        source.sendSuccess(() -> Component.literal("已为 " + target.getName().getString()
                + " 打开区域 #" + id), false);
        return 1;
    }

    private static int openCore(CommandContext<CommandSourceStack> ctx, long id, ServerPlayer target) {
        CommandSourceStack source = ctx.getSource();
        RegionRecord region = RegionManager.find(state(source), id);
        if (region == null) {
            source.sendFailure(Component.literal("未找到区域：" + id));
            return 0;
        }
        if (!PermissionManager.canViewHistory(target)) {
            source.sendFailure(Component.literal("目标玩家没有查看历史的权限"));
            return 0;
        }
        NetworkHandler.sendToPlayer(target, CoreScreenDataPacket.from(region));
        source.sendSuccess(() -> Component.literal("已为 " + target.getName().getString()
                + " 打开区域 #" + id), false);
        return 1;
    }

}
