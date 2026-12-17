package com.feiyu.chronoecho.client.screen;

import com.feiyu.chronoecho.client.replay.ReplayClientController;
import com.feiyu.chronoecho.network.packet.AnalysisRequestPacket;
import com.feiyu.chronoecho.network.packet.AnalysisResponsePacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

/**
 * 阶段 52：分析结果的 2D 俯视可视化（X/Z 平面）。
 * - 建筑变化对比：把服务端返回的差异方块框投影成俯视色块（橙/红）；
 * - 事件热力图：把区块级热力格按黄→红着色画成 2D 热图。
 * 只读取客户端已收到的分析结果（controller.getHighlights()），不额外发请求。
 */
public final class AnalysisMapScreen extends Screen {
    private final long regionId;

    public AnalysisMapScreen(long regionId) {
        super(Component.translatable("chronoecho.gui.analysis_map_title"));
        this.regionId = regionId;
    }

    @Override
    protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.analysis_map_back"),
                        b -> this.onClose())
                .bounds(this.width / 2 - 40, 216, 80, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.analysis_back"),
                        b -> Minecraft.getInstance().setScreen(new ReplayScreen(regionId)))
                .bounds(this.width / 2 + 46, 216, 60, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);
        ReplayClientController controller = ReplayClientController.get();
        boolean hasData = controller.getAnalysisRegionId() == regionId && !controller.getHighlights().isEmpty();
        int kind = hasData ? controller.getAnalysisKind() : 0;
        List<AnalysisResponsePacket.HighlightBox> boxes = hasData ? controller.getHighlights() : List.of();

        graphics.drawString(this.font, this.title, this.width / 2 - this.font.width(this.title) / 2, 8, 0x66E0FF);
        String kindName = Component.translatable(kind == AnalysisRequestPacket.KIND_HEATMAP
                ? "chronoecho.gui.analysis_map_heat" : "chronoecho.gui.analysis_map_diff").getString();
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.analysis_map_scope",
                regionId, kindName, boxes.size()), 43, 22, 0xC0C0C0);
        if (boxes.isEmpty()) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.analysis_map_empty"),
                    43, 70, 0x909090);
            super.render(graphics, mouseX, mouseY, partialTick);
            return;
        }

        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (AnalysisResponsePacket.HighlightBox box : boxes) {
            minX = Math.min(minX, box.minX());
            maxX = Math.max(maxX, box.maxX());
            minZ = Math.min(minZ, box.minZ());
            maxZ = Math.max(maxZ, box.maxZ());
        }
        double pad = 1.0;
        minX -= pad;
        maxX += pad;
        minZ -= pad;
        maxZ += pad;
        double spanX = Math.max(1.0, maxX - minX);
        double spanZ = Math.max(1.0, maxZ - minZ);

        int mapSize = 150;
        int mapLeft = this.width / 2 - mapSize / 2;
        int mapTop = 34;
        graphics.fill(mapLeft - 1, mapTop - 1, mapLeft + mapSize + 1, mapTop + mapSize + 1, 0xFF303840);
        graphics.fill(mapLeft, mapTop, mapLeft + mapSize, mapTop + mapSize, 0xFF10161A);
        for (AnalysisResponsePacket.HighlightBox box : boxes) {
            int x0 = (int) Math.floor(mapLeft + (box.minX() - minX) / spanX * mapSize);
            int x1 = (int) Math.ceil(mapLeft + (box.maxX() - minX) / spanX * mapSize);
            int y0 = (int) Math.floor(mapTop + (box.minZ() - minZ) / spanZ * mapSize);
            int y1 = (int) Math.ceil(mapTop + (box.maxZ() - minZ) / spanZ * mapSize);
            if (x1 - x0 < 2) {
                x1 = x0 + 2;
            }
            if (y1 - y0 < 2) {
                y1 = y0 + 2;
            }
            x0 = Math.max(mapLeft, x0);
            y0 = Math.max(mapTop, y0);
            x1 = Math.min(mapLeft + mapSize, x1);
            y1 = Math.min(mapTop + mapSize, y1);
            int r = (int) (Math.max(0.0F, Math.min(1.0F, box.red())) * 255.0F);
            int g = (int) (Math.max(0.0F, Math.min(1.0F, box.green())) * 255.0F);
            int b = (int) (Math.max(0.0F, Math.min(1.0F, box.blue())) * 255.0F);
            graphics.fill(x0, y0, x1, y1, 0xC0000000 | (r << 16) | (g << 8) | b);
        }
        String axes = String.format(Locale.ROOT, "X %s..%s  Z %s..%s", trim(minX), trim(maxX), trim(minZ), trim(maxZ));
        graphics.drawString(this.font, Component.literal(axes), mapLeft, mapTop + mapSize + 6, 0x909090);
        graphics.drawString(this.font, Component.translatable(kind == AnalysisRequestPacket.KIND_HEATMAP
                        ? "chronoecho.gui.analysis_map_legend_heat" : "chronoecho.gui.analysis_map_legend_diff"),
                mapLeft, mapTop + mapSize + 18, 0xC0C0C0);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private static String trim(double value) {
        return String.format(Locale.ROOT, "%.0f", value);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(new AnalysisScreen(regionId));
    }
}
