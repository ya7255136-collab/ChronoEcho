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

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ZoneSelectMode.cancel();
        Minecraft mc = Minecraft.getInstance();
        String serverKey = ReplayResumeState.lastServerKey();
        mc.execute(() -> ReplayResumeState.save(serverKey));
        com.feiyu.chronoecho.client.replay.ProjectionClientManager.clearAll();
        com.feiyu.chronoecho.client.video.VideoClientManager.clearAll();
    }

    private static boolean videoWarmed;

    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        // 阶段 97：进世界时后台预热 FFmpeg 原生库（解码视频用），把解压/加载提前到加载阶段。
        if (!videoWarmed) {
            videoWarmed = true;
            Thread warmup = new Thread(com.feiyu.chronoecho.client.video.VideoPlayer::warmup, "chronoecho-warmup");
            warmup.setDaemon(true);
            warmup.start();
        }
        com.feiyu.chronoecho.client.replay.ProjectionClientManager.clearAll();
        com.feiyu.chronoecho.client.video.VideoClientManager.clearAll();
        Minecraft.getInstance().execute(ReplayResumeState::beginRestore);
    }

}
