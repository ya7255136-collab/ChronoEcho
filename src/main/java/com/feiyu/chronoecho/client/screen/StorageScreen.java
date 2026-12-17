package com.feiyu.chronoecho.client.screen;

import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.DeviceActionPacket;
import com.feiyu.chronoecho.network.packet.DeviceScreenDataPacket;
import com.feiyu.chronoecho.region.RegionState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/**
 * 阶段 79：时空存储器并入投影仪——投影仪界面点“存储器”打开这个界面（原独立存储器方块保留兼容）。
 * 显示占用/计数/自动清理 + 记录列表（每条右侧“删除”）+ 清理/刷新/翻页/返回。
 */
public final class StorageScreen extends Screen {
    private static final int ROWS = 4;
    private DeviceScreenDataPacket data;
    private int page;

    public StorageScreen(DeviceScreenDataPacket data) {
        super(Component.translatable("chronoecho.gui.device_title_storage"));
        this.data = data;
    }

    public BlockPos pos() {
        return this.data.pos;
    }

    public void updateData(DeviceScreenDataPacket message) {
        this.data = message;
        this.rebuildWidgets();
    }

    private void send(int action) {
        NetworkHandler.sendToServer(new DeviceActionPacket(this.data.pos, action));
    }

    private void send(int action, long regionId) {
        NetworkHandler.sendToServer(new DeviceActionPacket(this.data.pos, action, regionId));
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
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.storage_delete"),
                            button -> send(DeviceActionPacket.STORAGE_DELETE_REGION, entry.id))
                    .bounds(left + 298, top + 96 + i * 15, 42, 14).build());
        }
        int yb = top + 176;
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.storage_prev"), button -> {
            this.page = Math.max(0, this.page - 1);
            this.rebuildWidgets();
        }).bounds(left, yb, 28, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.storage_next"), button -> {
            this.page = Math.min(pages - 1, this.page + 1);
            this.rebuildWidgets();
        }).bounds(left + 32, yb, 28, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.device_refresh"),
                        button -> send(DeviceActionPacket.STORAGE_REFRESH))
                .bounds(left + 64, yb, 34, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.device_clean_one"),
                        button -> send(DeviceActionPacket.STORAGE_CLEAN_ONE))
                .bounds(left + 102, yb, 80, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.device_clean_80"),
                        button -> send(DeviceActionPacket.STORAGE_CLEAN_TO_80))
                .bounds(left + 186, yb, 72, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.region_back"),
                        button -> Minecraft.getInstance().setScreen(new DeviceScreen(this.data)))
                .bounds(left + 262, yb, 36, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.close"), button -> this.onClose())
                .bounds(left + 302, yb, 38, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);
        int left = left();
        int top = top();
        int line = top + 22;
        graphics.drawString(this.font, this.title, this.width / 2 - this.font.width(this.title) / 2, top - 14, 0x66E0FF);
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_pos",
                this.data.pos.getX(), this.data.pos.getY(), this.data.pos.getZ()), left, line, 0xC0C0C0);
        line += 12;
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_storage_used",
                String.format(Locale.ROOT, "%.2f", this.data.usedBytes / 1048576.0),
                String.format(Locale.ROOT, "%.2f", this.data.maxBytes / 1048576.0)), left, line, 0xFFFFFF);
        line += 12;
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_storage_counters",
                this.data.dropped, this.data.written), left, line, 0xFFFFFF);
        line += 12;
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_storage_cleanup",
                Component.translatable(this.data.autoCleanup ? "chronoecho.gui.device_on" : "chronoecho.gui.device_off")),
                left, line, 0xFFFFFF);
        line += 12;
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_storage_hint"), left, line, 0x909090);
        int pages = Math.max(1, (this.data.regions.size() + ROWS - 1) / ROWS);
        int page = Math.max(0, Math.min(this.page, pages - 1));
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.storage_list_header",
                this.data.regions.size(), page + 1, pages), left, top + 82, 0x66E0FF);
        int first = page * ROWS;
        for (int i = 0; i < ROWS && first + i < this.data.regions.size(); i++) {
            DeviceScreenDataPacket.RegionEntry entry = this.data.regions.get(first + i);
            String stateName = entry.state >= 0 && entry.state < RegionState.values().length
                    ? RegionState.values()[entry.state].name().toLowerCase(Locale.ROOT) : "none";
            String label = entry.name == null || entry.name.isEmpty() ? "" : " [" + entry.name + "]";
            String text = "#" + entry.id + label + "  [" + entry.minX + "," + entry.minY + "," + entry.minZ
                    + "]..[" + entry.maxX + "," + entry.maxY + "," + entry.maxZ + "]  "
                    + Component.translatable("chronoecho.state." + stateName).getString()
                    + "  " + Component.translatable("chronoecho.gui.storage_snap_bytes",
                    entry.snapshots, String.format(Locale.ROOT, "%.2f", entry.bytes / 1048576.0)).getString();
            graphics.drawString(this.font, text, left, top + 96 + i * 15 + 3, 0xC0C0C0);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
