package com.feiyu.chronoecho.client.replay;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.UUID;

/**
 * 回放镜头：独立于真实玩家实体，只驱动 Camera 的位置与朝向（由客户端 Mixin 应用）。
 * 支持 FREE / FOLLOW / THIRD_PERSON / FIRST_PERSON / TOP / FIXED 六种模式。
 */
public final class ReplayCameraController {
    private static final ReplayCameraController INSTANCE = new ReplayCameraController();

    public static ReplayCameraController get() {
        return INSTANCE;
    }

    public enum Mode {
        FREE,
        FOLLOW,
        THIRD_PERSON,
        FIRST_PERSON,
        TOP,
        FIXED
    }

    private Mode mode = Mode.FREE;
    private boolean initialized;
    private double x;
    private double y;
    private double z;
    private float yaw;
    private float pitch;
    private UUID tracked;
    private boolean blocksEnabled = true;
    private boolean entitiesEnabled = true;

    private ReplayCameraController() {
    }

    public boolean isActive() {
        return ReplayClientController.get().isActive();
    }

    public void tick(Minecraft mc, ReplayClientController replay) {
        if (!this.isActive()) {
            this.initialized = false;
            return;
        }
        if (!this.initialized) {
            this.initialized = true;
            if (mc.player != null) {
                this.x = mc.player.getX();
                this.y = mc.player.getEyeY();
                this.z = mc.player.getZ();
                this.yaw = mc.player.getYRot();
                this.pitch = mc.player.getXRot();
            }
        }
        boolean screenOpen = mc.screen instanceof com.feiyu.chronoecho.client.screen.ReplayScreen;
        if (screenOpen && mc.getWindow() != null && this.mode == Mode.FREE) {
            long window = mc.getWindow().getWindow();
            double speed = 0.35;
            if (InputConstants.isKeyDown(window, GLFW.GLFW_KEY_LEFT_CONTROL)) {
                speed *= 2.5;
            }
            float yawRad = (float) Math.toRadians(this.yaw);
            float pitchRad = (float) Math.toRadians(this.pitch);
            double fx = -Math.sin(yawRad) * Math.cos(pitchRad);
            double fy = -Math.sin(pitchRad);
            double fz = Math.cos(yawRad) * Math.cos(pitchRad);
            double rx = -fz;
            double rz = fx;
            double dx = 0.0;
            double dy = 0.0;
            double dz = 0.0;
            if (InputConstants.isKeyDown(window, GLFW.GLFW_KEY_W)) {
                dx += fx;
                dy += fy;
                dz += fz;
            }
            if (InputConstants.isKeyDown(window, GLFW.GLFW_KEY_S)) {
                dx -= fx;
                dy -= fy;
                dz -= fz;
            }
            if (InputConstants.isKeyDown(window, GLFW.GLFW_KEY_D)) {
                dx += rx;
                dz += rz;
            }
            if (InputConstants.isKeyDown(window, GLFW.GLFW_KEY_A)) {
                dx -= rx;
                dz -= rz;
            }
            if (InputConstants.isKeyDown(window, GLFW.GLFW_KEY_SPACE)) {
                dy += 1.0;
            }
            if (InputConstants.isKeyDown(window, GLFW.GLFW_KEY_LEFT_SHIFT)) {
                dy -= 1.0;
            }
            double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (length > 0.0) {
                this.x += dx / length * speed;
                this.y += dy / length * speed;
                this.z += dz / length * speed;
            }
        }
        List<ReplayClientController.GhostState> ghosts = replay.ghostsAt(replay.getPlayhead());
        ReplayClientController.GhostState target = null;
        if (this.tracked != null) {
            for (ReplayClientController.GhostState ghost : ghosts) {
                if (ghost.uuid().equals(this.tracked)) {
                    target = ghost;
                    break;
                }
            }
        }
        if (target == null && !ghosts.isEmpty() && this.mode != Mode.FREE && this.mode != Mode.FIXED) {
            target = ghosts.get(0);
            this.tracked = target.uuid();
        }
        if (target == null) {
            return;
        }
        switch (this.mode) {
            case FIRST_PERSON -> {
                this.x = target.x();
                this.y = target.y() + 1.62;
                this.z = target.z();
                this.yaw = target.yaw();
                this.pitch = target.pitch();
            }
            case THIRD_PERSON, FOLLOW -> {
                float yawRad = (float) Math.toRadians(this.yaw);
                float pitchRad = (float) Math.toRadians(this.pitch);
                double fx = -Math.sin(yawRad) * Math.cos(pitchRad);
                double fy = -Math.sin(pitchRad);
                double fz = Math.cos(yawRad) * Math.cos(pitchRad);
                double eyeY = target.y() + 1.62;
                this.x = target.x() - fx * 4.0;
                this.y = eyeY - fy * 4.0;
                this.z = target.z() - fz * 4.0;
            }
            case TOP -> {
                this.x = target.x();
                this.y = target.y() + 20.0;
                this.z = target.z();
                this.pitch = 89.9F;
            }
            default -> {
            }
        }
    }

    public void rotate(double dx, double dy) {
        this.yaw += (float) dx * 0.15F;
        this.pitch = Mth.clamp(this.pitch + (float) dy * 0.15F, -89.9F, 89.9F);
    }

    public void cycleMode() {
        Mode[] values = Mode.values();
        this.mode = values[(this.mode.ordinal() + 1) % values.length];
    }

    public void cycleTracked(List<ReplayClientController.GhostState> ghosts) {
        if (ghosts.isEmpty()) {
            this.tracked = null;
            return;
        }
        int index = -1;
        for (int i = 0; i < ghosts.size(); i++) {
            if (ghosts.get(i).uuid().equals(this.tracked)) {
                index = i;
                break;
            }
        }
        this.tracked = ghosts.get((index + 1) % ghosts.size()).uuid();
    }

    public void toggleBlocks() {
        this.blocksEnabled = !this.blocksEnabled;
    }

    public void toggleEntities() {
        this.entitiesEnabled = !this.entitiesEnabled;
    }

    public void reset() {
        this.initialized = false;
        this.mode = Mode.FREE;
        this.tracked = null;
        this.blocksEnabled = true;
        this.entitiesEnabled = true;
    }

    /** 阶段 73：重新打开回放终端时，自由镜头重新从真实玩家当前位置/朝向起步（不跳回上次的镜头位置）。 */
    public void reinitAtPlayer() {
        this.initialized = false;
    }

    public double getX() { return x; }
    public double getY() { return y; }
    public double getZ() { return z; }
    public float getYaw() { return yaw; }
    public float getPitch() { return pitch; }
    public Mode getMode() { return mode; }
    public UUID getTracked() { return tracked; }
    public boolean isBlocksEnabled() { return blocksEnabled; }
    public boolean isEntitiesEnabled() { return entitiesEnabled; }

    /** 恢复断线前保存的镜头状态（客户端重连续传用）。 */
    public void restore(Mode mode, double x, double y, double z, float yaw, float pitch,
                        UUID tracked, boolean blocksEnabled, boolean entitiesEnabled) {
        this.mode = mode == null ? Mode.FREE : mode;
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
        this.pitch = pitch;
        this.tracked = tracked;
        this.blocksEnabled = blocksEnabled;
        this.entitiesEnabled = entitiesEnabled;
        this.initialized = true;
    }
}
