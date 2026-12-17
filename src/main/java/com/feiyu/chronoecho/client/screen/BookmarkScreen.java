package com.feiyu.chronoecho.client.screen;

import com.feiyu.chronoecho.client.replay.ReplayClientController;
import com.feiyu.chronoecho.history.HistoryTypes.BookmarkInfo;
import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.BookmarkActionPacket;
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
 * 回放书签界面（阶段 18，阶段 31 增强）：搜索、分页、点击跳转、改名、删除、在当前时间添加。
 * 每行：[名称 (t=时间)]（点击跳转）| [改名] | [删除]；下方输入框用于“添加当前”或“保存改名”。
 * 书签改动通过 BookmarkActionPacket 发给服务器，服务器校验权限后回发最新列表（BookmarkListPacket）。
 */
public final class BookmarkScreen extends Screen {
    private static final int PAGE_SIZE = 5;
    private static final int ROW_HEIGHT = 22;
    private static final int ROW_DRAW_HEIGHT = 20;
    private static final int NAME_BUTTON_WIDTH = 236;

    private record Row(int index, BookmarkInfo mark) {
    }

    private final long regionId;
    private int top = 4;
    private int rowsStart = 50;
    private int page;
    /** 阶段 63：删除确认——第一次点“删除”只标记，3 秒内再点同一行“确认删除?”才真正删除。 */
    private int pendingDeleteIndex = -1;
    private long pendingDeleteAt;
    /** 阶段 64：拖拽排序——按下记录在行名称区，拖动超过 4 像素进入拖拽，松开发 MOVE。 */
    private int pressDragIndex = -1;
    private double pressDragY;
    private boolean dragging;
    private int dragTargetRow = -1;
    /** 阶段 65：跨页拖拽——拖到列表上/下边缘停住即可翻页（带滞回，避免连续翻页）。 */
    private long dragPageFlipAt;
    private String query = "";
    private String nameText = "";
    private int renameIndex = -1;
    private EditBox searchBox;
    private EditBox nameBox;
    private List<Row> rows = new ArrayList<>();

    public BookmarkScreen(long regionId) {
        super(Component.translatable("chronoecho.gui.bookmark_title"));
        this.regionId = regionId;
    }

    private List<Row> filteredRows() {
        List<Row> result = new ArrayList<>();
        List<BookmarkInfo> all = ReplayClientController.get().getBookmarks();
        String needle = this.query == null ? "" : this.query.trim().toLowerCase(Locale.ROOT);
        for (int i = 0; i < all.size(); i++) {
            BookmarkInfo mark = all.get(i);
            String hay = (mark.name() + " " + mark.time() + " t=" + mark.time()).toLowerCase(Locale.ROOT);
            if (needle.isEmpty() || hay.contains(needle)) {
                result.add(new Row(i, mark));
            }
        }
        return result;
    }

