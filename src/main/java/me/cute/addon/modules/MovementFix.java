package me.cute.addon.modules;

import me.cute.addon.CuteAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.combat.AnchorAura;
import meteordevelopment.meteorclient.systems.modules.combat.CrystalAura;
import meteordevelopment.meteorclient.systems.modules.combat.KillAura;
import meteordevelopment.meteorclient.systems.modules.movement.Scaffold;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec2f;

import java.lang.reflect.Field;
import java.util.List;

/**
 * 静默转头时的移动方向修复。
 *
 * <ul>
 *   <li><b>Hachimi</b>：移植 OpenHachimi {@code AntiCheat → MovementSync} / {@code MovementTracker.onTick_Pre}。
 *       相机 yaw 用 Meteor 的 {@code preYaw}，结果按原文取整。</li>
 *   <li><b>New</b>：从零实现。硬编码会静默转头的模块（KillAura / Scaffold / CrystalAura / AnchorAura），
 *       任一启用就把移动方向对齐到"第三人称头部朝向"（最近一次静默 rotation 的 yaw）。
 *       相机 yaw 用 {@code tickMovement} 入口的快照，结果不取整。</li>
 * </ul>
 *
 * <p>静默 yaw 从 Meteor 的 {@code Rotations} 内部状态读取（反射）：
 * 队列 {@code rotations}、{@code Rotations$Rotation} 的 {@code yaw/priority/clientSide}、{@code preYaw}。
 */
public class MovementFix extends Module {
    public enum Mode {
        Hachimi,
        New
    }

    /** New 模式认为会做静默转头的模块。 */
    @SuppressWarnings("unchecked")
    private static final Class<? extends Module>[] NEW_SILENT_MODULES = new Class[]{
        KillAura.class, Scaffold.class, CrystalAura.class, AnchorAura.class
    };

    private static Field rotationsField;
    private static Field rotationYawField;
    private static Field rotationPitchField;
    private static Field rotationPriorityField;
    private static Field rotationClientSideField;
    private static Field preYawField;

    private static boolean reflectionTried;
    private static boolean reflectionOk;

    /** 本 tick 的相机 yaw 快照（tickMovement 入口记录）。 */
    private static float cameraYawSnapshot = Float.NaN;

