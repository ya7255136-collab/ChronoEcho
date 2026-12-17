package com.feiyu.chronoecho.client.screen;

import com.feiyu.chronoecho.client.replay.ReplayCameraController;
import com.feiyu.chronoecho.client.replay.ReplayClientController;
import com.feiyu.chronoecho.event.ChronoEvent;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 阶段 66：追踪实体动作时间线——把该实体的逐条事件按“同类型且相邻间隔 ≤ 120 tick”聚合成动作区间，
 * 在一条横向时间条上按类型着色画出，并列出动作摘要；点击时间条或动作行可跳到该时间。
 * 只读控制器已加载的事件窗口，不额外请求数据。
 */
public final class EntityTimelineScreen extends Screen {
    /** 相邻同类型事件间隔 ≤ 该值才合并进同一动作区间。 */
    private static final long MERGE_GAP = 120L;
    private static final int MAX_ACTIONS = 9;
    private static final int ROW_H = 13;

    private record Action(EventType type, long start, long end, int count) {
    }

    private final long regionId;
    private final List<Action> actions = new ArrayList<>();
    private int eventCount;
    private int top;
    private int barLeft;
    private int barRight;
    private int barTop;
    private int barHeight = 14;
    private long minTime;
    private long maxTime;
    private UUID tracked;