    @Override
    protected void init() {
        this.top = Math.max(4, (this.height - 232) / 2);
        int left = this.width / 2 - 170;
        this.rowsStart = this.top + 46;

        this.searchBox = new EditBox(this.font, left, this.top + 14, 340, 14,
                Component.translatable("chronoecho.gui.bookmark_search"));
        this.searchBox.setMaxLength(64);
        this.searchBox.setValue(this.query);
        this.searchBox.setHint(Component.translatable("chronoecho.gui.bookmark_search_hint"));
        this.searchBox.setResponder(text -> {
            this.query = text;
            this.page = -1;
        });
        addRenderableWidget(this.searchBox);

        int editY = this.top + 164;
        this.nameBox = new EditBox(this.font, left, editY, 150, 18,
                Component.translatable("chronoecho.gui.bookmark_name"));
        this.nameBox.setMaxLength(32);
        this.nameBox.setValue(this.nameText);
        this.nameBox.setHint(Component.translatable("chronoecho.gui.bookmark_name_hint"));
        this.nameBox.setResponder(text -> this.nameText = text);
        addRenderableWidget(this.nameBox);
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.bookmark_add_here"), b -> {
                    ReplayClientController controller = ReplayClientController.get();
                    long time = Math.round(controller.getPlayhead());
                    String name = this.nameBox.getValue().trim();
                    if (name.isEmpty()) {
                        name = "t=" + time;
                    }
                    NetworkHandler.sendToServer(new BookmarkActionPacket(regionId, BookmarkActionPacket.ADD, 0, time, name));
                    this.nameBox.setValue("");
                    this.nameText = "";
                })
                .bounds(left + 154, editY, 64, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.bookmark_rename_save"), b -> {
                    String name = this.nameBox.getValue().trim();
                    if (this.renameIndex >= 0 && !name.isEmpty()) {
                        NetworkHandler.sendToServer(new BookmarkActionPacket(regionId,
                                BookmarkActionPacket.RENAME, this.renameIndex, 0, name));
                    }
                    this.renameIndex = -1;
                    this.nameBox.setValue("");
                    this.nameText = "";
                })
                .bounds(left + 222, editY, 56, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.bookmark_cancel"), b -> {
                    this.renameIndex = -1;
                    this.nameBox.setValue("");
                    this.nameText = "";
                })
                .bounds(left + 282, editY, 58, 18).build());

        int controlsY = this.top + 188;
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.events_prev"), b -> {
                    if (page > 0) {
                        page--;
                    }
                })
                .bounds(left, controlsY, 110, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.events_next"), b -> {
                    List<Row> view = filteredRows();
                    if ((page + 1) * PAGE_SIZE < view.size()) {
                        page++;
                    }
                })
                .bounds(left + 114, controlsY, 110, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.bookmark_back"),
                        b -> Minecraft.getInstance().setScreen(new ReplayScreen(regionId)))
                .bounds(left + 228, controlsY, 112, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);
        ReplayClientController controller = ReplayClientController.get();
        int left = this.width / 2 - 170;
        this.rows = filteredRows();
        int pages = Math.max(1, (this.rows.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (this.page < 0) {
            double playhead = controller.getPlayhead();
            int index = 0;
            for (int i = 0; i < this.rows.size(); i++) {
                if (this.rows.get(i).mark().time() <= playhead) {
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
        graphics.drawString(this.font,
                Component.translatable("chronoecho.gui.bookmark_scope", regionId, this.rows.size()),
                left, this.top + 34, 0xC0C0C0);
        if (this.renameIndex >= 0) {
            String renameName = "";
            List<BookmarkInfo> all = controller.getBookmarks();
            if (this.renameIndex < all.size()) {
                renameName = all.get(this.renameIndex).name();
            }
            graphics.drawString(this.font,
                    Component.translatable("chronoecho.gui.bookmark_rename_mode", this.renameIndex, renameName),
                    left + 210, this.top + 34, 0x8FE8FF);
        }

        if (this.rows.isEmpty()) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.bookmark_empty"),
                    left + 2, this.rowsStart + 6, 0xFFAA88);
        } else {
            int start = this.page * PAGE_SIZE;
            for (int i = 0; i < PAGE_SIZE && start + i < this.rows.size(); i++) {
                Row row = this.rows.get(start + i);
                BookmarkInfo mark = row.mark();
                int y = this.rowsStart + i * ROW_HEIGHT;
                boolean hoverRow = mouseX >= left && mouseX <= left + NAME_BUTTON_WIDTH
                        && mouseY >= y && mouseY <= y + ROW_DRAW_HEIGHT;
                graphics.fill(left, y, left + NAME_BUTTON_WIDTH, y + ROW_DRAW_HEIGHT,
                        hoverRow ? 0xCC4A4A4A : 0xAA333333);
                graphics.fill(left, y, left + NAME_BUTTON_WIDTH, y + 1, 0xFF7A7A7A);
                String label = mark.name() + "  (t=" + mark.time() + ")";
                if (this.font.width(label) > NAME_BUTTON_WIDTH - 12) {
                    label = this.font.plainSubstrByWidth(label, NAME_BUTTON_WIDTH - 18) + "…";
                }
                graphics.drawString(this.font, Component.literal(label), left + 5, y + 5, 0xFFFFFF);

                boolean hoverRename = mouseX >= left + 240 && mouseX <= left + 288 && mouseY >= y && mouseY <= y + ROW_DRAW_HEIGHT;
                graphics.fill(left + 240, y, left + 288, y + ROW_DRAW_HEIGHT,
                        hoverRename ? 0xCC5A5A5A : 0xAA444444);
                if (this.renameIndex == row.index()) {
                    graphics.fill(left + 240, y, left + 288, y + 1, 0xFFFFD060);
                }
                drawCentered(graphics, Component.translatable("chronoecho.gui.bookmark_rename"),
                        left + 264, y + 6, 0xFFFFFF);
                boolean confirming = this.pendingDeleteIndex == row.index();
                boolean hoverDelete = mouseX >= left + 292 && mouseX <= left + 340 && mouseY >= y && mouseY <= y + ROW_DRAW_HEIGHT;
                graphics.fill(left + 292, y, left + 340, y + ROW_DRAW_HEIGHT,
                        confirming ? 0xDD8A2424 : (hoverDelete ? 0xCC6A4444 : 0xAA444444));
                drawCentered(graphics, Component.translatable(confirming
                                ? "chronoecho.gui.bookmark_delete_confirm" : "chronoecho.gui.bookmark_delete"),
                        left + 316, y + 6, 0xFFFFFF);
            }
        }
        if (this.pendingDeleteIndex >= 0) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.bookmark_delete_hint"),
                    left, this.height - 14, 0xFFB0B0);
        }
        if (this.dragging && this.dragTargetRow >= 0) {
            int markerY = this.rowsStart + this.dragTargetRow * ROW_HEIGHT - 1;
            graphics.fill(left, markerY, left + 340, markerY + 2, 0xFFFFD060);
        }
        if (this.dragging) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.bookmark_drag_hint"),
                    left, this.height - 24, 0xFFE080);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void drawCentered(GuiGraphics graphics, Component text, int centerX, int y, int color) {
        graphics.drawString(this.font, text, centerX - this.font.width(text) / 2, y, color);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (button != 0) {
            return false;
        }
        if (this.pendingDeleteIndex >= 0 && System.currentTimeMillis() - this.pendingDeleteAt > 3000L) {
            this.pendingDeleteIndex = -1;
        }
        int left = this.width / 2 - 170;
        int start = this.page * PAGE_SIZE;
        for (int i = 0; i < PAGE_SIZE && start + i < this.rows.size(); i++) {
            Row row = this.rows.get(start + i);
            int y = this.rowsStart + i * ROW_HEIGHT;
            if (mouseY < y || mouseY > y + ROW_DRAW_HEIGHT) {
                continue;
            }
            if (mouseX >= left && mouseX <= left + NAME_BUTTON_WIDTH) {
                // 阶段 64：按下先记录；松开时没拖动才当点击跳转，拖动超过 4px 变成排序拖拽
                this.pressDragIndex = row.index();
                this.pressDragY = mouseY;
                this.dragging = false;
                this.dragTargetRow = i;
                this.dragPageFlipAt = System.currentTimeMillis();
                return true;
            }
            if (mouseX >= left + 240 && mouseX <= left + 288) {
                this.renameIndex = row.index();
                this.nameText = row.mark().name();
                this.nameBox.setValue(this.nameText);
                return true;
            }
            if (mouseX >= left + 292 && mouseX <= left + 340) {
                long now = System.currentTimeMillis();
                if (this.pendingDeleteIndex != row.index()
                        || now - this.pendingDeleteAt > 3000L) {
                    // 第一次点击：只进入确认状态，3 秒内再点同一行才删除
                    this.pendingDeleteIndex = row.index();
                    this.pendingDeleteAt = now;
                    return true;
                }
                this.pendingDeleteIndex = -1;
                NetworkHandler.sendToServer(new BookmarkActionPacket(regionId,
                        BookmarkActionPacket.DELETE, row.index(), 0, ""));
                if (this.renameIndex == row.index()) {
                    this.renameIndex = -1;
                    this.nameBox.setValue("");
                    this.nameText = "";
                } else if (this.renameIndex > row.index()) {
                    this.renameIndex--;
                }
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button == 0 && this.pressDragIndex >= 0) {
            if (!this.dragging && Math.abs(mouseY - this.pressDragY) > 4.0) {
                this.dragging = true;
            }
            if (this.dragging) {
                int viewCount = Math.min(PAGE_SIZE, Math.max(0, this.rows.size() - this.page * PAGE_SIZE));
                int pages = Math.max(1, (this.rows.size() + PAGE_SIZE - 1) / PAGE_SIZE);
                long now = System.currentTimeMillis();
                int local = (int) Math.floor((mouseY - this.rowsStart) / ROW_HEIGHT);
                if (local < 0 && this.page > 0 && now - this.dragPageFlipAt > 350L) {
                    this.page--;
                    this.dragPageFlipAt = now;
                    this.dragTargetRow = Math.max(0,
                            Math.min(PAGE_SIZE, this.rows.size() - this.page * PAGE_SIZE) - 1);
                } else if (local >= viewCount && this.page < pages - 1 && now - this.dragPageFlipAt > 350L) {
                    this.page++;
                    this.dragPageFlipAt = now;
                    this.dragTargetRow = 0;
                } else if (viewCount > 0) {
                    this.dragTargetRow = Math.max(0, Math.min(viewCount - 1, local));
                }
                return true;
            }
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && this.pressDragIndex >= 0) {
            int from = this.pressDragIndex;
            boolean wasDragging = this.dragging;
            int to = this.page * PAGE_SIZE + Math.max(0, this.dragTargetRow);
            this.pressDragIndex = -1;
            this.dragging = false;
            this.dragTargetRow = -1;
            if (wasDragging) {
                if (to >= this.rows.size()) {
                    to = this.rows.size() - 1;
                }
                if (to != from && to >= 0) {
                    NetworkHandler.sendToServer(new BookmarkActionPacket(regionId,
                            BookmarkActionPacket.MOVE, from, to, ""));
                }
                return true;
            }
            if (from >= 0 && from < this.rows.size()) {
                ReplayClientController.get().setPlayhead(this.rows.get(from).mark().time());
                Minecraft.getInstance().setScreen(new ReplayScreen(regionId));
                return true;
            }
        }
        return super.mouseReleased(mouseX, mouseY, button);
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
