package com.feiyu.chronoecho.registry;

import com.feiyu.chronoecho.ChronoEchoMod;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class ChronoItems {
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, ChronoEchoMod.MODID);

    public static final RegistryObject<Item> RECORDING_CORE = ITEMS.register("recording_core",
            () -> new BlockItem(ChronoBlocks.RECORDING_CORE.get(), new Item.Properties()));

    public static final RegistryObject<Item> REPLAY_TERMINAL = ITEMS.register("replay_terminal",
            () -> new BlockItem(ChronoBlocks.REPLAY_TERMINAL.get(), new Item.Properties()));

    public static final RegistryObject<Item> REGION_EXPANDER = ITEMS.register("region_expander",
            () -> new BlockItem(ChronoBlocks.REGION_EXPANDER.get(), new Item.Properties()));

    public static final RegistryObject<Item> CHRONO_STORAGE = ITEMS.register("chrono_storage",
            () -> new BlockItem(ChronoBlocks.CHRONO_STORAGE.get(), new Item.Properties()));

    public static final RegistryObject<Item> HOLOGRAPHIC_PROJECTOR = ITEMS.register("holographic_projector",
            () -> new BlockItem(ChronoBlocks.HOLOGRAPHIC_PROJECTOR.get(), new Item.Properties()));

    private ChronoItems() {
    }

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
    }
}
