package com.feiyu.chronoecho.client.screen;

import com.feiyu.chronoecho.client.replay.ReplayClientController;
import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.AnalysisRequestPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

/**
 * 回放分析页：建筑变化对比（窗口起点 → 当前回放时间）与事件热力图（全窗口，按分类）。
 * 分析在服务端执行，结果逐行文本返回（只发给请求者）。
 */
public final class AnalysisScreen extends Screen {
    private static final String[] CATEGORIES = {"blocks", "entities", "combat", "explosion"};

    private final long regionId;
    private int categoryIndex;
    private int top = 20;

    public AnalysisScreen(long regionId) {
        super(Component.translatable("chronoecho.gui.analysis_title"));
        this.regionId = regionId;
    }

    @Override
    protected void init() {
        int left = this.width / 2 - 170;
        this.top = Math.max(8, (this.height - 200) / 2);
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.analysis_diff"),
                        b -> request(AnalysisRequestPacket.KIND_DIFF))
                .bounds(left, this.top + 144, 150, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.analysis_heatmap"),
                        b -> request(AnalysisRequestPacket.KIND_HEATMAP))
                .bounds(left + 154, this.top + 144, 100, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.analysis_category",
                                Component.translatable("chronoecho.gui.analysis_cat." + CATEGORIES[categoryIndex])),
                        b -> {
                            categoryIndex = (categoryIndex + 1) % CATEGORIES.length;
                            this.rebuildWidgets();
                        })
                .bounds(left + 258, this.top + 144, 82, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.analysis_set_a"), b ->
                        ReplayClientController.get().setAnalysisMarkA(
                                Math.round(ReplayClientController.get().getPlayhead())))
                .bounds(left, this.top + 168, 84, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.analysis_set_b"), b ->
                        ReplayClientController.get().setAnalysisMarkB(
                                Math.round(ReplayClientController.get().getPlayhead())))
                .bounds(left + 88, this.top + 168, 84, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.analysis_clear_marks"), b ->
                        ReplayClientController.get().clearAnalysisMarks())
                .bounds(left + 176, this.top + 168, 88, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.analysis_back"),
                        b -> this.onClose())
                .bounds(left + 268, this.top + 168, 72, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.analysis_map"),
                        b -> Minecraft.getInstance().setScreen(new AnalysisMapScreen(regionId)))
                .bounds(left, this.top + 192, 110, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.analysis_snapshot"),
                        b -> Minecraft.getInstance().setScreen(new SnapshotContentsScreen(regionId)))
                .bounds(left + 114, this.top + 192, 110, 20).build());
    }

    private void request(int kind) {
        ReplayClientController controller = ReplayClientController.get();
        long a = controller.getFrom();
        long b = Math.round(controller.getPlayhead());
        if (kind == AnalysisRequestPacket.KIND_DIFF) {
            if (controller.getAnalysisMarkA() >= 0) {
                a = controller.getAnalysisMarkA();
            }
            if (controller.getAnalysisMarkB() >= 0) {
                b = controller.getAnalysisMarkB();
            }
        } else {
            b = controller.getTo();
        }
        controller.setAnalysis(kind, regionId, List.of("正在分析……"), List.of());
        NetworkHandler.sendToServer(new AnalysisRequestPacket(kind, regionId, a, b, CATEGORIES[categoryIndex]));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);
        int left = this.width / 2 - 170;
        graphics.drawString(this.font, this.title,
                this.width / 2 - this.font.width(this.title) / 2, this.top, 0x66E0FF);
        ReplayClientController controller = ReplayClientController.get();
        String markA = controller.getAnalysisMarkA() >= 0 ? String.valueOf(controller.getAnalysisMarkA()) : "-";
        String markB = controller.getAnalysisMarkB() >= 0 ? String.valueOf(controller.getAnalysisMarkB()) : "-";
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.analysis_scope", regionId,
                        String.format(Locale.ROOT, "%.0f", controller.getPlayhead()), markA, markB),
                left, this.top + 16, 0xC0C0C0);
        List<String> lines = controller.getAnalysisLines();
        if (controller.getAnalysisRegionId() != regionId || lines.isEmpty()) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.analysis_hint"),
                    left, this.top + 34, 0x909090);
        } else {
            int limit = Math.min(lines.size(), 10);
            for (int i = 0; i < limit; i++) {
                graphics.drawString(this.font, Component.literal(lines.get(i)),
                        left, this.top + 34 + i * 11, i == 0 ? 0x8FE8FF : 0xFFFFFF);
            }
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(new ReplayScreen(regionId));
    }
}
