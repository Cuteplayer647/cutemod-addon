package me.cute.addon.modules;

import me.cute.addon.CuteAddon;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.config.Config;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.UseEffectsComponent;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec2f;

import java.lang.reflect.Field;
import java.util.List;

/**
 * 静默转头时的移动方向修复。
 *
 * <ul>
 *   <li><b>Hachimi</b>：移植 OpenHachimi {@code AntiCheat → MovementSync} / {@code MovementTracker.onTick_Pre}。
 *       按（当前相机 yaw - 静默 yaw）旋转移动向量，结果按原文取整。</li>
 *   <li><b>New</b>：保持镜头方向移动。把玩家原本的移动方向映射到静默朝向那一帧，量化为
 *       WASD 按键位（最多 22.5° 的方向误差），同时旋转本地移动向量；发给服务端的
 *       {@code PlayerInputC2SPacket} 使用量化后的按键位，服务端用静默 yaw 预测出来的移动
 *       与客户端实际位移一致。</li>
 * </ul>
 *
 * <p>静默 yaw 从 Meteor 的 {@code Rotations} 内部状态读取（反射）：
 * 队列 {@code rotations}（队首就是移动包实际使用的 rotation）里 {@code Rotation 的 yaw/pitch}。
 */
public class MovementFix extends Module {
    public enum Mode {
        Hachimi,
        New
    }


    private static Field rotationsField;
    private static Field rotationYawField;
    private static Field rotationPitchField;
    private static Field rotationPriorityField;
    private static Field rotationClientSideField;
    private static Field lastRotationField;
    private static Field lastRotationTimerField;

    private static boolean reflectionTried;
    private static boolean reflectionOk;

    /** 本 tick 的相机 yaw 快照（tickMovement 入口记录）。 */
    private static float cameraYawSnapshot = Float.NaN;

    /** New 模式：本 tick 量化后的按键没有 forward，服务端会按非冲刺预测，本 tick 必须禁止冲刺。 */
    private static boolean sprintSuppressed;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
        .name("mode")
        .description("Hachimi：移植实现；New：保持镜头方向移动，按键位按静默朝向量化，服务端预测一致。")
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

            Class<?> rotationClass = Class.forName("meteordevelopment.meteorclient.utils.player.Rotations$Rotation");
            rotationYawField = rotationClass.getDeclaredField("yaw");
            rotationYawField.setAccessible(true);
            rotationPitchField = rotationClass.getDeclaredField("pitch");
            rotationPitchField.setAccessible(true);
            rotationPriorityField = rotationClass.getDeclaredField("priority");
            rotationPriorityField.setAccessible(true);
            rotationClientSideField = rotationClass.getDeclaredField("clientSide");
            rotationClientSideField.setAccessible(true);

            lastRotationField = rotations.getDeclaredField("lastRotation");
            lastRotationField.setAccessible(true);
            lastRotationTimerField = rotations.getDeclaredField("lastRotationTimer");
            lastRotationTimerField.setAccessible(true);

