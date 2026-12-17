package com.feiyu.chronoecho.client.screen;

import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.CoreActionPacket;
import com.feiyu.chronoecho.network.packet.CoreScreenDataPacket;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.region.RegionState;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Locale;

public final class CoreScreen extends Screen {
    private final CoreScreenDataPacket data;
    private final String stateName;

    public CoreScreen(CoreScreenDataPacket data) {
        super(Component.translatable("chronoecho.gui.core_title"));
        this.data = data;
        RegionState[] states = RegionState.values();
        int index = data.state >= 0 && data.state < states.length ? data.state : 0;
        this.stateName = states[index].name().toLowerCase(Locale.ROOT);
    }

    @Override
    protected void init() {
        int left = this.width / 2 - 150;
        int y = this.height / 2 - 80 + 92;
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.start"),
                button -> action(RegionManager.Action.START)).bounds(left, y, 72, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.pause"),
                button -> action(RegionManager.Action.PAUSE)).bounds(left + 78, y, 72, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.resume"),
                button -> action(RegionManager.Action.RESUME)).bounds(left + 156, y, 72, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.stop"),
                button -> action(RegionManager.Action.STOP)).bounds(left + 234, y, 66, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.show_boundary"),
                button -> action(RegionManager.Action.SHOW_BOUNDARY)).bounds(left, y + 26, 150, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.close"),
                button -> this.onClose()).bounds(left + 156, y + 26, 72, 20).build());
    }

    private void action(RegionManager.Action action) {
        NetworkHandler.sendToServer(new CoreActionPacket(data.regionId, action.ordinal()));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);
        int left = this.width / 2 - 150;
        int top = this.height / 2 - 80;
        graphics.drawString(this.font, this.title, this.width / 2 - this.font.width(this.title) / 2,
                top, 0x66E0FF);
        graphics.drawString(this.font,
                Component.translatable("chronoecho.gui.region_id", data.regionId), left, top + 24, 0xFFFFFF);
        graphics.drawString(this.font,
                Component.translatable("chronoecho.gui.state",
                        Component.translatable("chronoecho.state." + stateName)),
                left, top + 40, 0xFFFFFF);
        graphics.drawString(this.font,
                Component.translatable("chronoecho.gui.core_pos",
                        data.core.getX(), data.core.getY(), data.core.getZ()),
                left, top + 56, 0xC0C0C0);
        graphics.drawString(this.font,
                Component.translatable("chronoecho.gui.bounds",
                        data.minX, data.minY, data.minZ, data.maxX, data.maxY, data.maxZ),
                left, top + 70, 0xC0C0C0);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
