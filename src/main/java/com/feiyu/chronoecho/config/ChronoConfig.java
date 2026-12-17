package com.feiyu.chronoecho.config;

import net.minecraftforge.common.ForgeConfigSpec;

public final class ChronoConfig {
    private static final ForgeConfigSpec.Builder BUILDER = new ForgeConfigSpec.Builder();

    public static final Server SERVER = new Server(BUILDER);
    public static final ForgeConfigSpec SPEC = BUILDER.build();

    private ChronoConfig() {
    }

    public static final class Server {
        public final ForgeConfigSpec.IntValue maxStorageMb;
        public final ForgeConfigSpec.BooleanValue autoCleanup;
        public final ForgeConfigSpec.IntValue storageCheckIntervalTicks;
        public final ForgeConfigSpec.IntValue snapshotIntervalTicks;
        public final ForgeConfigSpec.IntValue entitySampleIntervalTicks;
        public final ForgeConfigSpec.IntValue itemSampleIntervalTicks;
        public final ForgeConfigSpec.IntValue regionRadiusDefault;
        public final ForgeConfigSpec.IntValue regionRadiusMax;
        public final ForgeConfigSpec.IntValue expanderUses;
        public final ForgeConfigSpec.IntValue expanderRadiusStep;
        public final ForgeConfigSpec.BooleanValue playerCanManageRegions;
        public final ForgeConfigSpec.BooleanValue playerCanViewHistory;
            public final ForgeConfigSpec.IntValue historyRequestsPerWindow;
        public final ForgeConfigSpec.IntValue historyRequestWindowTicks;

        private Server(ForgeConfigSpec.Builder builder) {
            builder.push("storage");
            this.maxStorageMb = builder
                    .comment("ChronoEcho 历史数据最大占用（MB）。超过后按策略清理旧数据，无法清理则暂停记录并告警。")
                    .defineInRange("maxStorageMb", 512, 1, 1_048_576);
            this.autoCleanup = builder
                    .comment("达到容量上限时是否自动清理最旧的未锁定数据。")
                    .define("autoCleanup", true);
            this.storageCheckIntervalTicks = builder
                    .comment("容量检查间隔（tick）。")
                    .defineInRange("storageCheckIntervalTicks", 200, 20, 100_000);
            builder.pop();
            builder.push("recording");
            this.snapshotIntervalTicks = builder
                    .comment("自动快照间隔（tick）；记录开始/恢复时另会拍基线快照。")
                    .defineInRange("snapshotIntervalTicks", 6000, 100, 10_000_000);
            this.entitySampleIntervalTicks = builder
                    .comment("实体位置采样间隔（tick），每个实体会错峰采样。")
                    .defineInRange("entitySampleIntervalTicks", 4, 1, 200);
            this.itemSampleIntervalTicks = builder
                    .comment("物品实体位置/数量采样间隔（tick），避免大量掉落物撑爆记录。")
                    .defineInRange("itemSampleIntervalTicks", 8, 1, 400);
            this.regionRadiusDefault = builder
                    .comment("新记录核心创建的默认区域半径（格）。")
                    .defineInRange("regionRadiusDefault", 16, 1, 128);
            this.regionRadiusMax = builder
                    .comment("区域允许的最大半径（格）。")
                    .defineInRange("regionRadiusMax", 64, 1, 256);
            builder.pop();
            builder.push("devices");
            this.expanderUses = builder
                    .comment("每个区域扩展器方块可使用的次数（用完后再右键会提示已用完）。")
                    .defineInRange("expanderUses", 1, 1, 64);
            this.expanderRadiusStep = builder
                    .comment("区域扩展器每次使用把区域半径扩大多少格。")
                    .defineInRange("expanderRadiusStep", 4, 1, 64);
            builder.pop();
            builder.push("permissions");
            this.playerCanManageRegions = builder
                    .comment("普通玩家是否可以管理记录区域与记录状态（默认 true：普通玩家默认拥有管理员权限）。管理员始终允许。")
                    .define("playerCanManageRegions", true);
            this.playerCanViewHistory = builder
                    .comment("普通玩家是否可以查看历史、使用回放终端。")
                    .define("playerCanViewHistory", true);
                builder.pop();
            builder.push("network");
            this.historyRequestsPerWindow = builder
                    .comment("每个玩家在时间窗内最多发起的史查询/快照请求数。")
                    .defineInRange("historyRequestsPerWindow", 20, 1, 10_000);
            this.historyRequestWindowTicks = builder
                    .comment("限流时间窗（tick）。")
                    .defineInRange("historyRequestWindowTicks", 200, 20, 100_000);
            builder.pop();
        }
    }
}