    public EntityTimelineScreen(long regionId) {
        super(Component.translatable("chronoecho.gui.timeline_title"));
        this.regionId = regionId;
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

    private void computeActions() {
        this.actions.clear();
        this.eventCount = 0;
        ReplayClientController controller = ReplayClientController.get();
        this.tracked = ReplayCameraController.get().getTracked();
        this.minTime = controller.getFrom();
        this.maxTime = Math.max(controller.getTo(), controller.getFrom() + 1L);
        if (this.tracked == null) {
            return;
        }
        String key = this.tracked.toString().toLowerCase(Locale.ROOT);
        Action last = null;
        for (ChronoEvent event : controller.getEvents()) {
            if (!describeSafe(event).toLowerCase(Locale.ROOT).contains(key)) {
                continue;
            }
            this.eventCount++;
            if (last != null && last.type == event.type() && event.gameTime() - last.end <= MERGE_GAP) {
                last = new Action(last.type, last.start, event.gameTime(), last.count + 1);
                this.actions.set(this.actions.size() - 1, last);
            } else {
                last = new Action(event.type(), event.gameTime(), event.gameTime(), 1);
                this.actions.add(last);
            }
        }
    }

    private int xOf(long time) {
        if (this.maxTime <= this.minTime) {
            return this.barLeft;
        }
        double ratio = (double) (time - this.minTime) / (double) (this.maxTime - this.minTime);
        ratio = Math.max(0.0, Math.min(1.0, ratio));
        return this.barLeft + (int) Math.round(ratio * (this.barRight - this.barLeft));
    }

    private long timeOf(int x) {
        if (this.barRight <= this.barLeft) {
            return this.minTime;
        }
        double ratio = (double) (x - this.barLeft) / (double) (this.barRight - this.barLeft);
        ratio = Math.max(0.0, Math.min(1.0, ratio));
        return this.minTime + Math.round(ratio * (this.maxTime - this.minTime));
    }

    private static int colorFor(EventType type) {
        return switch (type) {
            case ENTITY_SAMPLE -> 0xFF9A9A9A;
            case ENTITY_SPAWN -> 0xFF4FC3F7;
            case ENTITY_REMOVE -> 0xFFB060FF;
            case ENTITY_HURT -> 0xFFFF5555;
            case ENTITY_DEATH -> 0xFF202020;
            case ENTITY_ATTACK -> 0xFFFF9A2E;
            case PLAYER_USE_ITEM -> 0xFF55DD55;
            case PLAYER_EQUIPMENT, PLAYER_INVENTORY, ENTITY_EXTRA -> 0xFF55A0FF;
            case ENTITY_POSE -> 0xFF33CCCC;
            default -> 0xFFBBAA55;
        };
    }

    private void seek(long time) {
        ReplayClientController.get().setPlayhead(time);
        Minecraft.getInstance().setScreen(new ReplayScreen(regionId));
    }

    @Override
    protected void init() {
        this.top = Math.max(6, (this.height - 228) / 2);
        int left = this.width / 2 - 170;
        this.barLeft = left;
        this.barRight = left + 340;
        this.barTop = this.top + 54;
        int controlsY = this.top + 196;
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.timeline_back_events"),
                        b -> Minecraft.getInstance().setScreen(new EventListScreen(regionId, "tracked")))
                .bounds(left, controlsY, 110, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.timeline_back_replay"),
                        b -> Minecraft.getInstance().setScreen(new ReplayScreen(regionId)))
                .bounds(left + 114, controlsY, 110, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.events_back"),
                        b -> this.onClose())
                .bounds(left + 228, controlsY, 112, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);
        this.computeActions();
        int left = this.width / 2 - 170;
        long playhead = Math.round(ReplayClientController.get().getPlayhead());
        graphics.drawString(this.font, this.title,
                this.width / 2 - this.font.width(this.title) / 2, this.top, 0x66E0FF);
        String trackedText = this.tracked == null ? "-" : this.tracked.toString();
        if (trackedText.length() > 8) {
            trackedText = trackedText.substring(0, 8) + "…";
        }
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.timeline_scope",
                trackedText, String.valueOf(this.eventCount), String.valueOf(this.actions.size())),
                left, this.top + 14, 0xC0C0C0);
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.timeline_hint"),
                left, this.top + 26, 0x8A8A8A);

        if (this.tracked == null) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.timeline_untracked"),
                    left, this.top + 64, 0xFFAA88);
        } else if (this.eventCount == 0) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.timeline_no_events"),
                    left, this.top + 64, 0xFFAA88);
        } else {
            // 时间条：背景 + 各动作区间（按事件类型着色，最小 2px）+ 当前回放时间竖线
            graphics.fill(this.barLeft, this.barTop, this.barRight, this.barTop + this.barHeight, 0xAA2A2A2A);
            graphics.fill(this.barLeft, this.barTop, this.barRight, this.barTop + 1, 0x66FFFFFF);
            for (Action action : this.actions) {
                int x1 = this.xOf(action.start);
                int x2 = Math.max(this.xOf(action.end), x1 + 2);
                if (x2 > this.barRight) {
                    x2 = this.barRight;
                }
                graphics.fill(x1, this.barTop + 2, x2, this.barTop + this.barHeight - 2, colorFor(action.type));
            }
            int px = this.xOf(playhead);
            graphics.fill(px - 1, this.barTop - 4, px + 1, this.barTop + this.barHeight + 4, 0xFFFFFFFF);
            graphics.drawString(this.font, Component.literal(String.valueOf(this.minTime)),
                    this.barLeft, this.barTop + this.barHeight + 6, 0xB0B0B0);
            String end = String.valueOf(this.maxTime);
            graphics.drawString(this.font, Component.literal(end),
                    this.barRight - this.font.width(end), this.barTop + this.barHeight + 6, 0xB0B0B0);

            int y = this.barTop + this.barHeight + 22;
            for (int i = 0; i < this.actions.size() && i < MAX_ACTIONS; i++) {
                Action action = this.actions.get(i);
                boolean hover = mouseX >= left && mouseX <= left + 340 && mouseY >= y - 1 && mouseY <= y + ROW_H - 3;
                if (hover) {
                    graphics.fill(left, y - 1, left + 340, y + ROW_H - 3, 0x55FFFFFF);
                }
                graphics.fill(left, y + 1, left + 7, y + 8, colorFor(action.type));
                graphics.drawString(this.font, Component.translatable("chronoecho.gui.timeline_action",
                        String.valueOf(action.start), String.valueOf(action.end),
                        Component.translatable("chronoecho.event_type."
                                + action.type.name().toLowerCase(Locale.ROOT)), String.valueOf(action.count)),
                        left + 12, y, 0xFFFFFF);
                y += ROW_H;
            }
            if (this.actions.size() > MAX_ACTIONS) {
                graphics.drawString(this.font, Component.translatable("chronoecho.gui.timeline_more",
                        String.valueOf(this.actions.size() - MAX_ACTIONS)), left + 12, y, 0x8A8A8A);
            }
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (button != 0 || this.tracked == null || this.actions.isEmpty()) {
            return false;
        }
        int left = this.width / 2 - 170;
        if (mouseX >= this.barLeft && mouseX <= this.barRight
                && mouseY >= this.barTop - 2 && mouseY <= this.barTop + this.barHeight + 2) {
            this.seek(this.timeOf((int) mouseX));
            return true;
        }
        int y = this.barTop + this.barHeight + 22;
        for (int i = 0; i < this.actions.size() && i < MAX_ACTIONS; i++) {
            if (mouseX >= left && mouseX <= left + 340 && mouseY >= y - 1 && mouseY <= y + ROW_H - 3) {
                this.seek(this.actions.get(i).start);
                return true;
            }
            y += ROW_H;
        }
        return false;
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