            reflectionOk = true;
        } catch (Throwable ignored) {
            reflectionOk = false;
        }
    }

    /**
     * Meteor 本 tick 真正用于移动包的那条 rotation（{@code rotations.get(0)}）。
     * Meteor 按 priority 降序插入，队首就是它用在移动包里的朝向（clientSide 标记不影响队首）。
     */
    private static Object primaryRotation() {
        initReflection();
        if (!reflectionOk) return null;

        try {
            Object value = rotationsField.get(null);
            if (!(value instanceof List<?> rotations) || rotations.isEmpty()) return null;
            return rotations.get(0);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 本 tick 排队的静默 rotation 的 pitch（没有则 NaN）。 */
    private static float pendingRotationPitch() {
        Object rotation = primaryRotation();
        if (rotation == null) return Float.NaN;
        try {
            return (float) rotationPitchField.getDouble(rotation);
        } catch (Throwable ignored) {
            return Float.NaN;
        }
    }

    /** 本 tick 排队的静默 rotation 的 yaw（没有则 NaN）。 */
    private static float pendingRotationYaw() {
        Object rotation = primaryRotation();
        if (rotation == null) return Float.NaN;
        try {
            return (float) rotationYawField.getDouble(rotation);
        } catch (Throwable ignored) {
            return Float.NaN;
        }
    }
    /** 由 {@code ClientPlayerEntityMixin} 在 {@code tickMovement} 入口调用（Meteor 应用旋转之前）。 */
    public static void captureCameraYaw(ClientPlayerEntity player) {
        sprintSuppressed = false;

        MovementFix module = instance();
        if (module == null || !module.isActive() || player == null) return;
        if (MinecraftClient.getInstance().getCameraEntity() != player) return;

        cameraYawSnapshot = player.getYaw();
    }

    /** 当前相机 yaw（tickMovement 入口记录，此时 Meteor 还没把玩家朝向换成静默 rotation）。 */
    private static float hachimiCameraYaw(ClientPlayerEntity player) {
        float snapshot = newCameraYaw(player);
        return Float.isFinite(snapshot) ? snapshot : player.getYaw();
    }
    private static float newCameraYaw(ClientPlayerEntity player) {
        return Float.isNaN(cameraYawSnapshot) ? player.getYaw() : cameraYawSnapshot;
    }

    /**
     * 本 tick 的移动包实际会使用的静默 rotation 的 yaw（没有则 NaN）。
     *
     * <p>提前按 Meteor {@code Rotations#onSendMovementPacketsPre} 的逻辑算：
     * <ol>
     *   <li>队列非空 → 队首 {@code rotations.get(0)}；</li>
     *   <li>否则 lastRotation 仍在 hold 期内（timer &lt; rotationHoldTicks）→ lastRotation；</li>
     *   <li>否则本 tick 不发静默 rotation（用相机 yaw）。</li>
     * </ol>
     * 之前用 {@code Rotations.rotating} 判断，会在 hold 刚好过期的那一 tick 误以为还会发静默旋转，
     * 导致头转回来的瞬间有 1~2 个 Simulation 偏移。
     */
    private static float effectiveSilentYaw() {
        float queued = pendingRotationYaw();
        if (!Float.isNaN(queued)) return queued;

        initReflection();
        if (!reflectionOk) return Float.NaN;

        try {
            Object last = lastRotationField.get(null);
            if (last == null) return Float.NaN;

            int timer = lastRotationTimerField.getInt(null);
            int hold = Config.get().rotationHoldTicks.get();
            if (timer >= hold) return Float.NaN;

            return (float) rotationYawField.getDouble(last);
        } catch (Throwable ignored) {
            return Float.NaN;
        }
    }

    /**
     * New 模式：本地玩家 {@code LivingEntity.jump()} 时（冲刺跳的 0.2 水平加速）应该使用的 yaw。
     * 原版用相机 yaw，服务端/Grim 用移动包里的静默 yaw；这里改成静默 yaw 以保持一致。
     */
    public static float jumpYaw(float fallback) {
        MovementFix module = instance();
        if (module == null || !module.isActive() || module.mode.get() != Mode.New) return fallback;

        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.getCameraEntity() != client.player) return fallback;

        float head = effectiveSilentYaw();
        return Float.isNaN(head) ? fallback : head;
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

        // New 模式：保持镜头方向移动，按键位按静默朝向换算（见 quantizedInput）
        if (isNew) return quantizedInput(player, input);

        float headYaw = pendingRotationYaw();
        if (Float.isNaN(headYaw)) return null;

        float camera = hachimiCameraYaw(player);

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

    /**
     * New 模式：保持镜头方向移动。
     *
     * <p>做法和 Southside 的 StrafeFix 一致：把玩家原本的移动方向换算到"静默朝向"这一帧，
     * 量化成最接近的 WASD 按键组合（8 方向，最多 22.5° 误差），然后把量化后的按键位写回
     * {@code player.input.playerInput}（这样 {@code PlayerInputC2SPacket} 也发这个），同时按
     * （静默 yaw - 相机 yaw）旋转本地移动向量。这样：
     * <ul>
     *   <li>客户端位移方向仍近似等于镜头方向的原始意图；</li>
     *   <li>服务端用静默 yaw + 量化后的按键位预测出的位移与客户端实际位移一致。</li>
     * </ul>
     */
    private static Vec2f quantizedInput(ClientPlayerEntity player, Vec2f input) {
        float headYaw = effectiveSilentYaw();
        if (Float.isNaN(headYaw)) return null;

        float camera = hachimiCameraYaw(player);
        float deltaToHead = MathHelper.wrapDegrees(headYaw - camera);
        if (Math.abs(deltaToHead) < 1.0F) return null;

        // 玩家想走的方向（相对镜头）：movementVector = (x=左, y=前)
        float travelYaw = camera - (float) Math.toDegrees(Math.atan2(input.x, input.y));
        float relative = MathHelper.wrapDegrees(travelYaw - headYaw);
        float abs = Math.abs(relative);

        boolean forward = false;
        boolean backward = false;
        boolean left = false;
        boolean right = false;

        if (abs <= 67.5F) forward = true;
        else if (abs >= 112.5F) backward = true;

        if (relative >= 22.5F && relative <= 157.5F) right = true;
        else if (relative <= -22.5F && relative >= -157.5F) left = true;

        PlayerInput old = player.input.playerInput;
        // 服务端（Grim）在玩家冲刺时会强制 forward=+1（并忽略 backward）。
        // 我们换算出的按键里没有 forward 时，客户端必须停止冲刺（并清掉 sprint 键位），
        // 否则服务端会按"冲刺中的 forward"来预测，导致 Simulation 偏移。
        boolean sprint = forward && old.sprint();
        sprintSuppressed = !forward;
        player.input.playerInput = new PlayerInput(
            forward, backward, left, right, old.jump(), old.sneak(), sprint
        );
        if (!forward && player.isSprinting()) {
            player.setSprinting(false);
        }

        // 量化后的按键向量（对角归一化，与 KeyboardInput 一致）
        float x = (left ? 1.0F : 0.0F) - (right ? 1.0F : 0.0F);
        float y = (forward ? 1.0F : 0.0F) - (backward ? 1.0F : 0.0F);
        if (x != 0.0F && y != 0.0F) {
            x *= 0.70710678F;
            y *= 0.70710678F;
        }

        // 客户端实际的移动速度系数（和 ClientPlayerEntity.applyMovementSpeedFactors 一致）：
        // 0.98 × 使用物品倍率 × 潜行倍率，之后再做方向性放大并 clamp 到 1。
        float speedFactor = 0.98F;
        if (player.isUsingItem() && !player.hasVehicle()) {
            speedFactor *= player.getActiveItem().getOrDefault(DataComponentTypes.USE_EFFECTS, UseEffectsComponent.DEFAULT).speedMultiplier();
        }
        if (player.shouldSlowDown()) {
            speedFactor *= (float) player.getAttributeValue(EntityAttributes.SNEAKING_SPEED);
        }

        // 客户端会在"相机坐标系"里对移动向量做方向性放大（applyDirectionalMovementSpeedFactors），
        // 而服务端是在"静默朝向坐标系"里对按键向量做同样的放大；两者的方向不同，放大倍率也不同。
        // 这里预先缩放本地向量，让客户端最终算出来的移动量正好等于服务端按按键位预测的移动量。
        float gBits = directionalScale(x, y);
        float hBits = Math.min(speedFactor * gBits, 1.0F);

        // 当前向量大小（例如 NoSlow 的 ×5 放大）保留
        float magnitude = (float) Math.sqrt(input.x * input.x + input.y * input.y);

        // 客户端玩家 yaw 还是相机 yaw：把按键向量按 (head - camera) 旋转，
        // 使世界位移 = 静默朝向下的按键向量（服务端预测的方向）
        float rad = (float) Math.toRadians(deltaToHead);
        float cos = MathHelper.cos(rad);
        float sin = MathHelper.sin(rad);
        float rx = x * cos - y * sin;
        float ry = y * cos + x * sin;

        float gRotated = directionalScale(rx, ry);
        float divisor = speedFactor * gRotated;
        float k = divisor > 1.0E-6F ? hBits / divisor : 1.0F;
        float length = k * magnitude;

        return new Vec2f(rx * length, ry * length);
    }

    /** 对应原版 {@code getDirectionalMovementSpeedMultiplier}（方向性速度倍率）。 */
    private static float directionalScale(float x, float y) {
        float ax = Math.abs(x);
        float ay = Math.abs(y);
        float max = Math.max(ax, ay);
        if (max <= 0.0F) return 1.0F;

        float min = Math.min(ax, ay);
        float ratio = min / max;
        return MathHelper.sqrt(1.0F + ratio * ratio);
    }

    /** 本 tick 是否禁止本地玩家冲刺（Grim 冲刺预测规则要求）。 */
    public static boolean isSprintSuppressed() {
        return sprintSuppressed;
    }

    @Override
    public void onDeactivate() {
        cameraYawSnapshot = Float.NaN;
        sprintSuppressed = false;
    }
}
