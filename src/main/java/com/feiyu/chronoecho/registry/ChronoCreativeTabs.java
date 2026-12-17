package com.feiyu.chronoecho.registry;

import com.feiyu.chronoecho.ChronoEchoMod;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

public final class ChronoCreativeTabs {
    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ChronoEchoMod.MODID);

    public static final RegistryObject<CreativeModeTab> CHRONOECHO = TABS.register("main",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.chronoecho"))
                    .icon(() -> new ItemStack(ChronoItems.HOLOGRAPHIC_PROJECTOR.get()))
                    .displayItems((params, output) -> {
                        // 阶段 75：投影仪与记录核心合并；旧的记录核心/全息投影器方块仅为兼容旧存档保留，不再放创造物品栏。
                        output.accept(ChronoItems.HOLOGRAPHIC_PROJECTOR.get());
                    })
                    .build());

    private ChronoCreativeTabs() {
    }

    public static void register(IEventBus bus) {
        TABS.register(bus);
    }
}
