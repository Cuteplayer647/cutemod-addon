package me.cute.addon.modules;

import me.cute.addon.CuteAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInputC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import net.minecraft.util.PlayerInput;

/**
 * 摔落伤害取消，移植自 SlimefunHelper 的 {@code NoFall}
 * （{@code me.matl114.hacks.modules.move.NoFall}）。
 *
 * <p>四种模式，机制与原文一致：
 * <ul>
 *   <li><b>Vanilla</b>（原文 {@code NO_BYPASS}）：下落超过安全距离后，把位置包换成
 *       「y = 最后一次落地高度 + onGround=false」；</li>
 *   <li><b>Lazy</b>（原文 {@code LAZY_MODE}）：只在本地刚落地那一 tick 发一次同样的包
 *       （y 加 {@code 9E-8}）；</li>
 *   <li><b>Grim</b>（原文 {@code BYPASS_GRIM}）：落地时不发位置包，只发
 *       {@code OnGroundOnly(true)}，随后两个 tick 暂停位置包；</li>
 *   <li><b>GrimPlus</b>（原文 {@code LAZY_GRIM_PLUS}）：落地时**缓存**位置包并取消本 tick 发包，
 *       结束移动后再补发；下一 tick 再取消一次（相当于原文的 restorePos/resyncPos），
 *       然后等服务器回正（setback），期间强制按住跳跃键。<br>
 *       状态机：{@code COMMON → REAPPLY → WAIT_RESYNC → HANDLE_RESYNC → COMMON}。</li>
 * </ul>
 *
 * <p>发包时机：{@code ClientPlayerEntity#sendMovementPackets} 入口（HEAD）由
 * {@code ClientPlayerEntityMixin} 调用 {@link #onSendMovementPackets(ClientPlayerEntity)}；
 * 尾部（TAIL）调用 {@link #afterMovementPackets(ClientPlayerEntity)} 补发缓存的包。
 */
public class NoFallPlus extends Module {
    public enum Mode {
        Vanilla,
        Lazy,
        Grim,
        GrimPlus,
        /** 试验模式：GrimPlus 的复制 + Y 钳制（不改动 GrimPlus）。 */
        GrimPlusPlus
    }

    /** 原文 LAZY_MODE / GrimPlus 用的 y 偏移。 */
    private static final double DELTA_Y = 9E-8;

    /** 原文 GrimPlus 的 latency 常量。 */
    private static final int LATENCY = 3;

    private enum Step {
        COMMON,
        REAPPLY,
        WAIT_RESYNC,
        HANDLE_RESYNC
    }

