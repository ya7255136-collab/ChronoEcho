package com.feiyu.chronoecho.event.recorder;

import com.feiyu.chronoecho.capture.ContainerChangeBus;
import com.feiyu.chronoecho.event.EventCategory;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraftforge.registries.ForgeRegistries;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;

public final class ContainerRecorder {
    private final ServerState state;

    public ContainerRecorder(ServerState state) {
        this.state = state;
    }

    public void recordSlotChanges(ServerLevel level, BlockPos pos, @Nullable UUID entityId,
                                  String containerType, int firstSlot,
                                  List<ContainerChangeBus.ItemValue> before,
                                  List<ContainerChangeBus.ItemValue> after) {
        int size = Math.max(before.size(), after.size());
        for (int i = 0; i < size; i++) {
            ContainerChangeBus.ItemValue oldValue = i < before.size()
                    ? before.get(i) : new ContainerChangeBus.ItemValue("", 0);
            ContainerChangeBus.ItemValue newValue = i < after.size()
                    ? after.get(i) : new ContainerChangeBus.ItemValue("", 0);
            if (oldValue.equals(newValue)) {
                continue;
            }
            int slot = firstSlot + i;
            byte[] payload = EventPayloads.containerSlot(containerType, entityId, slot,
                    oldValue.itemId(), oldValue.count(), newValue.itemId(), newValue.count());
            state.emit(level.dimension(), level.getGameTime(), EventType.CONTAINER_SLOT,
                    pos.getX(), pos.getY(), pos.getZ(), payload);
        }
    }

    public void recordMenu(ServerLevel level, ServerPlayer player, AbstractContainerMenu menu, boolean open) {
        if (!RegionManager.hasRecordingRegionAt(state, level, player.getX(), player.getY(), player.getZ(),
                EventCategory.CONTAINER)) {
            return;
        }
        ResourceLocation key = ForgeRegistries.MENU_TYPES.getKey(menu.getType());
        String menuType = key == null ? "unknown" : key.toString();
        BlockPos pos = player.blockPosition();
        state.emit(level.dimension(), level.getGameTime(),
                open ? EventType.CONTAINER_OPEN : EventType.CONTAINER_CLOSE,
                pos.getX(), pos.getY(), pos.getZ(),
                EventPayloads.containerMenu(player.getUUID(), menuType));
    }
}
