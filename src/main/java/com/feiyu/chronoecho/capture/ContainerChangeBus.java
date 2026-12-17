package com.feiyu.chronoecho.capture;

import com.feiyu.chronoecho.event.EventCategory;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.registries.ForgeRegistries;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 容器变更信号总线：Mixin 在容器方法 HEAD/RETURN 处只调用 before/after，
 * 位置解析、区域/过滤器判定、事件构造与提交都在这里完成。
 */
public final class ContainerChangeBus {
    public record ItemValue(String itemId, int count) {
    }

    private record Mutation(Container container, int slot, List<ItemValue> before, boolean tracked) {
    }

    private static final ThreadLocal<ArrayDeque<Mutation>> STACK = ThreadLocal.withInitial(ArrayDeque::new);

    private ContainerChangeBus() {
    }

    public static void before(Container container, int slot) {
        try {
            boolean tracked = shouldTrack(container);
            STACK.get().push(new Mutation(container, slot, tracked ? snapshot(container, slot) : List.of(), tracked));
        } catch (RuntimeException e) {
            STACK.get().push(new Mutation(container, slot, List.of(), false));
        }
    }

    public static void after(Container container, int slot) {
        try {
            ArrayDeque<Mutation> stack = STACK.get();
            if (stack.isEmpty()) {
                return;
            }
            Mutation mutation = stack.pop();
            if (!mutation.tracked() || mutation.container() != container || mutation.slot() != slot) {
                return;
            }
            if (!shouldTrack(container)) {
                return;
            }
            List<ItemValue> after = snapshot(container, slot);
            if (after.equals(mutation.before())) {
                return;
            }
            ServerLevel level = levelOf(container);
            if (level == null) {
                return;
            }
            ServerState state = ServerState.getIfPresent(level.getServer());
            if (state == null) {
                return;
            }
            BlockPos pos;
            String containerType;
            UUID entityId = null;
            if (container instanceof BlockEntity blockEntity) {
                pos = blockEntity.getBlockPos();
                ResourceLocation key = ForgeRegistries.BLOCK_ENTITY_TYPES.getKey(blockEntity.getType());
                containerType = key == null ? "unknown" : key.toString();
            } else if (container instanceof Entity entity) {
                pos = entity.blockPosition();
                entityId = entity.getUUID();
                ResourceLocation key = ForgeRegistries.ENTITY_TYPES.getKey(entity.getType());
                containerType = key == null ? "unknown" : key.toString();
            } else {
                return;
            }
            state.containerRecorder().recordSlotChanges(level, pos, entityId, containerType,
                    slot < 0 ? 0 : slot, mutation.before(), after);
        } catch (RuntimeException ignored) {
            // 记录失败不能影响容器原有逻辑
        }
    }

    private static ServerLevel levelOf(Container container) {
        if (container instanceof BlockEntity blockEntity && blockEntity.getLevel() instanceof ServerLevel level) {
            return level;
        }
        if (container instanceof Entity entity && entity.level() instanceof ServerLevel level) {
            return level;
        }
        return null;
    }

    private static boolean shouldTrack(Container container) {
        ServerLevel level = levelOf(container);
        if (level == null) {
            return false;
        }
        ServerState state = ServerState.getIfPresent(level.getServer());
        if (state == null) {
            return false;
        }
        BlockPos pos = positionOf(container);
        if (pos == null) {
            return false;
        }
        return RegionManager.hasRecordingRegionAt(state, level, pos.getX(), pos.getY(), pos.getZ(),
                EventCategory.CONTAINER);
    }

    private static @Nullable BlockPos positionOf(Container container) {
        if (container instanceof BlockEntity blockEntity) {
            return blockEntity.getBlockPos();
        }
        if (container instanceof Entity entity) {
            return entity.blockPosition();
        }
        return null;
    }

    private static List<ItemValue> snapshot(Container container, int slot) {
        List<ItemValue> values = new ArrayList<>();
        if (slot >= 0) {
            values.add(value(container.getItem(slot)));
        } else {
            for (int i = 0; i < container.getContainerSize(); i++) {
                values.add(value(container.getItem(i)));
            }
        }
        return values;
    }

    private static ItemValue value(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return new ItemValue("", 0);
        }
        ResourceLocation key = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return new ItemValue(key == null ? "unknown" : key.toString(), stack.getCount());
    }
}
