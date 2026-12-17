package com.feiyu.chronoecho.client;

import com.feiyu.chronoecho.ChronoEchoMod;
import com.feiyu.chronoecho.client.replay.ReplayClientController;
import com.feiyu.chronoecho.client.replay.ReplayCameraController;
import com.feiyu.chronoecho.client.replay.ReplayResumeState;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = ChronoEchoMod.MODID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientForgeEvents {
    private ClientForgeEvents() {
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            ReplayClientController.get().tick();
            com.feiyu.chronoecho.client.replay.ProjectionClientManager.tick();
            com.feiyu.chronoecho.client.video.VideoClientManager.tick();
            ReplayCameraController.get().tick(Minecraft.getInstance(), ReplayClientController.get());
            ReplayResumeState.noteTick(Minecraft.getInstance());
            ReplayResumeState.tick(Minecraft.getInstance());
            ZoneSelectMode.tick(Minecraft.getInstance());
        }
    }

    @SubscribeEvent
    public static void onScroll(net.minecraftforge.client.event.InputEvent.MouseScrollingEvent event) {
        if (ZoneSelectMode.onScroll(event.getScrollDelta())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onRenderGui(net.minecraftforge.client.event.RenderGuiEvent.Post event) {
        ZoneSelectMode.renderHud(event.getGuiGraphics(), Minecraft.getInstance());
    }

    /** 阶段 96：暂停菜单（游戏菜单）加“视频文件夹”（直接打开 .minecraft/chronoecho/videos/，拖视频进去即可）和“视频管理”（列表里删除）。 */
    @SubscribeEvent
    public static void onScreenInit(net.minecraftforge.client.event.ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof net.minecraft.client.gui.screens.PauseScreen)) {
            return;
        }
        event.addListener(net.minecraft.client.gui.components.Button.builder(
                        net.minecraft.network.chat.Component.translatable("chronoecho.gui.video_pause_folder"), b -> {
                            java.io.File dir = com.feiyu.chronoecho.client.video.VideoClientManager.videosDir();
                            dir.mkdirs();
                            try {
                                net.minecraft.Util.getPlatform().openFile(dir);
                            } catch (Throwable ignored) {
                            }
                        }).bounds(6, 6, 96, 20).build());
        event.addListener(net.minecraft.client.gui.components.Button.builder(
                        net.minecraft.network.chat.Component.translatable("chronoecho.gui.video_pause_library"), b ->
                                Minecraft.getInstance().setScreen(
                                        new com.feiyu.chronoecho.client.screen.VideoLibraryScreen()))
                .bounds(106, 6, 96, 20).build());
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ZoneSelectMode.cancel();
        Minecraft mc = Minecraft.getInstance();
        String serverKey = ReplayResumeState.lastServerKey();
        mc.execute(() -> ReplayResumeState.save(serverKey));
        com.feiyu.chronoecho.client.replay.ProjectionClientManager.clearAll();
        com.feiyu.chronoecho.client.video.VideoClientManager.clearAll();
    }

    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        com.feiyu.chronoecho.client.replay.ProjectionClientManager.clearAll();
        com.feiyu.chronoecho.client.video.VideoClientManager.clearAll();
        Minecraft.getInstance().execute(ReplayResumeState::beginRestore);
    }

}
