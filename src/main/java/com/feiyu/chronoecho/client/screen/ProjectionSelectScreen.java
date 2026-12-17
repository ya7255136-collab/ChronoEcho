package com.feiyu.chronoecho.client.screen;

import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.DeviceActionPacket;
import com.feiyu.chronoecho.network.packet.DeviceScreenDataPacket;
import com.feiyu.chronoecho.region.RegionState;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/**
 * 阶段 79：投影仪“选择播放投影”界面——列出所有录过的投影（优先显示命名），点“播放”让这个投影仪播放所选那一条。
 */
public final class ProjectionSelectScreen extends Screen {
    private static final int ROWS = 4;
    private final DeviceScreenDataPacket data;
    private int page;

    public ProjectionSelectScreen(DeviceScreenDataPacket data) {
        super(Component.translatable("chronoecho.gui.region_select_title"));
        this.data = data;
    }

    private int left() {
        return this.width / 2 - 150;
    }

    private int top() {
        return this.height / 2 - 80;
    }

    @Override
    protected void init() {
        int left = left();
        int top = top();
        int pages = Math.max(1, (this.data.regions.size() + ROWS - 1) / ROWS);
        this.page = Math.max(0, Math.min(this.page, pages - 1));
        int first = this.page * ROWS;
        for (int i = 0; i < ROWS && first + i < this.data.regions.size(); i++) {
            DeviceScreenDataPacket.RegionEntry entry = this.data.regions.get(first + i);
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.region_play"),
                            button -> NetworkHandler.sendToServer(new DeviceActionPacket(this.data.pos,
                                    DeviceActionPacket.PLAY_RECORDING, entry.id)))
                    .bounds(left + 298, top + 96 + i * 15, 42, 14).build());
        }
        int yb = top + 176;
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.storage_prev"), button -> {
            this.page = Math.max(0, this.page - 1);
            this.rebuildWidgets();
        }).bounds(left, yb, 44, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.storage_next"), button -> {
            this.page = Math.min(pages - 1, this.page + 1);
            this.rebuildWidgets();
        }).bounds(left + 48, yb, 44, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.region_back"), button -> this.onClose())
                .bounds(left + 280, yb, 60, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);
        int left = left();
        int top = top();
        graphics.drawString(this.font, this.title, this.width / 2 - this.font.width(this.title) / 2, top - 14, 0x66E0FF);
        int pages = Math.max(1, (this.data.regions.size() + ROWS - 1) / ROWS);
        int page = Math.max(0, Math.min(this.page, pages - 1));
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.region_select_header",
                this.data.regions.size(), page + 1, pages), left, top + 22, 0x66E0FF);
        if (this.data.regions.isEmpty()) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.region_select_empty"), left, top + 60, 0x909090);
        }
        int first = page * ROWS;
        for (int i = 0; i < ROWS && first + i < this.data.regions.size(); i++) {
            DeviceScreenDataPacket.RegionEntry entry = this.data.regions.get(first + i);
            String stateName = entry.state >= 0 && entry.state < RegionState.values().length
                    ? RegionState.values()[entry.state].name().toLowerCase(Locale.ROOT) : "none";
            String name = entry.name == null || entry.name.isEmpty()
                    ? Component.translatable("chronoecho.gui.region_unnamed").getString() + " #" + entry.id
                    : entry.name;
            int rowY = top + 96 + i * 15 + 3;
            graphics.drawString(this.font, name, left, rowY, 0xFFFFFF);
            String suffix = "  #" + entry.id + "  " + Component.translatable("chronoecho.state." + stateName).getString()
                    + "  [" + entry.minX + "," + entry.minY + "," + entry.minZ + "]..["
                    + entry.maxX + "," + entry.maxY + "," + entry.maxZ + "]";
            int sx = left + Math.max(120, this.font.width(name) + 10);
            graphics.drawString(this.font, suffix, sx, rowY, 0x909098);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
