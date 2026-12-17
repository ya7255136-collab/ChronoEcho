package com.feiyu.chronoecho.client.screen;

import com.feiyu.chronoecho.client.replay.ReplayClientController;
import com.feiyu.chronoecho.client.replay.ReplayCameraController;
import com.feiyu.chronoecho.event.ChronoEvent;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 回放事件列表（阶段 22，阶段 29 增强）：分页 + 类别筛选 + 自由文本搜索 + 每行事件详情（payload 描述）。
 * - 搜索匹配：事件类型中文名/英文枚举名、坐标、序号/时间、payload 描述（如实体 id、物品 id、玩家名）；
 * - 每行两行显示：第一行“#序号 时间=… 类型 (x, y, z)”，第二行是 payload 详情（过长自动截断）；
 * - 点击某行跳到该事件时间；初始页定位到当前回放时间附近（改搜索/筛选后也重新定位）。
 */
public final class EventListScreen extends Screen {
    private static final int PAGE_SIZE = 5;
    private static final int ROW_HEIGHT = 30;
    private static final int ROW_DRAW_HEIGHT = 28;
    private static final String[] FILTERS = {"all", "blocks", "entities", "items", "containers", "environment",
            "combat", "tracked"};

    private final long regionId;
    private int filterIndex;
    private int page;
    private int top = 10;
    private int rowsStart = 48;
    private String query = "";
    private EditBox searchBox;
    private List<ChronoEvent> view = new ArrayList<>();

    public EventListScreen(long regionId) {
        super(Component.translatable("chronoecho.gui.events_title"));
        this.regionId = regionId;
    }

    /** 阶段 66：可指定初始筛选（如 "tracked"），用于从实体时间线返回事件列表。 */
    public EventListScreen(long regionId, String initialFilter) {
        this(regionId);
        for (int i = 0; i < FILTERS.length; i++) {
            if (FILTERS[i].equals(initialFilter)) {
                this.filterIndex = i;
                break;
            }
        }
        this.page = -1;
    }

