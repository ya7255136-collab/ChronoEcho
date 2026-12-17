package com.feiyu.chronoecho.registry;

import com.feiyu.chronoecho.ChronoEchoMod;
import com.feiyu.chronoecho.block.RecordingCoreBlock;
import com.feiyu.chronoecho.block.ReplayTerminalBlock;
import com.feiyu.chronoecho.block.ChronoStorageBlock;
import com.feiyu.chronoecho.block.HolographicProjectorBlock;
import com.feiyu.chronoecho.block.RegionExpanderBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class ChronoBlocks {
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, ChronoEchoMod.MODID);

    public static final RegistryObject<Block> RECORDING_CORE = BLOCKS.register("recording_core",
            () -> new RecordingCoreBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.5F, 6.0F)
                    .sound(net.minecraft.world.level.block.SoundType.METAL)
                    .lightLevel(state -> 10)));

    public static final RegistryObject<Block> REPLAY_TERMINAL = BLOCKS.register("replay_terminal",
            () -> new ReplayTerminalBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.0F, 6.0F)
                    .sound(net.minecraft.world.level.block.SoundType.METAL)
                    .lightLevel(state -> 8)));

    public static final RegistryObject<Block> REGION_EXPANDER = BLOCKS.register("region_expander",
            () -> new RegionExpanderBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.0F, 6.0F)
                    .sound(net.minecraft.world.level.block.SoundType.METAL)
                    .lightLevel(state -> 6)));

    public static final RegistryObject<Block> CHRONO_STORAGE = BLOCKS.register("chrono_storage",
            () -> new ChronoStorageBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.0F, 6.0F)
                    .sound(net.minecraft.world.level.block.SoundType.METAL)
                    .lightLevel(state -> 6)));

    public static final RegistryObject<Block> HOLOGRAPHIC_PROJECTOR = BLOCKS.register("holographic_projector",
            () -> new HolographicProjectorBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.0F, 6.0F)
                    .sound(net.minecraft.world.level.block.SoundType.METAL)
                    .lightLevel(state -> 8)));

    private ChronoBlocks() {
    }

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
    }
}
