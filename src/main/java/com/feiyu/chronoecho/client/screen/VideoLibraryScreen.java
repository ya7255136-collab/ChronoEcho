package com.feiyu.chronoecho.client.screen;

import com.feiyu.chronoecho.client.video.VideoClientManager;
import net.minecraft.Util;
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
 * 阶段 96：视频管理（从暂停菜单的“视频管理”/“视频文件夹”进入）——列出 .minecraft/chronoecho/videos/ 里的视频，
 * 可逐条删除、打开文件夹（拖文件进去即可）、刷新。文件就在游戏目录里，退出游戏后依然保留。
 */
public final class VideoLibraryScreen extends Screen {
    private static final int ROWS = 9;
    private final List<String> files = new ArrayList<>();
    private String notice = "";
    private int page;

    /** 从暂停菜单打开（没有投影仪上下文）。 */
    public VideoLibraryScreen() {
        this(null);
    }

    /** 从投影仪的“视频播放”界面打开：返回时回到该投影仪的 VideoScreen。 */
    private final com.feiyu.chronoecho.network.packet.DeviceScreenDataPacket data;

    public VideoLibraryScreen(com.feiyu.chronoecho.network.packet.DeviceScreenDataPacket data) {
        super(Component.translatable("chronoecho.gui.video_library_title"));
        this.data = data;
    }

    private int left() {
        return this.width / 2 - 180;
    }

    private int top() {
        return this.height / 2 - 110;
    }

    private void scan() {
        files.clear();
        File dir = VideoClientManager.videosDir();
        File[] list = dir.listFiles();
        if (list != null) {
            Arrays.sort(list, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            for (File f : list) {
                if (f.isFile() && isVideo(f.getName())) {
                    files.add(f.getName());
                }
            }
        }
    }

    public static boolean isVideo(String raw) {
        String n = raw.toLowerCase(Locale.ROOT);
        return n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".webm") || n.endsWith(".mov")
                || n.endsWith(".avi") || n.endsWith(".m4v") || n.endsWith(".flv") || n.endsWith(".ts");
    }

    @Override
    protected void init() {
        scan();
        int left = left();
        int top = top();
        int pages = Math.max(1, (files.size() + ROWS - 1) / ROWS);
        this.page = Math.max(0, Math.min(this.page, pages - 1));
        for (int i = 0; i < ROWS && this.page * ROWS + i < files.size(); i++) {
            String name = files.get(this.page * ROWS + i);
            addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.video_delete"),
                            b -> deleteVideo(name))
                    .bounds(left + 300, top + 70 + i * 15, 50, 14).build());
        }
        int yb = top + 216;
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.video_open_folder"), b -> openFolder())
                .bounds(left, yb, 96, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.storage_prev"), b -> {
            this.page = Math.max(0, this.page - 1);
            this.rebuildWidgets();
        }).bounds(left + 100, yb, 44, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.storage_next"), b -> {
            this.page = Math.min(pages - 1, this.page + 1);
            this.rebuildWidgets();
        }).bounds(left + 148, yb, 44, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.video_refresh"), b -> this.rebuildWidgets())
                .bounds(left + 196, yb, 54, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("chronoecho.gui.region_back"), b -> {
            if (this.data != null) {
                net.minecraft.client.Minecraft.getInstance().setScreen(new VideoScreen(this.data));
            } else {
                this.onClose();
            }
        }).bounds(left + 254, yb, 56, 20).build());
    }

    private void openFolder() {
        File dir = VideoClientManager.videosDir();
        dir.mkdirs();
        try {
            Util.getPlatform().openFile(dir);
        } catch (Throwable ignored) {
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
        graphics.drawString(this.font, this.title, this.width / 2 - this.font.width(this.title) / 2, top - 18, 0x66E0FF);
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.video_library_path",
                VideoClientManager.videosDir().getAbsolutePath()), left, top + 22, 0xA0B0C0);
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.video_library_hint"), left, top + 34, 0x8090A0);
        int pages = Math.max(1, (files.size() + ROWS - 1) / ROWS);
        int page = Math.max(0, Math.min(this.page, pages - 1));
        graphics.drawString(this.font, Component.translatable("chronoecho.gui.video_files_header", files.size(), page + 1, pages),
                left, top + 52, 0x66E0FF);
        if (files.isEmpty()) {
            graphics.drawString(this.font, Component.translatable("chronoecho.gui.video_empty_line"), left, top + 84, 0x909090);
        }
        for (int i = 0; i < ROWS && page * ROWS + i < files.size(); i++) {
            String name = files.get(page * ROWS + i);
            graphics.drawString(this.font, name, left, top + 70 + i * 15 + 3, 0xFFFFFF);
        }
        if (!notice.isEmpty()) {
            graphics.drawString(this.font, notice, left, top + 196, 0xFFD080);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return true;
    }
}
