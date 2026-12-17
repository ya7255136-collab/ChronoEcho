package com.feiyu.chronoecho.client.screen;

import com.feiyu.chronoecho.client.replay.ReplayCameraController;
import com.feiyu.chronoecho.client.replay.ReplayClientController;
import com.feiyu.chronoecho.history.HistoryTypes.CoverageSpan;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/**
 * 回放终端界面（阶段 3/4/8/25/26）：时间轴、播放/倒放、跳转、镜头、追踪、显示/录制开关、同步房间、
 * 书签/分析/事件/高亮、方块/实体独立透明度、玩家幽灵轮廓（开关/颜色/强度）。
 * 五排按钮紧凑布局，854x480 窗口下全部可见。
 */
public final class ReplayScreen extends Screen {
    private final long regionId;
    private boolean exitingReplay;
    private int contentTop;
    private int timelineLeft;
    private int timelineRight;
    private int timelineTop;
    private int timelineHeight;

    public ReplayScreen(long regionId) {
        super(Component.translatable("chronoecho.gui.replay_title"));
        this.regionId = regionId;
    }

    @Override
    protected void init() {
        ReplayClientController controller = ReplayClientController.get();
        if (!controller.isActive() || controller.getRegionId() != regionId) {
            controller.requestHistory(regionId, 0L, Long.MAX_VALUE);
        }
        int left = this.width / 2 - 170;
        this.contentTop = Math.max(4, (this.height - 236) / 2);
        this.timelineLeft = left;
        this.timelineRight = left + 340;
        this.timelineTop = this.contentTop + 104;
        this.timelineHeight = 12;
        int h = 18;

        // 阶段 74：精简回放终端——只保留可拖动时间线 + 播放/暂停 + 速度/倒放/±1s/±5s + 退出回放。
        int row1 = this.contentTop + 132;
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.replay_play"),
                button -> controller.togglePlaying()).bounds(left, row1, 70, h).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.replay_speed"),
                button -> controller.cycleSpeed()).bounds(left + 74, row1, 56, h).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.replay_reverse"),
                button -> controller.toggleReverse()).bounds(left + 134, row1, 44, h).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.replay_minus5s"),
                button -> controller.step(-100)).bounds(left + 182, row1, 36, h).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.replay_minus1s"),
                button -> controller.step(-20)).bounds(left + 222, row1, 36, h).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.replay_plus1s"),
                button -> controller.step(20)).bounds(left + 262, row1, 36, h).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.replay_plus5s"),
                button -> controller.step(100)).bounds(left + 302, row1, 36, h).build());

        int row2 = this.contentTop + 153;
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.replay_close"),
                button -> {
                    this.exitingReplay = true;
                    this.onClose();
                }).bounds(left, row2, 70, h).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);
        ReplayClientController controller = ReplayClientController.get();
        int left = this.width / 2 - 170;
        int top = this.contentTop;
        graphics.drawString(this.font, this.title,
                this.width / 2 - this.font.width(this.title) / 2, top, 0x66E0FF);
        if (!controller.isMetaReceived() || controller.getRegionId() != regionId) {
            graphics.drawString(this.font,
                    Component.translatable("chronoecho.gui.replay_loading"), left, top + 14, 0xC0C0C0);
            super.render(graphics, mouseX, mouseY, partialTick);
            return;
        }
        long from = controller.getFrom();
        long to = controller.getTo();
        double playhead = controller.getPlayhead();
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.replay_region",
                regionId, controller.getDimension()), left, top + 14, 0xFFFFFF);
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.replay_time",
                String.format(Locale.ROOT, "%.0f", playhead), from, to,
                String.format(Locale.ROOT, "%.2fx", controller.getSpeed())),
                left, top + 27, 0xFFFFFF);
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.replay_stats",
                controller.getEvents().size(), controller.getSnapshots().size(),
                controller.getCoverage().size(),
                Component.translatable(controller.isTruncated()
                        ? "chronoecho.gui.replay_truncated" : "chronoecho.gui.replay_ok")),
                left, top + 40, 0xC0C0C0);
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.replay_play_state",
                Component.translatable(controller.isPlaying()
                        ? (controller.isReverse() ? "chronoecho.gui.replay_state_reversing"
                        : "chronoecho.gui.replay_state_playing")
                        : "chronoecho.gui.replay_state_paused"),
                Component.translatable("chronoecho.gui.replay_world_hint_short")),
                left, top + 53, 0xC0C0C0);
        ReplayCameraController camera = ReplayCameraController.get();
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.replay_camera_state",
                Component.translatable("chronoecho.gui.replay_camera_mode."
                        + camera.getMode().name().toLowerCase(Locale.ROOT)),
                Component.translatable(camera.isBlocksEnabled()
                        ? "chronoecho.gui.on" : "chronoecho.gui.off"),
                Component.translatable(camera.isEntitiesEnabled()
                        ? "chronoecho.gui.on" : "chronoecho.gui.off")), left, top + 66, 0xC0C0C0);
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.replay_camera_pos",
                String.format(Locale.ROOT, "%.1f", camera.getX()),
                String.format(Locale.ROOT, "%.1f", camera.getY()),
                String.format(Locale.ROOT, "%.1f", camera.getZ()),
                String.format(Locale.ROOT, "%.0f", camera.getYaw()),
                String.format(Locale.ROOT, "%.0f", camera.getPitch())), left, top + 79, 0x909090);
        if (!controller.isTimeCovered(playhead)) {
            if (controller.hasChunkCoverage() && controller.anyChunkCoveredAt(playhead)) {
                graphics.drawString(this.font, Component.translatable("chronoecho.gui.replay_partial_gap"),
                        left, top + 92, 0xFFAA66);
            } else {
                graphics.drawString(this.font, Component.translatable("chronoecho.gui.replay_in_gap"),
                        left, top + 92, 0xFF7766);
            }
        }

        // 时间轴：未覆盖（缺口）画暗红底，覆盖区间画青蓝
        int x1 = this.timelineLeft;
        int x2 = this.timelineRight;
        int y1 = this.timelineTop;
        int y2 = y1 + this.timelineHeight;
        graphics.fill(x1, y1, x2, y2, 0x66AA3333);
        for (CoverageSpan coverage : controller.getCoverage()) {
            long start = Math.max(from, coverage.start());
            long end = Math.min(to, coverage.end());
            if (end <= start) {
                continue;
            }
            int cx1 = xOf(start, from, to, x1, x2);
            int cx2 = xOf(end, from, to, x1, x2);
            graphics.fill(cx1, y1 + 2, cx2, y2 - 2, 0xFF1E8EA8);
        }
        int px = xOf(Math.round(playhead), from, to, x1, x2);
        graphics.fill(px - 1, y1 - 4, px + 2, y2 + 4, 0xFFFFFFFF);
        graphics.drawString(this.font, Component.literal(String.valueOf(from)), x1, y2 + 4, 0x909090);
        int toWidth = this.font.width(String.valueOf(to));
        graphics.drawString(this.font, Component.literal(String.valueOf(to)), x2 - toWidth, y2 + 4, 0x909090);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private static int xOf(long time, long from, long to, int x1, int x2) {
        double ratio = (double) (time - from) / (double) Math.max(1L, to - from);
        return x1 + (int) Math.round(ratio * (x2 - x1));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        return handleTimeline(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (super.mouseDragged(mouseX, mouseY, button, dragX, dragY)) {
            return true;
        }
        if (handleTimeline(mouseX, mouseY, button)) {
            return true;
        }
        ReplayCameraController.get().rotate(dragX, dragY);
        return true;
    }

    private boolean handleTimeline(double mouseX, double mouseY, int button) {
        ReplayClientController controller = ReplayClientController.get();
        if (button != 0 || !controller.isMetaReceived()
                || mouseY < timelineTop - 8 || mouseY > timelineTop + timelineHeight + 16
                || mouseX < timelineLeft || mouseX > timelineRight) {
            return false;
        }
        double ratio = (mouseX - timelineLeft) / (double) (timelineRight - timelineLeft);
        controller.setPlayhead(controller.getFrom()
                + ratio * (controller.getTo() - controller.getFrom()));
        return true;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (this.exitingReplay) {
            ReplayClientController controller = ReplayClientController.get();
            controller.clear();
            ReplayCameraController.get().reset();
        }
        super.onClose();
    }
}
