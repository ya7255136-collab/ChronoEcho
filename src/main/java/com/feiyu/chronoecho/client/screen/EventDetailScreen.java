package com.feiyu.chronoecho.client.screen;

import com.feiyu.chronoecho.event.ChronoEvent;
import com.feiyu.chronoecho.event.EventPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

/**
 * 阶段 65：事件详情弹窗（独立界面）——展示单个事件的完整信息（含不截断的 payload 描述），
 * 并支持“复制详情”到系统剪贴板；返回列表时保留原事件列表的搜索/筛选/页码状态。
 */
public final class EventDetailScreen extends Screen {
    private final long regionId;
    private final EventListScreen parent;
    private final ChronoEvent event;
    private String status = "";

    public EventDetailScreen(long regionId, EventListScreen parent, ChronoEvent event) {
        super(Component.translatable("chronoecho.gui.events_detail_title"));
        this.regionId = regionId;
        this.parent = parent;
        this.event = event;
    }

    private static String typeName(ChronoEvent event) {
        return Component.translatable("chronoecho.event_type."
                + event.type().name().toLowerCase(Locale.ROOT)).getString();
    }

    private static String describeSafe(ChronoEvent event) {
        try {
            return EventPayloads.describe(event);
        } catch (RuntimeException e) {
            return "";
        }
    }

    private String headerLine() {
        return Component.translatable("chronoecho.gui.events_row", String.valueOf(event.seq()),
                String.valueOf(event.gameTime()), typeName(event),
                event.x() + ", " + event.y() + ", " + event.z()).getString()
                + "  [" + event.type().name() + "]";
    }

    /** 复制到剪贴板的文本：单行头 + 完整 payload 描述 + 原始字节数。 */
    private String copyText() {
        String desc = describeSafe(event);
        if (desc.isEmpty()) {
            desc = "-";
        }
        return headerLine() + "\n" + desc + "\n"
                + Component.translatable("chronoecho.gui.events_detail_bytes", String.valueOf(event.data().length)).getString()
                + " region=" + regionId;
    }

    @Override
    protected void init() {
        int left = this.width / 2 - 170;
        int bottom = Math.max(this.height - 30, 200);
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.events_detail_copy"), b -> {
            Minecraft.getInstance().keyboardHandler.setClipboard(this.copyText());
            this.status = Component.translatable("chronoecho.gui.events_detail_copied").getString();
        }).bounds(left, bottom, 160, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.events_detail_back"), b -> this.onClose())
                .bounds(left + 170, bottom, 170, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);
        int left = this.width / 2 - 170;
        int top = Math.max(8, (this.height - 228) / 2);
        graphics.fill(left - 6, top - 6, left + 346, Math.max(this.height - 34, 200) - 4, 0xCC101820);
        graphics.drawString(this.font, this.title,
                this.width / 2 - this.font.width(this.title) / 2, top, 0x66E0FF);
        graphics.drawString(this.font, Component.literal(this.headerLine()), left, top + 14, 0xFFFFFF);
        String bytes = Component.translatable("chronoecho.gui.events_detail_bytes",
                String.valueOf(event.data().length)).getString();
        graphics.drawString(this.font, bytes, left, top + 26, 0xC0C0C0);
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.events_detail_payload"),
                left, top + 40, 0x8FE8FF);
        String desc = describeSafe(event);
        if (desc.isEmpty()) {
            desc = "-";
        }
        List<net.minecraft.util.FormattedCharSequence> lines =
                this.font.split(Component.literal(desc), 332);
        int maxLines = Math.max(1, (Math.max(this.height - 34, 200) - 8 - (top + 52)) / 10);
        int y = top + 52;
        for (int i = 0; i < lines.size() && i < maxLines; i++) {
            graphics.drawString(this.font, lines.get(i), left, y, 0xE0E0E0);
            y += 10;
        }
        if (lines.size() > maxLines) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.events_detail_more"),
                    left, y, 0xFFAA88);
        }
        if (!this.status.isEmpty()) {
            graphics.drawString(this.font, Component.literal(this.status), left, Math.max(this.height - 46, 184),
                    0x8CFF8C);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(this.parent);
    }
}
