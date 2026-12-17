package com.feiyu.chronoecho.client.screen;

import com.feiyu.chronoecho.client.ZoneSelectMode;
import com.feiyu.chronoecho.client.video.VideoClientManager;
import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.DeviceScreenDataPacket;
import com.feiyu.chronoecho.network.packet.VideoActionPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 阶段 95/97：投影仪的“视频播放”界面——列出 .minecraft/chronoecho/videos/ 里的视频，点“播放”在播放范围（墙）上播放。
 * 支持播放/暂停/停止、音量、循环、选择播放范围（墙）、打开文件夹、视频管理（删除）。布局适配 427x240 的 GUI。
 */
public final class VideoScreen extends Screen {
    private static final int ROWS = 6;
    private final DeviceScreenDataPacket data;
    private final List<String> files = new ArrayList<>();
    private String notice = "";
    private int page;
    private Button pauseButton;

    public VideoScreen(DeviceScreenDataPacket data) {
        super(Component.translatable("chronoecho.gui.video_title"));
        this.data = data;
    }

    private int left() {
        return this.width / 2 - 170;
    }

    private int top() {
        return 4;
    }

    private void scan() {
        files.clear();
        File dir = VideoClientManager.videosDir();
        File[] list = dir.listFiles();
        if (list != null) {
            Arrays.sort(list, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            for (File f : list) {
                if (f.isFile() && VideoLibraryScreen.isVideo(f.getName())) {
                    files.add(f.getName());
                }
            }
        }
    }

    @Override
    protected void init() {
        scan();
        int left = left();
        int top = top();
        int pages = Math.max(1, (files.size() + ROWS - 1) / ROWS);
        this.page = Math.max(0, Math.min(this.page, pages - 1));
        VideoClientManager.State state = VideoClientManager.get(data.pos);
        for (int i = 0; i < ROWS && this.page * ROWS + i < files.size(); i++) {
            String name = files.get(this.page * ROWS + i);
            int rowY = top + 28 + i * 14;
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.video_play"), b -> {
                        NetworkHandler.sendToServer(new VideoActionPacket(data.pos, VideoActionPacket.PLAY, name));
                        // 阶段 97：点“播放”后关闭界面——界面开着时人物不能动，关掉后可以边走边看墙上的视频。
                        this.onClose();
                    })
                    .bounds(left + 246, rowY, 40, 12).build());
            // 阶段 96：从视频列表里删除（本地文件）。
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.video_delete"),
                            b -> deleteVideo(name))
                    .bounds(left + 288, rowY, 40, 12).build());
        }
        int yb = top + 164;
        pauseButton = addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.video_pause"), b -> togglePlayPause())
                .bounds(left, yb, 50, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.video_stop"),
                        b -> NetworkHandler.sendToServer(new VideoActionPacket(data.pos, VideoActionPacket.STOP, "")))
                .bounds(left + 54, yb, 50, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.video_vol_down"),
                        b -> NetworkHandler.sendToServer(new VideoActionPacket(data.pos, VideoActionPacket.VOL_DOWN, "")))
                .bounds(left + 108, yb, 54, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.video_vol_up"),
                        b -> NetworkHandler.sendToServer(new VideoActionPacket(data.pos, VideoActionPacket.VOL_UP, "")))
                .bounds(left + 166, yb, 54, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.video_loop"),
                        b -> NetworkHandler.sendToServer(new VideoActionPacket(data.pos, VideoActionPacket.LOOP, "")))
                .bounds(left + 224, yb, 54, 18).build());
        addRenderableWidget(Button.builder(Component.literal("0.75"),
                        b -> NetworkHandler.sendToServer(new VideoActionPacket(data.pos, VideoActionPacket.SPEED, "75")))
                .bounds(left + 282, yb, 30, 18).build());
        addRenderableWidget(Button.builder(Component.literal("1"),
                        b -> NetworkHandler.sendToServer(new VideoActionPacket(data.pos, VideoActionPacket.SPEED, "100")))
                .bounds(left + 314, yb, 22, 18).build());
        addRenderableWidget(Button.builder(Component.literal("1.25"),
                        b -> NetworkHandler.sendToServer(new VideoActionPacket(data.pos, VideoActionPacket.SPEED, "125")))
                .bounds(left + 338, yb, 34, 18).build());
        int yb2 = yb + 22;
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.storage_prev"), b -> {
            this.page = Math.max(0, this.page - 1);
            this.rebuildWidgets();
        }).bounds(left, yb2, 44, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.storage_next"), b -> {
            this.page = Math.min(pages - 1, this.page + 1);
            this.rebuildWidgets();
        }).bounds(left + 48, yb2, 44, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.video_range"), b -> {
            this.onClose();
            int cx = state != null && state.wallW > 0 ? state.wallCx : data.pos.getX();
            int cy = state != null && state.wallW > 0 ? state.wallCy : data.pos.getY();
            int cz = state != null && state.wallW > 0 ? state.wallCz : data.pos.getZ();
            int w = state != null && state.wallW > 0 ? state.wallW : 8;
            int h = state != null && state.wallH > 0 ? state.wallH : 5;
            int facing = state != null ? state.wallFacing : 1;
            ZoneSelectMode.startWall(data.pos, cx, cy, cz, w, h, facing);
        }).bounds(left + 108, yb2, 110, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.video_refresh"), b -> this.rebuildWidgets())
                .bounds(left + 224, yb2, 40, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.region_back"), b -> this.onClose())
                .bounds(left + 268, yb2, 60, 18).build());
        int yb3 = yb2 + 22;
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.video_open_folder"), b -> {
            File dir = VideoClientManager.videosDir();
            dir.mkdirs();
            try {
                net.minecraft.Util.getPlatform().openFile(dir);
            } catch (Throwable ignored) {
            }
        }).bounds(left, yb3, 96, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.video_pause_library"), b ->
                Minecraft.getInstance().setScreen(new VideoLibraryScreen(data)))
                .bounds(left + 100, yb3, 96, 18).build());
    }

    private void togglePlayPause() {
        VideoClientManager.State st = VideoClientManager.get(data.pos);
        if (st == null || st.name.isEmpty()) {
            return;
        }
        if (st.playing) {
            NetworkHandler.sendToServer(new VideoActionPacket(data.pos, VideoActionPacket.PAUSE, ""));
        } else {
            NetworkHandler.sendToServer(new VideoActionPacket(data.pos, VideoActionPacket.PLAY, st.name));
        }
    }

    private static String speedLabel(int speed) {
        return speed == 75 ? "0.75×" : speed == 125 ? "1.25×" : "1×";
    }

    private void updateLabels() {
        VideoClientManager.State st = VideoClientManager.get(data.pos);
        boolean playing = st != null && st.playing;
        if (pauseButton != null) {
            pauseButton.setMessage(Component.translatable(playing ? "chronoecho.gui.video_pause" : "chronoecho.gui.video_resume"));
        }
    }

    private void deleteVideo(String name) {
        VideoClientManager.stopForFile(name);
        File file = new File(VideoClientManager.videosDir(), name);
        Thread thread = new Thread(() -> {
            boolean ok = false;
            for (int i = 0; i < 8 && !ok; i++) {
                ok = file.delete();
                if (!ok) {
                    try {
                        Thread.sleep(250);
                    } catch (InterruptedException ignored) {
                        break;
                    }
                }
            }
            final boolean done = ok;
            Minecraft.getInstance().execute(() -> {
                this.notice = Component.translatable(done ? "chronoecho.gui.video_deleted"
                        : "chronoecho.gui.video_delete_failed", name).getString();
                this.rebuildWidgets();
            });
        }, "chronoecho-video-delete");
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);
        int left = left();
        int top = top();
        graphics.drawString(this.font, this.title, this.width / 2 - this.font.width(this.title) / 2, top, 0x66E0FF);
        VideoClientManager.State state = VideoClientManager.get(data.pos);
        updateLabels();
        String now = state == null ? "" : state.name;
        int pages = Math.max(1, (files.size() + ROWS - 1) / ROWS);
        int page = Math.max(0, Math.min(this.page, pages - 1));
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.video_files_header", files.size(), page + 1, pages),
                left, top + 14, 0x66E0FF);
        if (files.isEmpty()) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.video_empty_line"), left, top + 40, 0x909090);
        }
        for (int i = 0; i < ROWS && page * ROWS + i < files.size(); i++) {
            String name = files.get(page * ROWS + i);
            int rowY = top + 28 + i * 14 + 2;
            int color = name.equals(now) ? 0xFFE066 : 0xFFFFFF;
            graphics.drawString(this.font, name, left, rowY, color);
        }
        int y = top + 116;
        if (state == null || state.name.isEmpty()) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.video_state_none"), left + 2, y, 0x909090);
        } else {
            String st = Component.translatable(state.playing ? "chronoecho.gui.video_state_playing"
                    : "chronoecho.gui.video_state_paused").getString();
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.video_now", state.name, st), left + 2, y, 0xFFFFFF);
        }
        y += 12;
        if (state != null) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.video_volume_line", state.volume,
                    Component.translatable(state.loop ? "chronoecho.gui.video_loop_on" : "chronoecho.gui.video_loop_off").getString(),
                    speedLabel(state.speed)),
                    left + 2, y, 0xC0C0C0);
            y += 12;
            if (state.wallW > 0 && state.wallH > 0) {
                graphics.drawString(this.font, Component.translatable("chronoecho.gui.video_wall_line",
                        state.wallW, state.wallH, Component.translatable("chronoecho.gui.dir_" + dirKey(state.wallFacing)).getString(),
                        state.wallCx, state.wallCy, state.wallCz), left + 2, y, 0xC0C0C0);
            } else {
                graphics.drawString(this.font, Component.translatable("chronoecho.gui.video_wall_none"), left + 2, y, 0xE0A060);
            }
        }
        if (!notice.isEmpty()) {
            graphics.drawString(this.font, notice, left + 2, top + 152, 0xFFD080);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private static String dirKey(int facing) {
        return switch (facing & 3) {
            case 0 -> "south";
            case 1 -> "north";
            case 2 -> "east";
            default -> "west";
        };
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
