package com.feiyu.chronoecho.client.screen;

import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.DeviceActionPacket;
import com.feiyu.chronoecho.network.packet.DeviceScreenDataPacket;
import com.feiyu.chronoecho.region.RegionState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/**
 * 三台高级设备（全息投影器/时空存储器/区域扩展器）的独立界面（阶段 42）。
 * 打开时由服务器发送 DeviceScreenDataPacket；操作通过 DeviceActionPacket 发回服务器，
 * 服务器处理后重新发送数据包刷新本界面。
 */
public final class DeviceScreen extends Screen {
    private static final int STORAGE_ROWS = 4;
    private DeviceScreenDataPacket data;
    private int storagePage;

    public DeviceScreen(DeviceScreenDataPacket data) {
        super(Component.empty());
        this.data = data;
    }

    public DeviceScreenDataPacket data() {
        return data;
    }

    public void updateData(DeviceScreenDataPacket data) {
        if (data == null || !data.pos.equals(this.data.pos)) {
            return;
        }
        this.data = data;
        this.rebuildWidgets();
    }

    private String typeName() {
        return switch (data.type) {
            case DeviceScreenDataPacket.TYPE_PROJECTOR -> "projector";
            case DeviceScreenDataPacket.TYPE_STORAGE -> "storage";
            default -> "expander";
        };
    }

    private int left() {
        return this.width / 2 - 150;
    }

    private int top() {
        return this.height / 2 - 80;
    }

