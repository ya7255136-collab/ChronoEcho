package com.feiyu.chronoecho.capture;

import com.feiyu.chronoecho.api.ChronoEchoApi;
import com.feiyu.chronoecho.api.ContainerSlotDiff;
import com.feiyu.chronoecho.event.EventCategory;
import com.feiyu.chronoecho.region.RegionBounds;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.region.RegionState;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.LecternBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.registries.ForgeRegistries;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 阶段 57：模组适配采样器。
 * 每 10 tick：
 * - 容器：扫描记录区域内已加载区块的方块实体，命中 {@link ChronoEchoApi.ContainerAdapter} 的做快照，
 *   与上次快照逐槽位比较，差异写成 CONTAINER_SLOT 事件（与 vanilla 容器 Mixin 共用同一记录器）；
 * - 实体：遍历各维度的实体，按实体类型命中 {@link ChronoEchoApi.EntityAdapter} 的采样附加文本，
 *   变化时写 ENTITY_EXTRA 事件。
 * 内置适配器：原版讲台（LecternBlockEntity，非 Container，不经过容器 Mixin）的书本内容。
 */
public final class AdapterSampler {
    private static final Logger LOGGER = LogManager.getLogger("ChronoEcho");
    private static final int INTERVAL_TICKS = 10;
    private static boolean builtinsRegistered;

    private final ServerState state;
    /** 键 = 维度 + 位置；值 = 上次快照（按槽位）。 */
    private final Map<String, List<ContainerSlotDiff.Value>> containerCache = new HashMap<>();
    private int counter;

    public AdapterSampler(ServerState state) {
        this.state = state;
        registerBuiltins();
    }

    private static synchronized void registerBuiltins() {
        if (builtinsRegistered) {
            return;
        }
        builtinsRegistered = true;
        ChronoEchoApi.registerContainerAdapter(new ResourceLocation("chronoecho", "lectern"),
                new ChronoEchoApi.ContainerAdapter() {
                    @Override
                    public boolean supports(BlockEntity blockEntity) {
                        return blockEntity instanceof LecternBlockEntity;
                    }

                    @Override
                    public List<ItemStack> snapshot(BlockEntity blockEntity) {
                        return List.of(((LecternBlockEntity) blockEntity).getBook());
                    }
                });
    }

    public void tick() {
        if (++counter < INTERVAL_TICKS) {
            return;
        }
        counter = 0;
        try {
            pollContainers();
        } catch (Throwable t) {
            LOGGER.debug("Adapter container polling failed", t);
        }
        try {
            pollEntities();
        } catch (Throwable t) {
            LOGGER.debug("Adapter entity polling failed", t);
        }
    }

    private void pollContainers() {
        if (ChronoEchoApi.containerAdapters().isEmpty()) {
            return;
        }
        for (RegionRecord region : state.regions().all()) {
            if (region.state() != RegionState.RECORDING) {
                continue;
            }
            ServerLevel level = state.server().getLevel(ResourceKey.create(Registries.DIMENSION, region.dimension()));
            if (level == null) {
                continue;
            }
            RegionBounds bounds = region.bounds();
            for (int cx = bounds.minX() >> 4; cx <= bounds.maxX() >> 4; cx++) {
                for (int cz = bounds.minZ() >> 4; cz <= bounds.maxZ() >> 4; cz++) {
                    LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                    if (chunk == null) {
                        continue;
                    }
                    for (BlockEntity be : chunk.getBlockEntities().values()) {
                        ChronoEchoApi.ContainerAdapter adapter = ChronoEchoApi.findContainerAdapter(be);
                        if (adapter == null) {
                            continue;
                        }
                        BlockPos pos = be.getBlockPos();
                        if (!RegionManager.hasRecordingRegionAt(state, level, pos.getX(), pos.getY(), pos.getZ(),
                                EventCategory.CONTAINER)) {
                            continue;
                        }
                        List<ItemStack> stacks;
                        try {
                            stacks = adapter.snapshot(be);
                        } catch (Throwable ignored) {
                            continue;
                        }
                        if (stacks == null) {
                            continue;
                        }
                        List<ContainerSlotDiff.Value> now = values(stacks);
                        String key = key(level.dimension(), pos);
                        List<ContainerSlotDiff.Value> previous = containerCache.get(key);
                        if (previous == null) {
                            containerCache.put(key, now);
                            continue;
                        }
                        if (previous.equals(now)) {
                            continue;
                        }
                        containerCache.put(key, now);
                        ResourceLocation typeKey = ForgeRegistries.BLOCK_ENTITY_TYPES.getKey(be.getType());
                        String containerType = typeKey == null ? "unknown" : typeKey.toString();
                        for (ContainerSlotDiff.Change change : ContainerSlotDiff.diff(0, previous, now)) {
                            state.containerRecorder().recordSlotChanges(level, pos, null, containerType,
                                    change.slot(),
                                    List.of(new ContainerChangeBus.ItemValue(change.before().itemId(),
                                            change.before().count())),
                                    List.of(new ContainerChangeBus.ItemValue(change.after().itemId(),
                                            change.after().count())));
                        }
                    }
                }
            }
        }
    }

    private void pollEntities() {
        if (!ChronoEchoApi.hasEntityAdapters()) {
            return;
        }
        for (ServerLevel level : state.server().getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                ResourceLocation typeKey = ForgeRegistries.ENTITY_TYPES.getKey(entity.getType());
                ChronoEchoApi.EntityAdapter adapter = ChronoEchoApi.findEntityAdapter(typeKey);
                if (adapter == null) {
                    continue;
                }
                if (!RegionManager.hasRecordingRegionAt(state, level, entity.getX(), entity.getY(), entity.getZ(),
                        EventCategory.ENTITY)) {
                    continue;
                }
                String extra;
                try {
                    if (!adapter.supports(entity)) {
                        continue;
                    }
                    extra = adapter.extra(entity);
                } catch (Throwable ignored) {
                    continue;
                }
                if (extra == null) {
                    continue;
                }
                ChronoEchoApi.recordEntityExtra(level, entity, extra);
            }
        }
    }

    private static List<ContainerSlotDiff.Value> values(List<ItemStack> stacks) {
        List<ContainerSlotDiff.Value> out = new ArrayList<>(stacks.size());
        for (ItemStack stack : stacks) {
            if (stack == null || stack.isEmpty()) {
                out.add(ContainerSlotDiff.Value.EMPTY);
                continue;
            }
            ResourceLocation key = ForgeRegistries.ITEMS.getKey(stack.getItem());
            out.add(new ContainerSlotDiff.Value(key == null ? "unknown" : key.toString(), stack.getCount()));
        }
        return out;
    }

    private static String key(ResourceKey<Level> dimension, BlockPos pos) {
        return dimension.location() + "|" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    /** 服务端停止时清理状态（避免跨存档/跨服务器残留）。 */
    public void clear() {
        containerCache.clear();
        ChronoEchoApi.clearEntityExtras();
    }
}