    /** New 模式：本 tick 是否临时把玩家朝向改成了头部朝向（移动前套用、发送后还原）。 */
    private static boolean appliedHeadRotation;
    private static float savedYaw;
    private static float savedPitch;
    /** New 模式：最近一次静默 rotation 的 yaw（= 第三人称头部朝向）。 */
    private static float lastHeadYaw = Float.NaN;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
        .name("mode")
        .description("Hachimi：移植实现；New：按硬编码模块持续对齐第三人称头部朝向。")
        .defaultValue(Mode.Hachimi)
        .build()
    );

    public MovementFix() {
        super(CuteAddon.CATEGORY, "movement-fix", "静默转头时的移动方向修复（Hachimi / New）。");
    }

    private static MovementFix instance() {
        return Modules.get().get(MovementFix.class);
    }

    private static void initReflection() {
        if (reflectionTried) return;
        reflectionTried = true;

        try {
            Class<?> rotations = Class.forName("meteordevelopment.meteorclient.utils.player.Rotations");

            rotationsField = rotations.getDeclaredField("rotations");
            rotationsField.setAccessible(true);
            preYawField = rotations.getDeclaredField("preYaw");
            preYawField.setAccessible(true);

            Class<?> rotationClass = Class.forName("meteordevelopment.meteorclient.utils.player.Rotations$Rotation");
            rotationYawField = rotationClass.getDeclaredField("yaw");
            rotationYawField.setAccessible(true);
            rotationPitchField = rotationClass.getDeclaredField("pitch");
            rotationPitchField.setAccessible(true);
            rotationPriorityField = rotationClass.getDeclaredField("priority");
            rotationPriorityField.setAccessible(true);
            rotationClientSideField = rotationClass.getDeclaredField("clientSide");
            rotationClientSideField.setAccessible(true);

            reflectionOk = true;
        } catch (Throwable ignored) {
            reflectionOk = false;
        }
    }

    /** 本 tick 排队的静默 rotation 的 pitch（没有则 NaN）。 */
    private static float pendingRotationPitch() {
        initReflection();
        if (!reflectionOk) return Float.NaN;

        try {
            Object value = rotationsField.get(null);
            if (!(value instanceof List<?> rotations) || rotations.isEmpty()) return Float.NaN;

            float pitch = Float.NaN;
            int bestPriority = Integer.MIN_VALUE;

            for (Object rotation : rotations) {
                if (rotation == null) continue;
                if (rotationClientSideField.getBoolean(rotation)) continue;

                int priority = rotationPriorityField.getInt(rotation);
                if (priority >= bestPriority) {
                    bestPriority = priority;
                    pitch = (float) rotationPitchField.getDouble(rotation);
                }
            }

            return pitch;
        } catch (Throwable ignored) {
            return Float.NaN;
        }
    }

    /** 本 tick 排队的静默 rotation 的 yaw（没有则 NaN）。 */
    private static float pendingRotationYaw() {
        initReflection();
        if (!reflectionOk) return Float.NaN;

        try {
            Object value = rotationsField.get(null);
            if (!(value instanceof List<?> rotations) || rotations.isEmpty()) return Float.NaN;

            float yaw = Float.NaN;
            int bestPriority = Integer.MIN_VALUE;

            for (Object rotation : rotations) {
                if (rotation == null) continue;
                if (rotationClientSideField.getBoolean(rotation)) continue;

                int priority = rotationPriorityField.getInt(rotation);
                if (priority >= bestPriority) {
                    bestPriority = priority;
                    yaw = (float) rotationYawField.getDouble(rotation);
                }
            }

            return yaw;
        } catch (Throwable ignored) {
            return Float.NaN;
        }
    }

    /** 由 {@code ClientPlayerEntityMixin} 在 {@code tickMovement} 入口调用（Meteor 应用旋转之前）。 */
    public static void captureCameraYaw(ClientPlayerEntity player) {
        MovementFix module = instance();
        if (module == null || !module.isActive() || player == null) return;

        cameraYawSnapshot = player.getYaw();
        appliedHeadRotation = false;

        if (module.mode.get() != Mode.New) return;

        // New：移动前把玩家朝向临时换成"第三人称头部朝向"，
        // 这样客户端移动天然按头部方向走，和包里发的 yaw 一致（不需要旋转输入）。
        float headYaw = newHeadYaw();
        if (Float.isNaN(headYaw)) return;

        float headPitch = pendingRotationPitch();

        savedYaw = player.getYaw();
        savedPitch = player.getPitch();

        player.setYaw(headYaw);
        if (!Float.isNaN(headPitch)) player.setPitch(headPitch);

        appliedHeadRotation = true;
    }

    /** 发完移动包后还原相机朝向（由 mixin 在 sendMovementPackets TAIL 调用）。 */
    public static void restoreCameraRotation(ClientPlayerEntity player) {
        if (!appliedHeadRotation || player == null) return;

        player.setYaw(savedYaw);
        player.setPitch(savedPitch);
        appliedHeadRotation = false;
    }

    private static float hachimiCameraYaw(ClientPlayerEntity player) {
        initReflection();
        if (reflectionOk && preYawField != null) {
            try {
                float pre = preYawField.getFloat(null);
                if (Float.isFinite(pre)) return pre;
            } catch (Throwable ignored) {
            }
        }

        return player.getYaw();
    }

    private static float newCameraYaw(ClientPlayerEntity player) {
        return Float.isNaN(cameraYawSnapshot) ? player.getYaw() : cameraYawSnapshot;
    }

    private static boolean anySilentModuleActive() {
        Modules modules = Modules.get();
        for (Class<? extends Module> type : NEW_SILENT_MODULES) {
            if (modules.isActive(type)) return true;
        }
        return false;
    }

    /** New 模式：门控与 Meteor 的 rotation 生命周期同步。 */
    private static float newHeadYaw() {
        if (!anySilentModuleActive()) {
            lastHeadYaw = Float.NaN;
            return Float.NaN;
        }

        float queued = pendingRotationYaw();
        if (!Float.isNaN(queued)) {
            lastHeadYaw = queued;
            return queued;
        }

        if (Rotations.rotating) return lastHeadYaw;

        lastHeadYaw = Float.NaN;
        return Float.NaN;
    }

    /**
     * 由 {@code ClientPlayerEntityMixin} 在 {@code Input#tick()} 之后、移动之前调用。
     *
     * @return 修复后的移动向量；{@code null} 表示不需要改动
     */
    public static Vec2f correctInput(ClientPlayerEntity player) {
        MovementFix module = instance();
        if (module == null || !module.isActive() || player == null) return null;

        Vec2f input = player.input.getMovementInput();
        if (input.x == 0.0F && input.y == 0.0F) return null;

        boolean isNew = module.mode.get() == Mode.New;

        // New 模式：移动方向已经在 tickMovement 入口通过临时朝向解决，这里不再改输入
        if (isNew) return null;

        float headYaw = pendingRotationYaw();
        if (Float.isNaN(headYaw)) return null;

        float camera = isNew ? newCameraYaw(player) : hachimiCameraYaw(player);

        // New：让世界位移朝向第三人称头朝向 → (head - camera)
        // Hachimi：保持原文符号 (camera - head)
        float delta = isNew
            ? MathHelper.wrapDegrees(headYaw - camera)
            : MathHelper.wrapDegrees(camera - headYaw);
        if (Math.abs(delta) < 1.0F) return null;

        float rad = (float) Math.toRadians(delta);
        float cos = MathHelper.cos(rad);
        float sin = MathHelper.sin(rad);

        // x' = x*cos - y*sin，y' = y*cos + x*sin
        // Hachimi 原实现取整；New 保留浮点，避免方向被量化
        float x = isNew ? (input.x * cos - input.y * sin) : Math.round(input.x * cos - input.y * sin);
        float y = isNew ? (input.y * cos + input.x * sin) : Math.round(input.y * cos + input.x * sin);

        return new Vec2f(x, y);
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        // 模块关闭时清掉缓存，避免下次开启用到陈旧朝向
        if (!isActive()) {
            lastHeadYaw = Float.NaN;
            cameraYawSnapshot = Float.NaN;
        }
    }
}