    private static final MinecraftClient MC = MinecraftClient.getInstance();

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
        .name("mode")
        .description("Vanilla / Lazy / Grim / GrimPlus（GrimPlus 为原文 LAZY_GRIM_PLUS）。")
        .defaultValue(Mode.Vanilla)
        .build()
    );

    /** GrimPlus 触发时缓存包的坐标来源。 */
    public enum FakePos {
        Landing,
        PreMove
    }

    private final Setting<FakePos> fakePos = sgGeneral.add(new EnumSetting.Builder<FakePos>()
        .name("fake-position")
        .description("GrimPlus 触发时缓存包用的坐标：Landing=落地实际坐标（容易触发 groundspoof）；PreMove=移动前坐标（原文 entity.pos）。")
        .defaultValue(FakePos.Landing)
        .build()
    );

    private final Setting<Integer> grimFallDistance = sgGeneral.add(new IntSetting.Builder()
        .name("fall-distance")
        .description("GrimPlusPlus（GRIM_LATEST）：触发所需的最小 client fallDistance。")
        .defaultValue(3)
        .range(0, 20)
        .sliderRange(0, 20)
        .visible(() -> mode.get() == Mode.GrimPlusPlus)
        .build()
    );

    private final Setting<Integer> grimTimeout = sgGeneral.add(new IntSetting.Builder()
        .name("timeout")
        .description("GrimPlusPlus（GRIM_LATEST）：起跳序列的最长 tick 数。")
        .defaultValue(30)
        .range(0, 60)
        .sliderRange(0, 60)
        .visible(() -> mode.get() == Mode.GrimPlusPlus)
        .build()
    );

    private final Setting<Double> extraSafeDistance = sgGeneral.add(new DoubleSetting.Builder()
        .name("extra-safe-distance")
        .description("在服务端 safe_fall_distance 基础上额外加的余量（格）。")
        .defaultValue(0.0)
        .range(0.0, 10.0)
        .sliderRange(0.0, 5.0)
        .build()
    );

    // ---------------------------------------------------------------- 状态

    private double lastGroundY = Double.NaN;
    private double safeDistance = 3.0;

    /** Grim 模式：已经发过 OnGroundOnly，接下来几个 tick 暂停位置包。 */
    private boolean grimWaiting;
    private int grimTicks;

    /** GrimPlus 状态机。 */
    private Step step = Step.COMMON;
    private long ticks;
    private long lastNoFallTick = Long.MIN_VALUE;
    private long lastResyncTick = Long.MIN_VALUE;
    private boolean afterSetback;
    private boolean prevOnGround;

    private boolean hasStored;
    private double storedX;
    private double storedY;
    private double storedZ;
    private boolean storedCollision;

    /** 本 tick 移动前的位置（TickEvent.Pre 里拍快照，= 服务端最后已知位置）。 */
    private boolean hasPre;
    private double preX;
    private double preY;
    private double preZ;

    /** 触发时是否没有按任何方向键（原文 thisStepInNoInputStep）。 */
    private boolean noKeyInput;

    /** GRIM_LATEST：g = 触地前的 fallDistance；e = 参照 Y；f = 序列 tick；h = 已处理/抑制；i = 序列中。 */
    private double grimG;
    private double grimE;
    private int grimF;
    private boolean grimH;
    private boolean grimI;

    /** 冻结结束后短暂禁止再次触发，避免连环触发。 */
    private int cooldown;

    public NoFallPlus() {
        super(CuteAddon.CATEGORY, "no-fall-plus", "摔落伤害取消（移植自 SlimefunHelper NoFall）。");
    }

    private static NoFallPlus instance() {
        return Modules.get().get(NoFallPlus.class);
    }

    @Override
    public void onActivate() {
        resetState();
        lastGroundY = Double.NaN;
    }

    @Override
    public void onDeactivate() {
        resetState();
    }

    private void resetState() {
        grimWaiting = false;
        grimTicks = 0;
        step = Step.COMMON;
        afterSetback = false;
        hasStored = false;
        prevOnGround = false;
        hasPre = false;
        cooldown = 0;
        noKeyInput = false;
        grimG = 0;
        grimE = 0;
        grimF = 0;
        grimH = false;
        grimI = false;
        lastNoFallTick = Long.MIN_VALUE;
        lastResyncTick = Long.MIN_VALUE;
    }

    // ---------------------------------------------------------------- 状态

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        ClientPlayerEntity player = MC.player;
        if (player == null || MC.world == null) return;

        ticks++;
        safeDistance = player.getAttributeValue(EntityAttributes.SAFE_FALL_DISTANCE) + extraSafeDistance.get();

        // 移动前快照：Meteor 的 TickEvent.Pre 在玩家 tickMovement 之前触发，
        // 这里的坐标就是服务端最后已知的位置（原文 entity.pos 的快照时机）。
        preX = player.getX();
        preY = player.getY();
        preZ = player.getZ();
        hasPre = true;

        boolean safePosition = player.isOnGround()
            || player.isTouchingWater()
            || player.isInLava()
            || player.isClimbing()
            || player.hasVehicle()
            || player.hasStatusEffect(StatusEffects.SLOW_FALLING)
            || player.hasStatusEffect(StatusEffects.LEVITATION);

        if (safePosition || Double.isNaN(lastGroundY)) {
            lastGroundY = player.getY();
            grimWaiting = false;
            grimTicks = 0;
        } else if (player.getVelocity().y > 0) {
            lastGroundY = player.getY();
        }

        if (mode.get() == Mode.GrimPlus) tickGrimPlus(player);
        if (mode.get() == Mode.GrimPlusPlus) tickGrimLatest(player);
    }

    private void tickGrimPlus(ClientPlayerEntity player) {
        if (cooldown > 0) cooldown--;

        // 超时回到常规状态（原文 latency 常量 3）
        if (step == Step.WAIT_RESYNC && ticks - lastNoFallTick > 2L * LATENCY) {
            endSequence();
        } else if (step == Step.HANDLE_RESYNC && ticks - lastNoFallTick > LATENCY) {
            endSequence();
        }
    }

    /**
     * 对应原文 {@code applyAfterInputTick}：必须在 {@code Input#tick()} **之后**调用，
     * 否则强制输入会被 `Input.tick()` 用键盘状态覆盖。
     */
    public static float afterInputTick(ClientPlayerEntity player) {
        NoFallPlus module = instance();
        if (module == null || !module.isActive() || player == null) return -1.0F;
        if (module.mode.get() != Mode.GrimPlus) return -1.0F;

        switch (module.step) {
            case REAPPLY -> {
                module.forceInput(player, false, true);      // jump=false，前进保持
                return 1.0F;
            }
            case WAIT_RESYNC, HANDLE_RESYNC -> {
                module.forceInput(player, true, true);       // jump=true + 强制前进
                return 1.0F;
            }
            default -> {
                return -1.0F;
            }
        }
    }

    private void endSequence() {
        hasStored = false;
        step = Step.COMMON;
        cooldown = LATENCY * 2;
        prevOnGround = MC.player != null && MC.player.isOnGround();
    }

    private void forceInput(ClientPlayerEntity player, boolean jump, boolean forward) {
        PlayerInput current = player.input.playerInput;
        player.input.playerInput = new PlayerInput(
            forward, false, false, false, jump, current.sneak(), current.sprint()
        );
    }

    @EventHandler
    private void onReceivePacket(PacketEvent.Receive event) {
        if (mode.get() != Mode.GrimPlus) return;
        if (!(event.packet instanceof PlayerPositionLookS2CPacket)) return;

        afterSetback = true;
        lastResyncTick = ticks;

        if (step == Step.WAIT_RESYNC) {
            step = Step.HANDLE_RESYNC;
            lastNoFallTick = ticks;
        }
    }

    /** 是否已经掉到"不安全"高度以下。 */
    private boolean unsafeFall() {
        ClientPlayerEntity player = MC.player;
        if (player == null || Double.isNaN(lastGroundY)) return false;
        return player.getY() <= lastGroundY - safeDistance;
    }

    // ---------------------------------------------------------------- 发包（由 mixin 调用）

    /**
     * @return {@code true} = 这一 tick 的正常位置包已被拦截
     */
    public static boolean onSendMovementPackets(ClientPlayerEntity player) {
        NoFallPlus module = instance();
        if (module == null || !module.isActive() || player == null || MC.getNetworkHandler() == null) {
            return false;
        }

        return switch (module.mode.get()) {
            case Vanilla -> module.vanilla(player);
            case Lazy -> module.lazy(player);
            case Grim -> module.grim(player);
            case GrimPlus -> module.grimPlus(player);
            case GrimPlusPlus -> module.grimPlusPlus(player);
        };
    }

    /** 移动包发完之后：补发 GrimPlus 缓存的位置包；GrimPlusPlus 做周期归零。 */
    public static void afterMovementPackets(ClientPlayerEntity player) {
        NoFallPlus module = instance();
        if (module == null || !module.isActive()) return;


        if (!module.hasStored || MC.getNetworkHandler() == null) return;

        // 只在触发那一 tick 补发一次（对应原文 postModify 里的 sendPacket(storedPacketMove)）
        MC.getNetworkHandler().sendPacket(new PlayerMoveC2SPacket.PositionAndOnGround(
            module.storedX, module.storedY, module.storedZ, false, module.storedCollision
        ));

        module.hasStored = false;
    }

    /** 原文 NO_BYPASS：下落超距离时，用落点高度代替真实位置发包。 */
    private boolean vanilla(ClientPlayerEntity player) {
        if (!unsafeFall() || player.isOnGround()) return false;

        MC.getNetworkHandler().sendPacket(new PlayerMoveC2SPacket.PositionAndOnGround(
            player.getX(), lastGroundY, player.getZ(), false, player.horizontalCollision
        ));

        return true;
    }

    /** 原文 LAZY_MODE：只在本地刚落地那一 tick 发一次。 */
    private boolean lazy(ClientPlayerEntity player) {
        if (!unsafeFall() || !player.isOnGround()) return false;

        MC.getNetworkHandler().sendPacket(new PlayerMoveC2SPacket.PositionAndOnGround(
            player.getX(), player.getY() + DELTA_Y, player.getZ(), false, player.horizontalCollision
        ));

        return true;
    }

    /** 原文 BYPASS_GRIM：不发位置包，只发 OnGroundOnly(true)，随后两 tick 暂停发包。 */
    private boolean grim(ClientPlayerEntity player) {
        if (grimWaiting) {
            grimTicks++;
            if (grimTicks <= 2) return true;

            grimWaiting = false;
            grimTicks = 0;
            return false;
        }

        if (!unsafeFall() || !player.isOnGround()) return false;

        MC.getNetworkHandler().sendPacket(new PlayerMoveC2SPacket.OnGroundOnly(true, player.horizontalCollision));

        lastGroundY = player.getY();
        grimWaiting = true;
        grimTicks = 0;

        return true;
    }

    /**
     * 原文 LAZY_GRIM_PLUS：
     * <ol>
     *   <li>刚落地：缓存 {@code PositionAndOnGround(y + 9E-8, onGround=false)} 并取消本 tick 发包；</li>
     *   <li>下一 tick：再取消一次（对应原文 {@code restorePos()} + {@code resyncPos()}）；</li>
     *   <li>之后等 setback（{@code PlayerPositionLookS2CPacket}），期间强制 jump。</li>
     * </ol>
     */
    private boolean grimPlus(ClientPlayerEntity player) {
        // 原文 REAPPLY 阶段：restorePos() + resyncPos()，本 tick 正常发包
        if (step == Step.REAPPLY) {
            player.setPosition(preX, preY, preZ);
            step = Step.WAIT_RESYNC;
            return false;
        }

        // WAIT/HANDLE 阶段：正常发包，只等 setback / 超时
        if (step == Step.WAIT_RESYNC || step == Step.HANDLE_RESYNC) {
            return false;
        }

        if (step != Step.COMMON || cooldown > 0 || !hasPre) return false;

        boolean onGround = player.isOnGround();
        boolean justLanded = onGround && !prevOnGround;
        prevOnGround = onGround;

        if (!justLanded || !unsafeFall()) return false;

        // 原文：缓存包用「tick 开始时的位置」（= 服务端最后已知位置）+ 9E-8，onGround=false
        if (fakePos.get() == FakePos.Landing) {
            storedX = player.getX();
            storedY = player.getY() + DELTA_Y;
            storedZ = player.getZ();
        } else {
            storedX = preX;
            storedY = preY + DELTA_Y;
            storedZ = preZ;
        }
        storedCollision = player.horizontalCollision;
        hasStored = true;

        // 原文 thisStepInNoInputStep：触发时没有按方向键 → 等待阶段强制向前跳
        PlayerInput current = player.input.playerInput;
        noKeyInput = !current.forward() && !current.backward() && !current.left() && !current.right();


        lastNoFallTick = ticks;
        lastGroundY = preY;
        afterSetback = false;
        step = Step.REAPPLY;
        prevOnGround = false;

        // 取消本 tick 的正常位置包（TAIL 会补发缓存的包）
        return true;
    }

    // ---------------------------------------------------------------- GrimPlusPlus（OpenHachimi GRIM_LATEST）

    /**
     * GrimPlusPlus：1:1 移植 OpenHachimi {@code NoFall} 的 {@code GRIM_LATEST} 模式。
     *
     * <p>原文流程（{@code onTickPre} + {@code onSendImmediately2}）：
     * <ol>
     *   <li>平时记录 {@code g = player.fallDistance}（水里置 0）；</li>
     *   <li>当某个要发出的移动包是"落地包"（{@code isOnGround=true}）且 {@code g > fallDistance}：<br>
     *       记录参照 Y，发 {@code ClientCommandC2SPacket(START_FALL_FLYING)}（鞘翅包），
     *       非潜行时补一对 {@code PlayerInputC2SPacket}（sneak true → false），进入序列 {@code i=true}；</li>
     *   <li>序列中：站在地面就 {@code player.jump()} 并记录 {@code e}；每 tick {@code f++}；
     *       当 {@code y - 1 > e} 或 {@code f > timeout} 时结束序列，{@code h=true} 并释放所有按键；</li>
     *   <li>序列中同时把水平输入清零（原文把 {@code movementVector} 两个分量都置 0）。</li>
     * </ol>
     *
     * <p>本实现用 Meteor 的 {@code PacketEvent.Send} 监听出站移动包，其余一致。
     * 原文的 {@code GroundSpoof} 选项（把落地包的 onGround 改成 false）需要改包字段，暂未移植。
     */
    private boolean grimPlusPlus(ClientPlayerEntity player) {
        return false;
    }

    /** 每 tick 维护 GRIM_LATEST 的状态机（替代原文 onTickPre）。 */
    private void tickGrimLatest(ClientPlayerEntity player) {
        if (mode.get() != Mode.GrimPlusPlus) return;

        if (!grimI) {
            grimG = player.isTouchingWater() ? 0.0 : player.fallDistance;
            return;
        }

        if (player.isOnGround()) {
            player.jump();
            grimE = player.getY();
        }

        grimF++;

        if (player.getY() - 1.0 > grimE || grimF > grimTimeout.get()) {
            grimI = false;
            grimF = 0;
            grimH = true;

            // 释放所有按键（原文对 5 个 KeyBinding 调 WK()，等价于 setPressed(false)）
            MC.options.jumpKey.setPressed(false);
            MC.options.forwardKey.setPressed(false);
            MC.options.backKey.setPressed(false);
            MC.options.leftKey.setPressed(false);
            MC.options.rightKey.setPressed(false);
        }
    }

    /** 序列中禁止水平移动（由 ClientPlayerEntityMixin 在 input.tick() 之后调用）。 */
    public static boolean grimLatestZeroInput() {
        NoFallPlus module = instance();
        return module != null && module.isActive()
            && module.mode.get() == Mode.GrimPlusPlus
            && module.grimI;
    }

    /** 监听出站移动包：落地包触发鞘翅包（替代原文 onSendImmediately2 的 GRIM_LATEST 分支）。 */
    @EventHandler
    private void onSendMovementPacket(PacketEvent.Send event) {
        if (mode.get() != Mode.GrimPlusPlus) return;
        if (MC.player == null || MC.getNetworkHandler() == null) return;
        if (!(event.packet instanceof PlayerMoveC2SPacket packet)) return;
        if (MC.player.isTouchingWater()) return;

        if (!grimH && packet.isOnGround() && grimG > grimFallDistance.get()) {
            grimE = packet.getY(grimE);

            MC.getNetworkHandler().sendPacket(new ClientCommandC2SPacket(
                MC.player, ClientCommandC2SPacket.Mode.START_FALL_FLYING
            ));

            if (!MC.player.isSneaking()) {
                PlayerInput base = MC.player.input.playerInput;
                MC.getNetworkHandler().sendPacket(new PlayerInputC2SPacket(new PlayerInput(
                    base.forward(), base.backward(), base.left(), base.right(), base.jump(), true, base.sprint()
                )));
                MC.getNetworkHandler().sendPacket(new PlayerInputC2SPacket(new PlayerInput(
                    base.forward(), base.backward(), base.left(), base.right(), base.jump(), false, base.sprint()
                )));
            }

            grimI = true;
        } else {
            grimH = packet.isOnGround();
        }
    }
}
