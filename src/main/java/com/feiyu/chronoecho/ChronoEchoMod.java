package com.feiyu.chronoecho;

import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.config.ChronoConfig;
import com.feiyu.chronoecho.registry.ChronoBlockEntities;
import com.feiyu.chronoecho.registry.ChronoBlocks;
import com.feiyu.chronoecho.registry.ChronoCreativeTabs;
import com.feiyu.chronoecho.registry.ChronoItems;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

/**
 * ChronoEcho（时空记录）模组入口。
 *
 * <p>阶段 1：记录核心、区域、持续记录与基础事件捕获。</p>
 */
@Mod(ChronoEchoMod.MODID)
public final class ChronoEchoMod {
    public static final String MODID = "chronoecho";

    public ChronoEchoMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        ChronoBlocks.register(modBus);
        ChronoItems.register(modBus);
        ChronoBlockEntities.register(modBus);
        ChronoCreativeTabs.register(modBus);
        ModLoadingContext.get().registerConfig(ModConfig.Type.SERVER, ChronoConfig.SPEC);
        NetworkHandler.register();
    }
}