    private static boolean matches(EventType type, String filter) {
        return switch (filter) {
            case "blocks" -> type == EventType.BLOCK_SET;
            case "entities" -> type == EventType.ENTITY_SAMPLE || type == EventType.ENTITY_SPAWN
                    || type == EventType.ENTITY_REMOVE || type == EventType.PLAYER_USE_ITEM
                    || type == EventType.PLAYER_ENTER_REGION || type == EventType.PLAYER_LEAVE_REGION
                    || type == EventType.PLAYER_EQUIPMENT || type == EventType.ENTITY_POSE
                    || type == EventType.PLAYER_INVENTORY || type == EventType.ENTITY_EXTRA;
            case "items" -> type == EventType.ITEM_SPAWN || type == EventType.ITEM_SAMPLE
                    || type == EventType.ITEM_COUNT || type == EventType.ITEM_PICKUP || type == EventType.ITEM_REMOVE;
            case "containers" -> type == EventType.CONTAINER_SLOT || type == EventType.CONTAINER_OPEN
                    || type == EventType.CONTAINER_CLOSE;
            case "environment" -> type == EventType.EXPLOSION || type == EventType.LIGHTNING
                    || type == EventType.START || type == EventType.PAUSE || type == EventType.RESUME
                    || type == EventType.STOP || type == EventType.COVERAGE_GAP || type == EventType.FILTER_CHANGE;
            case "combat" -> type == EventType.ENTITY_ATTACK || type == EventType.ENTITY_HURT
                    || type == EventType.ENTITY_DEATH;
            default -> true;
        };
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

    private static boolean matchesQuery(ChronoEvent event, String needle) {
        StringBuilder hay = new StringBuilder();
        hay.append(typeName(event)).append(' ')
                .append(event.type().name()).append(' ')
                .append(event.x()).append(", ").append(event.y()).append(", ").append(event.z()).append(' ')
                .append('#').append(event.seq()).append(' ').append(event.gameTime()).append(' ')
                .append(describeSafe(event));
        return hay.toString().toLowerCase(Locale.ROOT).contains(needle);
    }

    private List<ChronoEvent> filtered() {
        List<ChronoEvent> result = new ArrayList<>();
        String filter = FILTERS[this.filterIndex];
        String needle = this.query == null ? "" : this.query.trim().toLowerCase(Locale.ROOT);
        String trackedFilter = "tracked".equals(filter) ? "tracked" : null;
        String trackedKey = trackedFilter == null ? null : String.valueOf(ReplayCameraController.get().getTracked())
                .toLowerCase(Locale.ROOT);
        for (ChronoEvent event : ReplayClientController.get().getEvents()) {
            boolean categoryOk = trackedFilter != null || matches(event.type(), filter);
            boolean trackedOk = trackedFilter == null
                    || (ReplayCameraController.get().getTracked() != null
                    && describeSafe(event).toLowerCase(Locale.ROOT).contains(trackedKey));
            if (!categoryOk || !trackedOk) {
                continue;
            }
            if (needle.isEmpty() || matchesQuery(event, needle)) {
                result.add(event);
            }
        }
        return result;
    }

    @Override
    protected void init() {
        this.top = Math.max(6, (this.height - 228) / 2);
        int left = this.width / 2 - 170;
        this.rowsStart = this.top + 42;
        this.searchBox = new EditBox(this.font, left, this.top + 14, 340, 14,
                Component.translatable("chronoecho.gui.events_search"));
        this.searchBox.setMaxLength(64);
        this.searchBox.setValue(this.query);
        this.searchBox.setHint(Component.translatable("chronoecho.gui.events_search_hint"));
        this.searchBox.setResponder(text -> {
            this.query = text;
            this.page = -1;
        });
        addRenderableWidget(this.searchBox);

        int controlsY = this.top + 196;
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.events_filter",
                                Component.translatable("chronoecho.gui.events_filter." + FILTERS[filterIndex])),
                        button -> {
                            this.query = this.searchBox == null ? this.query : this.searchBox.getValue();
                            filterIndex = (filterIndex + 1) % FILTERS.length;
                            page = -1;
                            rebuildWidgets();
                        })
                .bounds(left, controlsY, 140, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.events_prev"), button -> {
                    if (page > 0) {
                        page--;
                    }
                })
                .bounds(left + 144, controlsY, 64, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.events_next"), button -> {
                    this.view = filtered();
                    if ((page + 1) * PAGE_SIZE < this.view.size()) {
                        page++;
                    }
                })
                .bounds(left + 212, controlsY, 64, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.events_back"),
                        button -> this.onClose())
                .bounds(left + 280, controlsY, 60, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);
        ReplayClientController controller = ReplayClientController.get();
        int left = this.width / 2 - 170;
        this.view = filtered();
        int pages = Math.max(1, (this.view.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (this.page < 0) {
            double playhead = controller.getPlayhead();
            int index = 0;
            for (int i = 0; i < this.view.size(); i++) {
                if (this.view.get(i).gameTime() <= playhead) {
                    index = i;
                } else {
                    break;
                }
            }
            this.page = index / PAGE_SIZE;
        }
        if (this.page >= pages) {
            this.page = pages - 1;
        }
        if (this.page < 0) {
            this.page = 0;
        }

        graphics.drawString(this.font, this.title,
                this.width / 2 - this.font.width(this.title) / 2, this.top, 0x66E0FF);
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.events_scope",
                regionId, this.view.size(), this.page + 1, pages), left, this.top + 30, 0xC0C0C0);
        if ("tracked".equals(FILTERS[this.filterIndex])) {
            String tracked = ReplayCameraController.get().getTracked() == null ? "-"
                    : ReplayCameraController.get().getTracked().toString();
            if (tracked.length() > 8) {
                tracked = tracked.substring(0, 8) + "…";
            }
            String text = Component.translatable("chronoecho.gui.events_tracked_scope", tracked).getString();
            graphics.drawString(this.font, text, left + 250, this.top + 30, 0x8FE8FF);
        }
        if ("tracked".equals(FILTERS[this.filterIndex]) && ReplayCameraController.get().getTracked() == null
                && this.view.isEmpty()) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.events_no_tracked"),
                    left + 4, this.rowsStart + 6, 0xFFAA88);
        }

        if (this.view.isEmpty()) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.events_empty"),
                    left + 4, this.rowsStart + 6, 0xFFAA88);
        } else {
            int start = this.page * PAGE_SIZE;
            for (int i = 0; i < PAGE_SIZE && start + i < this.view.size(); i++) {
                ChronoEvent event = this.view.get(start + i);
                int rowY = this.rowsStart + i * ROW_HEIGHT;
                boolean hover = mouseX >= left && mouseX <= left + 340 && mouseY >= rowY && mouseY <= rowY + ROW_DRAW_HEIGHT;
                graphics.fill(left, rowY, left + 340, rowY + ROW_DRAW_HEIGHT, hover ? 0xCC4A4A4A : 0xAA333333);
                graphics.fill(left, rowY, left + 340, rowY + 1, 0xFF7A7A7A);
                graphics.fill(left, rowY + ROW_DRAW_HEIGHT - 1, left + 340, rowY + ROW_DRAW_HEIGHT, 0xFF555555);
                Component first = Component.translatable("chronoecho.gui.events_row", String.valueOf(event.seq()),
                        String.valueOf(event.gameTime()), typeName(event),
                        event.x() + ", " + event.y() + ", " + event.z());
                graphics.drawString(this.font, first, left + 4, rowY + 3, 0xFFFFFF);
                String detail = describeSafe(event);
                if (detail.isEmpty()) {
                    detail = "-";
                }
                if (this.font.width(detail) > 294) {
                    detail = this.font.plainSubstrByWidth(detail, 284) + "…";
                }
                graphics.drawString(this.font, Component.literal(detail), left + 6, rowY + 15, 0xB0B0B0);
                // 阶段 65：每行右侧“详情”按钮（打开事件详情弹窗/复制），不改变“点击行跳转”的行为
                int bx = left + 304;
                int by = rowY + 6;
                boolean hoverDetail = mouseX >= bx && mouseX <= bx + 34 && mouseY >= by && mouseY <= by + 18;
                graphics.fill(bx, by, bx + 34, by + 18, hoverDetail ? 0xCC5A6A7A : 0xAA3A4A5A);
                Component detailLabel = Component.translatable("chronoecho.gui.events_detail");
                graphics.drawString(this.font, detailLabel, bx + 17 - this.font.width(detailLabel) / 2,
                        by + 5, 0xFFFFFF);
            }
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (button != 0) {
            return false;
        }
        int left = this.width / 2 - 170;
        if (mouseX < left || mouseX > left + 340) {
            return false;
        }
        int start = this.page * PAGE_SIZE;
        for (int i = 0; i < PAGE_SIZE && start + i < this.view.size(); i++) {
            int rowY = this.rowsStart + i * ROW_HEIGHT;
            if (mouseY >= rowY && mouseY <= rowY + ROW_DRAW_HEIGHT) {
                ChronoEvent event = this.view.get(start + i);
                if (mouseX >= left + 304 && mouseX <= left + 338 && mouseY >= rowY + 6 && mouseY <= rowY + 24) {
                    Minecraft.getInstance().setScreen(new EventDetailScreen(regionId, this, event));
                    return true;
                }
                ReplayClientController.get().setPlayhead(event.gameTime());
                Minecraft.getInstance().setScreen(new ReplayScreen(regionId));
                return true;
            }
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
