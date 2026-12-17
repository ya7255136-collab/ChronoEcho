package com.feiyu.chronoecho.registry;

import com.feiyu.chronoecho.ChronoEchoMod;
import com.feiyu.chronoecho.block.RecordingCoreBlockEntity;
import com.feiyu.chronoecho.block.ReplayTerminalBlockEntity;
import com.feiyu.chronoecho.block.ChronoDeviceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class ChronoBlockEntities {
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, ChronoEchoMod.MODID);

    public static final RegistryObject<BlockEntityType<RecordingCoreBlockEntity>> RECORDING_CORE =
            BLOCK_ENTITIES.register("recording_core",
                    () -> BlockEntityType.Builder.of(RecordingCoreBlockEntity::new,
                            ChronoBlocks.RECORDING_CORE.get()).build(null));

    public static final RegistryObject<BlockEntityType<ReplayTerminalBlockEntity>> REPLAY_TERMINAL =
            BLOCK_ENTITIES.register("replay_terminal",
                    () -> BlockEntityType.Builder.of(ReplayTerminalBlockEntity::new,
                            ChronoBlocks.REPLAY_TERMINAL.get()).build(null));

    public static final RegistryObject<BlockEntityType<ChronoDeviceBlockEntity>> CHRONO_DEVICE =
            BLOCK_ENTITIES.register("chrono_device",
                    () -> BlockEntityType.Builder.of(ChronoDeviceBlockEntity::new,
                            ChronoBlocks.REGION_EXPANDER.get(),
                            ChronoBlocks.CHRONO_STORAGE.get(),
                            ChronoBlocks.HOLOGRAPHIC_PROJECTOR.get()).build(null));

    private ChronoBlockEntities() {
    }

    public static void register(IEventBus bus) {
        BLOCK_ENTITIES.register(bus);
    }
}
