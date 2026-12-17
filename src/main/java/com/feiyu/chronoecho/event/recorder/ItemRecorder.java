package com.feiyu.chronoecho.event.recorder;

import com.feiyu.chronoecho.event.EventCategory;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class ItemRecorder {
    private record ItemValue(String itemId, int count) {
    }

    private final ServerState state;
    private final Map<UUID, ItemValue> lastSampled = new HashMap<>();

    public ItemRecorder(ServerState state) {
        this.state = state;
    }

    private boolean inRecordingRegion(ServerLevel level, ItemEntity item) {
        return RegionManager.hasRecordingRegionAt(state, level, item.getX(), item.getY(), item.getZ(),
                EventCategory.ITEM);
    }

    private static String itemId(ItemStack stack) {
        ResourceLocation key = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return key == null ? "unknown" : key.toString();
    }

    public void onItemJoin(ServerLevel level, ItemEntity item) {
        if (!inRecordingRegion(level, item) || item.getItem().isEmpty()) {
            return;
        }
        ItemStack stack = item.getItem();
        String id = itemId(stack);
        BlockPos pos = item.blockPosition();
        state.emit(level.dimension(), level.getGameTime(), EventType.ITEM_SPAWN,
                pos.getX(), pos.getY(), pos.getZ(),
                EventPayloads.itemRef(item.getUUID(), id, stack.getCount()));
        lastSampled.put(item.getUUID(), new ItemValue(id, stack.getCount()));
    }

    public void onItemLeave(ServerLevel level, ItemEntity item) {
        if (!inRecordingRegion(level, item)) {
            return;
        }
        ItemStack stack = item.getItem();
        BlockPos pos = item.blockPosition();
        state.emit(level.dimension(), level.getGameTime(), EventType.ITEM_REMOVE,
                pos.getX(), pos.getY(), pos.getZ(),
                EventPayloads.itemRef(item.getUUID(), itemId(stack), stack.getCount()));
        lastSampled.remove(item.getUUID());
    }

    public void onPickup(ServerLevel level, ServerPlayer player, ItemEntity item) {
        if (!inRecordingRegion(level, item) && !RegionManager.hasRecordingRegionAt(state, level,
                player.getX(), player.getY(), player.getZ(), EventCategory.ITEM)) {
            return;
        }
        ItemStack stack = item.getItem();
        BlockPos pos = item.blockPosition();
        state.emit(level.dimension(), level.getGameTime(), EventType.ITEM_PICKUP,
                pos.getX(), pos.getY(), pos.getZ(),
                EventPayloads.itemPickup(player.getUUID(), item.getUUID(), itemId(stack), stack.getCount()));
        lastSampled.remove(item.getUUID());
    }

    public void sample(ServerLevel level, ItemEntity item, long gameTime) {
        if (!inRecordingRegion(level, item) || item.getItem().isEmpty()) {
            return;
        }
        ItemStack stack = item.getItem();
        String id = itemId(stack);
        int count = stack.getCount();
        BlockPos pos = item.blockPosition();
        state.emit(level.dimension(), gameTime, EventType.ITEM_SAMPLE,
                pos.getX(), pos.getY(), pos.getZ(),
                EventPayloads.itemSample(item.getUUID(), id, count, item.getX(), item.getY(), item.getZ()));
        ItemValue previous = lastSampled.put(item.getUUID(), new ItemValue(id, count));
        if (previous != null && previous.count() != count) {
            state.emit(level.dimension(), gameTime, EventType.ITEM_COUNT,
                    pos.getX(), pos.getY(), pos.getZ(),
                    EventPayloads.itemCount(item.getUUID(), id, previous.count(), count));
        }
    }
}