    // 文本行 8 像素一行：top+22 起，按钮在 top+116 与 top+140，避免与文字重叠。
    @Override
    protected void init() {
        int left = left();
        int top = top();
        int y = top + 112;
        if (data.type == DeviceScreenDataPacket.TYPE_PROJECTOR) {
            // 阶段 75：投影仪 = 记录核心 + 投影器。第一排记录控制，第二排投影控制。
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.start"),
                            button -> send(DeviceActionPacket.RECORD_START)).bounds(left, y, 54, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.pause"),
                            button -> send(DeviceActionPacket.RECORD_PAUSE)).bounds(left + 58, y, 44, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.resume"),
                            button -> send(DeviceActionPacket.RECORD_RESUME)).bounds(left + 106, y, 44, 20).build());
            // 阶段 79：点“停止”→先弹命名界面（确定=停止+命名；跳过=只停止；ESC=取消）。
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.stop"),
                            button -> Minecraft.getInstance().setScreen(new NameRecordingScreen(data.regionId,
                                    data.pos, data.regionName))).bounds(left + 154, y, 44, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.show_boundary"),
                            button -> send(DeviceActionPacket.SHOW_BOUNDARY)).bounds(left + 202, y, 66, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.hide_boundary"),
                            button -> send(DeviceActionPacket.HIDE_BOUNDARY)).bounds(left + 272, y, 66, 20).build());
            int y2 = y + 20;
            addRenderableWidget(Button.builder(
                            Component.translatable(data.active ? "chronoecho.gui.device_projector_off" : "chronoecho.gui.device_projector_on"),
                            button -> send(DeviceActionPacket.PROJECTOR_TOGGLE))
                    .bounds(left, y2, 76, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.device_radius_up"),
                            button -> send(DeviceActionPacket.PROJECTOR_RADIUS_UP)).bounds(left + 80, y2, 58, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.device_radius_down"),
                            button -> send(DeviceActionPacket.PROJECTOR_RADIUS_DOWN)).bounds(left + 142, y2, 58, 20).build());
            addRenderableWidget(Button.builder(alphaLabel(), button -> send(DeviceActionPacket.PROJECTOR_NEXT_ALPHA))
                    .bounds(left + 204, y2, 66, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.close"),
                            button -> this.onClose())
                    .bounds(left + 274, y2, 50, 20).build());
            int y3 = y + 40;
            // 阶段 82：选择记录范围 = 走动模式（关掉界面，玩家可以正常走路，蓝框跟着玩家走）。
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.device_zone_select"),
                            button -> {
                                Minecraft.getInstance().setScreen(null);
                                com.feiyu.chronoecho.client.ZoneSelectMode.start(data.regionId, data.pos,
                                        (data.minX + data.maxX) / 2, (data.minY + data.maxY) / 2,
                                        (data.minZ + data.maxZ) / 2,
                                        Math.max(1, (data.maxX - data.minX) / 2));
                            })
                    .bounds(left, y3, 100, 20).build());
            // 阶段 79：选择播放投影（列出所有录过的投影，优先显示命名）。
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.device_select_projection"),
                            button -> Minecraft.getInstance().setScreen(new ProjectionSelectScreen(data)))
                    .bounds(left + 104, y3, 100, 20).build());
            // 阶段 77：回放终端并入投影仪。
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.device_open_replay"),
                            button -> send(DeviceActionPacket.OPEN_REPLAY_TERMINAL))
                    .bounds(left + 208, y3, 70, 20).build());
            // 阶段 79：存储器并入投影仪。
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.device_open_storage"),
                            button -> Minecraft.getInstance().setScreen(new StorageScreen(data)))
                    .bounds(left + 282, y3, 60, 20).build());
            // 阶段 85/87：投影范围（紫色正方体，走动模式选范围）——投影仪自己的显示范围，与记录范围互相独立。
            int y4 = y + 60;
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.device_proj_range"), button -> {
                        boolean hasRange = data.projRangeMaxX > data.projRangeMinX || data.projRangeMaxY > data.projRangeMinY
                                || data.projRangeMaxZ > data.projRangeMinZ;
                        int pcx = hasRange ? (data.projRangeMinX + data.projRangeMaxX) / 2 : (data.minX + data.maxX) / 2;
                        int pcy = hasRange ? (data.projRangeMinY + data.projRangeMaxY) / 2 : (data.minY + data.maxY) / 2;
                        int pcz = hasRange ? (data.projRangeMinZ + data.projRangeMaxZ) / 2 : (data.minZ + data.maxZ) / 2;
                        int pr = hasRange ? Math.max(1, (data.projRangeMaxX - data.projRangeMinX) / 2)
                                : Math.max(1, (data.maxX - data.minX) / 2);
                        Minecraft.getInstance().setScreen(null);
                        com.feiyu.chronoecho.client.ZoneSelectMode.start(data.regionId, data.pos, pcx, pcy, pcz, pr, 1);
                    })
                    .bounds(left, y4, 110, 20).build());
            addRenderableWidget(Button.builder(Component.translatable(data.projectionReverse
                            ? "chronoecho.gui.device_proj_dir_reverse" : "chronoecho.gui.device_proj_dir_forward"),
                            button -> send(DeviceActionPacket.PROJECTOR_TOGGLE_REVERSE))
                    .bounds(left + 114, y4, 130, 20).build());
            // 阶段 95：视频播放（在“播放范围（墙）”上放视频）。
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.device_video"), button -> {
                this.onClose();
                net.minecraft.client.Minecraft.getInstance().setScreen(new VideoScreen(data));
            }).bounds(left + 248, y4, 110, 20).build());
        } else if (data.type == DeviceScreenDataPacket.TYPE_STORAGE) {
            // 阶段 77：存储记录列表（每行右侧一个“删除”键）+ 翻页 + 清理/刷新/关闭。
            int pages = Math.max(1, (data.regions.size() + STORAGE_ROWS - 1) / STORAGE_ROWS);
            this.storagePage = Math.max(0, Math.min(this.storagePage, pages - 1));
            int first = this.storagePage * STORAGE_ROWS;
            for (int i = 0; i < STORAGE_ROWS && first + i < data.regions.size(); i++) {
                DeviceScreenDataPacket.RegionEntry entry = data.regions.get(first + i);
                int rowY = top + 96 + i * 15;
                addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.storage_delete"),
                                button -> send(DeviceActionPacket.STORAGE_DELETE_REGION, entry.id))
                        .bounds(left + 300, rowY, 40, 14).build());
            }
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.storage_prev"),
                            button -> {
                                this.storagePage = Math.max(0, this.storagePage - 1);
                                this.rebuildWidgets();
                            }).bounds(left, y + 60, 34, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.storage_next"),
                            button -> {
                                this.storagePage = Math.min(pages - 1, this.storagePage + 1);
                                this.rebuildWidgets();
                            }).bounds(left + 38, y + 60, 34, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.device_refresh"),
                            button -> send(DeviceActionPacket.STORAGE_REFRESH))
                    .bounds(left + 76, y + 60, 42, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.device_clean_one"),
                            button -> send(DeviceActionPacket.STORAGE_CLEAN_ONE))
                    .bounds(left + 122, y + 60, 86, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.device_clean_80"),
                            button -> send(DeviceActionPacket.STORAGE_CLEAN_TO_80))
                    .bounds(left + 212, y + 60, 78, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.close"),
                            button -> this.onClose())
                    .bounds(left + 294, y + 60, 46, 20).build());
        } else {
            addRenderableWidget(Button.builder(
                            Component.translatable("chronoecho.gui.device_expand", data.step),
                            button -> send(DeviceActionPacket.EXPANDER_EXPAND))
                    .bounds(left, y, 128, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.close"),
                            button -> this.onClose())
                    .bounds(left + 208, y, 68, 20).build());
        }
    }

    private Component radiusLabel() {
        if (data.radius <= 0) {
            return Component.translatable("chronoecho.gui.device_radius_all");
        }
        return Component.translatable("chronoecho.gui.device_radius", data.radius);
    }

    private Component alphaLabel() {
        return Component.translatable("chronoecho.gui.device_alpha", data.alphaPercent);
    }

    private void send(int action) {
        NetworkHandler.sendToServer(new DeviceActionPacket(data.pos, action));
    }

    private void send(int action, long regionId) {
        NetworkHandler.sendToServer(new DeviceActionPacket(data.pos, action, regionId));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);
        int left = left();
        int top = top();
        Component title = Component.translatable("chronoecho.gui.device_title_" + typeName());
        graphics.drawString(this.font, title, this.width / 2 - this.font.width(title) / 2, top, 0x66E0FF);
        int line = top + 22;
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_pos",
                data.pos.getX(), data.pos.getY(), data.pos.getZ()), left, line, 0xC0C0C0);
        line += 12;
        if (data.hasRegion) {
            if (data.regionName != null && !data.regionName.isEmpty()) {
                graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_region_bounds_named",
                        data.regionId, data.regionName, data.minX, data.minY, data.minZ,
                        data.maxX, data.maxY, data.maxZ), left, line, 0xFFFFFF);
            } else {
                graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_region_bounds",
                        data.regionId, data.minX, data.minY, data.minZ, data.maxX, data.maxY, data.maxZ), left, line, 0xFFFFFF);
            }
            line += 12;
        } else if (data.type != DeviceScreenDataPacket.TYPE_STORAGE) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_no_region"), left, line, 0xFF8080);
            line += 12;
        }
        if (data.type == DeviceScreenDataPacket.TYPE_PROJECTOR) {
            String stateName = data.regionState >= 0 && data.regionState < RegionState.values().length
                    ? RegionState.values()[data.regionState].name().toLowerCase(Locale.ROOT) : "none";
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_record_state",
                    Component.translatable("chronoecho.state." + stateName)), left, line, 0xFFFFFF);
            line += 12;
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_projector_state",
                    Component.translatable(data.active ? "chronoecho.gui.device_on" : "chronoecho.gui.device_off")), left, line, 0xFFFFFF);
            line += 12;
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_projector_radius_line",
                    data.radius <= 0 ? Component.translatable("chronoecho.gui.device_radius_all_value")
                            : Component.translatable("chronoecho.gui.device_radius_value", data.radius)), left, line, 0xFFFFFF);
            line += 12;
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_projector_alpha_line",
                    data.alphaPercent), left, line, 0xFFFFFF);
            line += 12;
            boolean hasProjRange = data.projRangeMaxX > data.projRangeMinX || data.projRangeMaxY > data.projRangeMinY
                    || data.projRangeMaxZ > data.projRangeMinZ;
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_proj_range_line",
                    hasProjRange ? "[" + data.projRangeMinX + "," + data.projRangeMinY + "," + data.projRangeMinZ
                            + "]..[" + data.projRangeMaxX + "," + data.projRangeMaxY + "," + data.projRangeMaxZ + "]"
                            : Component.translatable("chronoecho.gui.device_proj_range_none").getString()),
                    left, line, 0xFFFFFF);
            line += 12;
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_projector_hint"), left, line, 0x909090);
        } else if (data.type == DeviceScreenDataPacket.TYPE_STORAGE) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_storage_used",
                    String.format(Locale.ROOT, "%.2f", data.usedBytes / 1048576.0),
                    String.format(Locale.ROOT, "%.2f", data.maxBytes / 1048576.0)), left, line, 0xFFFFFF);
            line += 12;
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_storage_counters",
                    data.dropped, data.written), left, line, 0xFFFFFF);
            line += 12;
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_storage_cleanup",
                    Component.translatable(data.autoCleanup ? "chronoecho.gui.device_on" : "chronoecho.gui.device_off")), left, line, 0xFFFFFF);
            line += 12;
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_storage_hint"), left, line, 0x909090);
            int pages = Math.max(1, (data.regions.size() + STORAGE_ROWS - 1) / STORAGE_ROWS);
            int page = Math.max(0, Math.min(this.storagePage, pages - 1));
            int listTop = top + 82;
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.storage_list_header",
                    data.regions.size(), page + 1, pages), left, listTop, 0x66E0FF);
            int first = page * STORAGE_ROWS;
            for (int i = 0; i < STORAGE_ROWS && first + i < data.regions.size(); i++) {
                DeviceScreenDataPacket.RegionEntry entry = data.regions.get(first + i);
                String stateName = entry.state >= 0 && entry.state < RegionState.values().length
                        ? RegionState.values()[entry.state].name().toLowerCase(Locale.ROOT) : "none";
                int rowY = top + 96 + i * 15;
                String text = "#" + entry.id + "  [" + entry.minX + "," + entry.minY + "," + entry.minZ + "]..["
                        + entry.maxX + "," + entry.maxY + "," + entry.maxZ + "]  "
                        + Component.translatable("chronoecho.state." + stateName).getString()
                        + "  " + Component.translatable("chronoecho.gui.storage_snap_bytes",
                        entry.snapshots, String.format(Locale.ROOT, "%.2f", entry.bytes / 1048576.0)).getString();
                graphics.drawString(this.font, text, left, rowY + 3, 0xC0C0C0);
            }
        } else {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_expander_step", data.step), left, line, 0xFFFFFF);
            line += 12;
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_expander_uses",
                    data.uses, data.maxUses), left, line, 0xFFFFFF);
            line += 12;
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.device_expander_hint"), left, line, 0x909090);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
