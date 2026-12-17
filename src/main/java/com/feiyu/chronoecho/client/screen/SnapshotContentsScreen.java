package com.feiyu.chronoecho.client.screen;

import com.feiyu.chronoecho.client.replay.ReplayClientController;
import com.feiyu.chronoecho.event.ChronoEvent;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.history.HistoryTypes.SnapshotInfo;
import com.feiyu.chronoecho.snapshot.SnapshotData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ArrayList;

/**
 * 阶段 60：查看当前回放时间的基础快照（time 之前最近的快照）里记录的实体列表与容器内容。
 * 这些数据此前只存不用；这里把快照里的实体/容器状态展示出来（实体列表同时用于幽灵重建打底）。
 * 注意：内容取自基础快照时刻，而不是回放当前时刻；容器只记物品 id×数量。
 */
public final class SnapshotContentsScreen extends Screen {
    private static final int MAX_CONTAINERS = 6;
    private static final int MAX_ENTITY_TYPES = 8;

    private final long regionId;

    public SnapshotContentsScreen(long regionId) {
        super(Component.translatable("chronoecho.gui.snapshot_title"));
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
        double playhead = controller.getPlayhead();
        controller.ensureSnapshotFor(playhead);
        SnapshotInfo info = controller.baseSnapshotInfo(playhead);
        SnapshotData data = controller.baseSnapshotAt(playhead);

        graphics.drawString(this.font, this.title, this.width / 2 - this.font.width(this.title) / 2, 8, 0x66E0FF);
        String scope = Component.translatable("chronoecho.gui.snapshot_scope", regionId,
                String.format(Locale.ROOT, "%.0f", playhead),
                info == null ? "-" : String.valueOf(info.gameTime())).getString();
        graphics.drawString(this.font, Component.literal(scope), 43, 22, 0xC0C0C0);
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.snapshot_note"), 43, 34, 0x8A8A8A);
        int[] applied = {0};
        Map<Long, List<SnapshotData.ItemEntry>> contentsAt = data == null
                ? null : containerContentsAt(data, playhead, controller, applied);

        int y = 48;
        if (info == null) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.snapshot_none"), 43, y, 0x909090);
            super.render(graphics, mouseX, mouseY, partialTick);
            return;
        }
        if (data == null) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.snapshot_loading",
                    String.valueOf(info.gameTime())), 43, y, 0x909090);
            super.render(graphics, mouseX, mouseY, partialTick);
            return;
        }

        Map<String, Integer> typeCounts = new LinkedHashMap<>();
        for (SnapshotData.EntityState entity : data.entities) {
            String type = entity.type() == null ? "unknown" : entity.type();
            typeCounts.merge(type, 1, Integer::sum);
        }
        StringBuilder types = new StringBuilder();
        int shownTypes = 0;
        for (Map.Entry<String, Integer> entry : typeCounts.entrySet()) {
            if (shownTypes >= MAX_ENTITY_TYPES) {
                types.append(", …");
                break;
            }
            if (types.length() > 0) {
                types.append(", ");
            }
            types.append(entry.getKey()).append("×").append(entry.getValue());
            shownTypes++;
        }
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.snapshot_entities",
                data.entities.size(), types.toString()), 43, y, 0xFFFFFF);
        y += 13;

        graphics.drawString(this.font, Component.translatable("chronoecho.gui.snapshot_containers",
                data.containers.size()), 43, y, 0xFFFFFF);
        y += 12;
        if (data.containers.isEmpty()) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.snapshot_no_containers"),
                    52, y, 0x909090);
            y += 12;
        } else {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.snapshot_changes",
                    String.valueOf(applied[0])), 52, y, 0x8FE8FF);
            y += 11;
            int shown = 0;
            for (SnapshotData.ContainerState container : data.containers) {
                if (shown >= MAX_CONTAINERS) {
                    graphics.drawString(this.font, Component.literal("…"), 52, y, 0x909090);
                    break;
                }
                BlockPos pos = BlockPos.of(container.packedPos());
                List<SnapshotData.ItemEntry> current = contentsAt == null ? container.items()
                        : contentsAt.getOrDefault(container.packedPos(), container.items());
                String items = describeItems(current);
                graphics.drawString(this.font, Component.translatable("chronoecho.gui.snapshot_container_line",
                        String.valueOf(pos.getX()), String.valueOf(pos.getY()), String.valueOf(pos.getZ()),
                        items), 52, y, 0xE0E0E0);
                y += 11;
                shown++;
            }
            y += 2;
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private static String describeItems(List<SnapshotData.ItemEntry> items) {
        if (items == null || items.isEmpty()) {
            return "-";
        }
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (SnapshotData.ItemEntry item : items) {
            if (item == null || item.itemId() == null || item.itemId().isEmpty() || item.count() <= 0) {
                continue;
            }
            if (shown >= 8) {
                sb.append(", …");
                break;
            }
            if (shown > 0) {
                sb.append(", ");
            }
            sb.append(item.itemId()).append("×").append(item.count());
            shown++;
        }
        return sb.length() == 0 ? "-" : sb.toString();
    }

    /**
     * 阶段 69：容器内容按回放时间推进——基础快照里的容器内容为底，
     * 再把“基础快照之后、回放时间之前”的块容器 CONTAINER_SLOT 事件逐槽套用（实体容器与快照里没有的容器不处理）。
     */
    private static Map<Long, List<SnapshotData.ItemEntry>> containerContentsAt(SnapshotData data, double playhead,
                                                                              ReplayClientController controller,
                                                                              int[] applied) {
        Map<Long, List<SnapshotData.ItemEntry>> map = new LinkedHashMap<>();
        for (SnapshotData.ContainerState container : data.containers) {
            map.put(container.packedPos(), new ArrayList<>(container.items()));
        }
        for (ChronoEvent event : controller.getEvents()) {
            if (event.gameTime() <= data.gameTime) {
                continue;
            }
            if (event.gameTime() > playhead) {
                break;
            }
            if (event.type() != EventType.CONTAINER_SLOT) {
                continue;
            }
            EventPayloads.ContainerSlotChange change = EventPayloads.decodeContainerSlotChange(event);
            if (change == null || change.entityId() != null || change.slot() < 0) {
                continue;
            }
            long packed = new BlockPos(event.x(), event.y(), event.z()).asLong();
            List<SnapshotData.ItemEntry> items = map.get(packed);
            if (items == null) {
                continue;
            }
            while (items.size() <= change.slot()) {
                items.add(new SnapshotData.ItemEntry("", 0));
            }
            items.set(change.slot(), new SnapshotData.ItemEntry(
                    change.newItem() == null ? "" : change.newItem(), Math.max(0, change.newCount())));
            applied[0]++;
        }
        return map;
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
