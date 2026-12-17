package com.feiyu.chronoecho.client.screen;

import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.DeviceActionPacket;
import com.feiyu.chronoecho.network.packet.RenameRegionPacket;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/**
 * 阶段 79：点“停止”后给这次记录的投影命名。
 * 确定 = 停止记录 + 命名；跳过 = 只停止不命名；ESC/取消 = 取消（不停止）。
 */
public final class NameRecordingScreen extends Screen {
    private final long regionId;
    private final BlockPos projectorPos;
    private final String currentName;
    private EditBox box;

    public NameRecordingScreen(long regionId, BlockPos projectorPos, String currentName) {
        super(Component.translatable("chronoecho.gui.name_title"));
        this.regionId = regionId;
        this.projectorPos = projectorPos;
        this.currentName = currentName == null ? "" : currentName;
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        int cy = this.height / 2;
        this.box = new EditBox(this.font, cx - 110, cy - 30, 220, 20, Component.translatable("chronoecho.gui.name_title"));
        this.box.setMaxLength(32);
        this.box.setValue(this.currentName);
        this.box.setFocused(true);
        addRenderableWidget(this.box);
        this.setFocused(this.box);
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.name_confirm"), button -> {
            String name = this.box == null ? "" : this.box.getValue().trim();
            // 先改名、后停止：停止时的界面刷新数据（DeviceScreenDataPacket）就会带上新名字。
            NetworkHandler.sendToServer(new RenameRegionPacket(this.regionId, name));
            NetworkHandler.sendToServer(new DeviceActionPacket(this.projectorPos, DeviceActionPacket.RECORD_STOP));
            this.onClose();
        }).bounds(cx - 110, cy + 2, 100, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.name_skip"), button -> {
            NetworkHandler.sendToServer(new DeviceActionPacket(this.projectorPos, DeviceActionPacket.RECORD_STOP));
            this.onClose();
        }).bounds(cx - 4, cy + 2, 100, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.cancel"), button -> this.onClose())
                .bounds(cx + 102, cy + 2, 60, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);
        int cx = this.width / 2;
        graphics.drawString(this.font, this.title, cx - this.font.width(this.title) / 2, this.height / 2 - 72, 0x66E0FF);
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.name_hint"), cx - 170, this.height / 2 + 32, 0xA0A0A8);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 257 || keyCode == 335) { // Enter
            String name = this.box == null ? "" : this.box.getValue().trim();
            NetworkHandler.sendToServer(new RenameRegionPacket(this.regionId, name));
            NetworkHandler.sendToServer(new DeviceActionPacket(this.projectorPos, DeviceActionPacket.RECORD_STOP));
            this.onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
