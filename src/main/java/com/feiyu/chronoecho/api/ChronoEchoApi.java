package com.feiyu.chronoecho.api;

import com.feiyu.chronoecho.capture.ContainerChangeBus;
import com.feiyu.chronoecho.event.EventCategory;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.Level;
import net.minecraftforge.registries.ForgeRegistries;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 阶段 57：对第三方模组的兼容接入 API（容器 / 实体附加状态）。
 *
 * <p>容器（不实现原版 {@code Container}、或绕过 {@code Container#setItem} 的自定义方块实体）：
 * <ul>
 *   <li>实现 {@link ContainerAdapter}（{@code supports} + {@code snapshot} 按槽位返回 ItemStack 列表），
 *       调用 {@link #registerContainerAdapter} 注册；</li>
 *   <li>ChronoEcho 每 10 tick 扫描记录区域内已加载区块里匹配适配器的方块实体，把逐槽位差异写成
 *       {@code CONTAINER_SLOT} 事件（受区域/类别过滤约束）；也可在变更后直接调用
 *       {@link #notifyContainerChanged} 主动上报（立即写入，不等轮询）。</li>
 * </ul>
 * 实体额外状态（模组实体需要记录的自定义状态文本，例如能量/充能/自定义动画态）：
 * <ul>
 *   <li>按实体类型注册 {@link EntityAdapter}（{@code supports} + 可读文本 {@code extra}），
 *       每 10 tick 采样，文本变化时写 {@code ENTITY_EXTRA(36)} 事件；</li>
 *   <li>也可调用 {@link #notifyEntityExtra} 主动上报；重复文本会被去重。</li>
 * </ul>
 * 说明：适配器只负责“读状态”，ChronoEcho 负责位置判定、去重与事件写入；适配器抛出的异常会被吞掉，
 * 不影响模组自身逻辑。
 */
public final class ChronoEchoApi {
    public static final int MAX_EXTRA_CHARS = 256;

    public interface ContainerAdapter {
        boolean supports(BlockEntity blockEntity);

        /** 按槽位顺序返回内容；空槽用 {@link ItemStack#EMPTY}；返回 null 表示本次跳过。 */
        List<ItemStack> snapshot(BlockEntity blockEntity);
    }

    public interface EntityAdapter {
        boolean supports(Entity entity);

        /** 可读状态文本（超过 256 字符会被截断）；返回 null 表示本次跳过。 */
        String extra(Entity entity);
    }

    private static final Map<ResourceLocation, ContainerAdapter> CONTAINER_ADAPTERS = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, EntityAdapter> ENTITY_ADAPTERS = new ConcurrentHashMap<>();
    private static final Map<UUID, String> LAST_ENTITY_EXTRA = new ConcurrentHashMap<>();

    private ChronoEchoApi() {
    }

    public static void registerContainerAdapter(ResourceLocation id, ContainerAdapter adapter) {
        if (id != null && adapter != null) {
            CONTAINER_ADAPTERS.put(id, adapter);
        }
    }

    public static void registerEntityAdapter(ResourceLocation entityTypeId, EntityAdapter adapter) {
        if (entityTypeId != null && adapter != null) {
            ENTITY_ADAPTERS.put(entityTypeId, adapter);
        }
    }

    public static List<ContainerAdapter> containerAdapters() {
        return List.copyOf(CONTAINER_ADAPTERS.values());
    }

    public static boolean hasEntityAdapters() {
        return !ENTITY_ADAPTERS.isEmpty();
    }

    public static @Nullable EntityAdapter findEntityAdapter(@Nullable ResourceLocation entityType) {
        return entityType == null ? null : ENTITY_ADAPTERS.get(entityType);
    }

    public static @Nullable ContainerAdapter findContainerAdapter(BlockEntity be) {
        if (be == null || CONTAINER_ADAPTERS.isEmpty()) {
            return null;
        }
        for (ContainerAdapter adapter : CONTAINER_ADAPTERS.values()) {
            try {
                if (adapter.supports(be)) {
                    return adapter;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** 主动上报：容器槽位变更（before/after 长度可不同；逐槽位比较，只写有变化的槽）。 */
    public static void notifyContainerChanged(BlockEntity be, int firstSlot, List<ItemStack> before,
                                              List<ItemStack> after) {
        if (be == null || !(be.getLevel() instanceof ServerLevel level)) {
            return;
        }
        ServerState state = ServerState.getIfPresent(level.getServer());
        if (state == null) {
            return;
        }
        BlockPos pos = be.getBlockPos();
        if (!RegionManager.hasRecordingRegionAt(state, level, pos.getX(), pos.getY(), pos.getZ(),
                EventCategory.CONTAINER)) {
            return;
        }
        List<ContainerSlotDiff.Value> oldValues = values(before);
        List<ContainerSlotDiff.Value> newValues = values(after);
        if (oldValues.equals(newValues)) {
            return;
        }
        ResourceLocation key = ForgeRegistries.BLOCK_ENTITY_TYPES.getKey(be.getType());
        String containerType = key == null ? "unknown" : key.toString();
        for (ContainerSlotDiff.Change change : ContainerSlotDiff.diff(firstSlot, oldValues, newValues)) {
            state.containerRecorder().recordSlotChanges(level, pos, null, containerType, change.slot(),
                    List.of(new ContainerChangeBus.ItemValue(change.before().itemId(), change.before().count())),
                    List.of(new ContainerChangeBus.ItemValue(change.after().itemId(), change.after().count())));
        }
    }

    /** 主动上报：实体附加状态文本（与上次相同则忽略）。 */
    public static void notifyEntityExtra(Entity entity, String extra) {
        if (entity == null || extra == null || !(entity.level() instanceof ServerLevel level)) {
            return;
        }
        ServerState state = ServerState.getIfPresent(level.getServer());
        if (state == null) {
            return;
        }
        if (!RegionManager.hasRecordingRegionAt(state, level, entity.getX(), entity.getY(), entity.getZ(),
                EventCategory.ENTITY)) {
            return;
        }
        String text = sanitizeExtra(extra);
        if (text.equals(LAST_ENTITY_EXTRA.get(entity.getUUID()))) {
            return;
        }
        LAST_ENTITY_EXTRA.put(entity.getUUID(), text);
        emitEntityExtra(state, level, entity, text);
    }

    /** 内部（AdapterSampler）：写入并去重实体附加状态。 */
    public static void recordEntityExtra(ServerLevel level, Entity entity, String extra) {
        String text = sanitizeExtra(extra);
        if (text.equals(LAST_ENTITY_EXTRA.get(entity.getUUID()))) {
            return;
        }
        LAST_ENTITY_EXTRA.put(entity.getUUID(), text);
        emitEntityExtra(ServerState.getIfPresent(level.getServer()), level, entity, text);
    }

    public static void forgetEntity(UUID uuid) {
        LAST_ENTITY_EXTRA.remove(uuid);
    }

    public static void clearEntityExtras() {
        LAST_ENTITY_EXTRA.clear();
    }

    public static String sanitizeExtra(String extra) {
        String text = extra == null ? "" : extra.trim();
        if (text.length() > MAX_EXTRA_CHARS) {
            text = text.substring(0, MAX_EXTRA_CHARS);
        }
        return text;
    }

    private static void emitEntityExtra(@Nullable ServerState state, ServerLevel level, Entity entity, String text) {
        if (state == null) {
            return;
        }
        ResourceLocation key = ForgeRegistries.ENTITY_TYPES.getKey(entity.getType());
        String entityType = key == null ? "unknown" : key.toString();
        state.emit(level.dimension(), level.getGameTime(), EventType.ENTITY_EXTRA,
                (int) Math.floor(entity.getX()), (int) Math.floor(entity.getY()), (int) Math.floor(entity.getZ()),
                EventPayloads.entityExtra(entity.getUUID(), entityType, text));
    }

    private static List<ContainerSlotDiff.Value> values(@Nullable List<ItemStack> stacks) {
        List<ContainerSlotDiff.Value> out = new ArrayList<>();
        if (stacks == null) {
            return out;
        }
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
}
