package me.cute.addon.modules;

import me.cute.addon.CuteAddon;
import meteordevelopment.meteorclient.events.entity.player.BlockBreakingCooldownEvent;
import meteordevelopment.meteorclient.events.entity.player.StartBreakingBlockEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.CollisionShapeEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.c2s.play.HandSwingC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShapes;

import java.util.List;

/**
 * 快速挖掘，移植自 OpenHachimi 的 {@code SpeedMine}（源码类名 {@code BlockPosBoxMultitask}）
 * 与它的进度引擎 {@code BlockPosPlayerHelper}。
 *
 * <p>两种模式：
 * <ul>
 *   <li><b>Packet</b>：自己模拟挖掘进度，进度满时发 {@code STOP_DESTROY_BLOCK}；</li>
 *   <li><b>Damage</b>：保留原版挖掘流程，只用 {@code NoDelay} 去掉原版挖掘冷却。</li>
 * </ul>
 *
 * <p>本版本额外移植了：双挖（DoubleBreak）、自动切换工具（AutoSwitch + SwapAction）、
 * Grim 绕过（DisablerNewDisablerMode）、挥动模式（SwingMode）。
 */
public class PacketMinePlus extends Module {
    public enum Mode {
        Packet,
        Damage
    }

    public enum Selection {
        All,
        Whitelist,
        Blacklist
    }

    public enum SwapMode {
        Hotbar,
        Pick
    }

    public enum Grim {
        None,
        Disabler,
        NewDisabler,
        Strict,
        Time
    }

    public enum Swing {
        Normal,
        Packet,
        Render,
        None
    }

    public enum RotateMode {
        Visible,
        Silent
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgEngine = settings.createGroup("Engine");
    private final SettingGroup sgRender = settings.createGroup("Render");

    // ---------------------------------------------------------------- 通用

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
        .name("mode")
        .description("Packet：自己算进度并发包；Damage：原版挖掘 + 去冷却。")
        .defaultValue(Mode.Packet)
        .build()
    );

    private final Setting<Double> speed = sgGeneral.add(new DoubleSetting.Builder()
        .name("speed")
        .description("挖掘进度倍率（越大越快）。1.0 = 按工具真实速度。")
        .defaultValue(1.0)
        .range(0.1, 20.0)
        .sliderRange(0.1, 10.0)
        .build()
    );

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range")
        .description("交互距离，超过这个距离的方块不会开始挖。")
        .defaultValue(5.0)
        .range(1.0, 8.0)
        .sliderRange(1.0, 8.0)
        .build()
    );

    private final Setting<Selection> selection = sgGeneral.add(new EnumSetting.Builder<Selection>()
        .name("selection")
        .description("白名单 / 黑名单 / 全部。")
        .defaultValue(Selection.All)
        .build()
    );

    private final Setting<List<Block>> whitelist = sgGeneral.add(new BlockListSetting.Builder()
        .name("whitelist")
        .description("只挖这些方块（Selection = Whitelist 时生效）。")
        .defaultValue(Blocks.OBSIDIAN, Blocks.ENDER_CHEST)
        .visible(() -> selection.get() == Selection.Whitelist)
        .build()
    );

    private final Setting<List<Block>> blacklist = sgGeneral.add(new BlockListSetting.Builder()
        .name("blacklist")
        .description("不挖这些方块（Selection = Blacklist 时生效）。")
        .defaultValue(Blocks.FIRE)
        .visible(() -> selection.get() == Selection.Blacklist)
        .build()
    );

    private final Setting<Boolean> noDelay = sgGeneral.add(new BoolSetting.Builder()
        .name("no-delay")
        .description("去掉原版两次挖掘之间的冷却（对应原文 NoDelay）。")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> noCollision = sgGeneral.add(new BoolSetting.Builder()
        .name("no-collision")
        .description("挖掘中的方块按空气处理碰撞（对应原文 NoCollision）。")
        .defaultValue(false)
        .build()
    );

    // ---------------------------------------------------------------- 引擎

    private final Setting<Swing> swing = sgEngine.add(new EnumSetting.Builder<Swing>()
        .name("swing")
        .description("挥动方式：Normal 客户端+发包；Packet 只发包；Render 只做动画；None 不挥。")
        .defaultValue(Swing.Normal)
        .build()
    );

    private final Setting<Boolean> doubleBreak = sgEngine.add(new BoolSetting.Builder()
        .name("double-break")
        .description("双挖：开始和完成时各多发一个 STOP_DESTROY_BLOCK（原文 DoubleBreak）。")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> autoSwitch = sgEngine.add(new BoolSetting.Builder()
        .name("auto-switch")
        .description("自动切到最快的工具（原文 AutoSwitch）。")
        .defaultValue(false)
        .build()
    );

    private final Setting<SwapMode> swapMode = sgEngine.add(new EnumSetting.Builder<SwapMode>()
        .name("swap-action")
        .description("Hotbar：只切热键槽；Pick：从背包里换进来（原文 SwapAction）。")
        .defaultValue(SwapMode.Hotbar)
        .visible(autoSwitch::get)
        .build()
    );

    private final Setting<Grim> grim = sgEngine.add(new EnumSetting.Builder<Grim>()
        .name("grim")
        .description("Grim 绕过（原文 DisablerNewDisablerMode）：Disabler/NewDisabler 补发包，Strict/Time 加延迟。")
        .defaultValue(Grim.None)
        .build()
    );

    private final Setting<Integer> holdTicks = sgEngine.add(new IntSetting.Builder()
        .name("hold-ticks")
        .description("进度满后再保持多少 tick 才发 STOP（原文 HoldTicks）。0 = 立即。")
        .defaultValue(0)
        .range(0, 60)
        .sliderRange(0, 60)
        .build()
    );

    private final Setting<Boolean> instantMine = sgEngine.add(new BoolSetting.Builder()
        .name("instant-mine")
        .description("破掉后立刻重新开始挖同一个位置（原文 InstantMine）。")
        .defaultValue(false)
        .build()
    );

    private final Setting<Integer> retryTicks = sgEngine.add(new IntSetting.Builder()
        .name("retry-ticks")
        .description("InstantMine 最多重试多少次。")
        .defaultValue(10)
        .range(1, 60)
        .sliderRange(1, 60)
        .visible(instantMine::get)
        .build()
    );

    private final Setting<Integer> maxTicks = sgEngine.add(new IntSetting.Builder()
        .name("max-ticks")
        .description("单个方块最多挖多少 tick，超过就放弃。0 = 不限制。")
        .defaultValue(0)
        .range(0, 400)
        .sliderRange(0, 400)
        .build()
    );

    private final Setting<RotateMode> rotateMode = sgEngine.add(new EnumSetting.Builder<RotateMode>()
        .name("rotate-mode")
        .description("Visible：直接转客户端视角；Silent：只发看向包，不改变本地视角。")
        .defaultValue(RotateMode.Silent)
        .build()
    );

    private final Setting<Boolean> startRotate = sgEngine.add(new BoolSetting.Builder()
        .name("start-rotate")
        .description("开始挖时自动转向方块（原文 StartRotate）。")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> endRotate = sgEngine.add(new BoolSetting.Builder()
        .name("end-rotate")
        .description("挖完时自动转向方块（原文 EndRotate）。")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> mineAir = sgEngine.add(new BoolSetting.Builder()
        .name("mine-air")
        .description("允许对空气方块发包（原文 MineAir，用于幽灵方块）。")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> onlyOnGround = sgEngine.add(new BoolSetting.Builder()
        .name("only-on-ground")
        .description("只在站在地面上时工作。")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> pauseOnFlying = sgEngine.add(new BoolSetting.Builder()
        .name("pause-on-flying")
        .description("滑翔时暂停。")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> pauseInFluid = sgEngine.add(new BoolSetting.Builder()
        .name("pause-in-fluid")
        .description("在流体里暂停。")
        .defaultValue(false)
        .build()
    );

    // ---------------------------------------------------------------- 渲染

    private final Setting<Boolean> render = sgRender.add(new BoolSetting.Builder()
        .name("render")
        .description("渲染正在挖掘的方块。")
        .defaultValue(true)
        .build()
    );

    private final Setting<ShapeMode> shapeMode = sgRender.add(new EnumSetting.Builder<ShapeMode>()
        .name("shape-mode")
        .description("渲染形状。")
        .defaultValue(ShapeMode.Both)
        .visible(render::get)
        .build()
    );

    private final Setting<SettingColor> sideColor = sgRender.add(new ColorSetting.Builder()
        .name("side-color")
        .description("填充颜色。")
        .defaultValue(new SettingColor(0, 255, 180, 60))
        .visible(render::get)
        .build()
    );

    private final Setting<SettingColor> lineColor = sgRender.add(new ColorSetting.Builder()
        .name("line-color")
        .description("描边颜色。")
        .defaultValue(new SettingColor(0, 255, 180, 200))
        .visible(render::get)
        .build()
    );

    // ---------------------------------------------------------------- 状态

    private BlockPos target;
    private Direction targetDirection = Direction.UP;
    private float progress;
    private float renderProgress;
    private boolean sentStart;
    private int holdCounter;
    private int retries;
    private int ticks;

    private long startMs;
    private long lastStopMs;
    private float progressPerTick;

    /** 自动切换工具前选中的热键槽（-1 = 没换过）。 */
    private int originalSlot = -1;
    /** 自动切换时若工具在背包里，记录它在 playerScreenHandler 的槽位。 */
    private int swappedScreenSlot = -1;

    public PacketMinePlus() {
        super(CuteAddon.CATEGORY, "packet-mine-plus", "快速挖掘（移植自 OpenHachimi SpeedMine）。");
    }

    @Override
    public void onDeactivate() {
        reset();
    }

    private void reset() {
        restoreTool();

        target = null;
        targetDirection = Direction.UP;
        progress = 0;
        renderProgress = 0;
        sentStart = false;
        holdCounter = 0;
        retries = 0;
        ticks = 0;
        progressPerTick = 0;
    }

    // ---------------------------------------------------------------- 事件

    /** 左键点方块：Packet 模式下拦下原版，改走自己的引擎。 */
    @EventHandler
    private void onStartBreakingBlock(StartBreakingBlockEvent event) {
        if (mode.get() != Mode.Packet) return;
        if (!canMine(event.blockPos)) return;
        if (grimPaused()) return;

        event.cancel();
        startMining(event.blockPos, event.direction);
    }

    @EventHandler
    private void onBlockBreakingCooldown(BlockBreakingCooldownEvent event) {
        if (!noDelay.get()) return;
        event.cooldown = 0;
    }

    @EventHandler
    private void onCollisionShape(CollisionShapeEvent event) {
        if (!noCollision.get() || target == null) return;
        if (!event.pos.equals(target) || progress <= 0.0F) return;

        event.shape = VoxelShapes.empty();
        event.cancel();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mode.get() != Mode.Packet) return;
        if (mc.player == null || mc.world == null || mc.getNetworkHandler() == null) {
            reset();
            return;
        }

        if (target == null) {
            renderProgress = 0;
            return;
        }

        if (onlyOnGround.get() && !mc.player.isOnGround()) return;
        if (pauseOnFlying.get() && mc.player.isGliding()) return;
        if (pauseInFluid.get() && mc.player.isInFluid()) return;

        BlockState state = mc.world.getBlockState(target);

        // 方块已经没了
        if (state.isAir() && !mineAir.get()) {
            reset();
            return;
        }

        if (!sentStart) {
            startMs = System.currentTimeMillis();

            // 自动换工具：必须在发包前换好，服务端才会按"手上工具"算进度
            if (autoSwitch.get()) switchToBestTool(state);

            // 用原版 calcBlockBreakingDelta 得到「每 tick 的 0~1 进度增量」，再乘速度倍率
            progressPerTick = state.calcBlockBreakingDelta(mc.player, mc.world, target) * speed.get().floatValue();

            // Grim Disabler / 双挖：先补一个 STOP（此时服务端还没有挖掘会话，不影响后续 START）
            if (grim.get() == Grim.Disabler || doubleBreak.get()) {
                sendAction(PlayerActionC2SPacket.Action.STOP_DESTROY_BLOCK, target, targetDirection);
            }

            swingHand();
            sendAction(PlayerActionC2SPacket.Action.START_DESTROY_BLOCK, target, targetDirection);
            sentStart = true;
            ticks = 0;
            holdCounter = 0;

            // Grim NewDisabler：再补一个 y=-999 的假 START
            if (grim.get() == Grim.NewDisabler) {
                sendAction(PlayerActionC2SPacket.Action.START_DESTROY_BLOCK, new BlockPos(0, -999, 0), Direction.UP);
            }

            if (startRotate.get()) faceBlock(target);
        }

        if (holdCounter < holdTicks.get()) {
            holdCounter++;
            return;
        }

        // Grim Strict/Time：按"应该挖多久"限制发包节奏
        if (grimMakesWait()) return;

        progress = Math.min(1.0F, progress + Math.max(0.0001F, progressPerTick));

        if (progress >= 1.0F) {
            sendAction(PlayerActionC2SPacket.Action.STOP_DESTROY_BLOCK, target, targetDirection);
            lastStopMs = System.currentTimeMillis();

            // 双挖：完成后再补一轮 START+STOP（第二份挖掘进度）
            if (doubleBreak.get()) {
                sendAction(PlayerActionC2SPacket.Action.START_DESTROY_BLOCK, target, targetDirection);
                sendAction(PlayerActionC2SPacket.Action.STOP_DESTROY_BLOCK, target, targetDirection);
            }

            if (endRotate.get()) faceBlock(target);

            // 立即重挖：破掉之后再补一组 START，用于重破幽灵方块
            if (instantMine.get() && retries < retryTicks.get()) {
                retries++;
                progress = 0;
                sentStart = false;
                return;
            }

            reset();
            return;
        }

        if (maxTicks.get() > 0 && ++ticks > maxTicks.get()) reset();
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (!render.get() || target == null) return;

        // 从中心按进度放大，和原文的动画一致
        renderProgress += (progress - renderProgress) * (float) Math.min(1.0, event.frameTime * 20.0);

        Vec3d center = Vec3d.ofCenter(target);
        double half = 0.5 * Math.max(0.02, renderProgress);

        Box box = new Box(
            center.x - half, center.y - half, center.z - half,
            center.x + half, center.y + half, center.z + half
        );

        Color side = sideColor.get();
        Color line = lineColor.get();
        event.renderer.box(box, side, line, shapeMode.get(), 0);
    }

    // ---------------------------------------------------------------- 内部

    private void startMining(BlockPos pos, Direction direction) {
        target = pos.toImmutable();
        targetDirection = direction == null ? Direction.UP : direction;
        progress = 0;
        sentStart = false;
        holdCounter = 0;
        retries = 0;
        ticks = 0;
    }

    private boolean canMine(BlockPos pos) {
        if (mc.player == null || mc.world == null) return false;

        BlockState state = mc.world.getBlockState(pos);
        if (state.isAir() && !mineAir.get()) return false;

        Block block = state.getBlock();
        if (selection.get() == Selection.Whitelist && !whitelist.get().contains(block)) return false;
        if (selection.get() == Selection.Blacklist && blacklist.get().contains(block)) return false;

        if (mc.player.getEyePos().distanceTo(Vec3d.ofCenter(pos)) > range.get()) return false;

        if (onlyOnGround.get() && !mc.player.isOnGround()) return false;
        if (pauseOnFlying.get() && mc.player.isGliding()) return false;
        if (pauseInFluid.get() && mc.player.isInFluid()) return false;

        return true;
    }

    // ---------------------------------------------------------------- 发包

    private void sendAction(PlayerActionC2SPacket.Action action, BlockPos pos, Direction direction) {
        if (mc.getNetworkHandler() == null) return;
        mc.getNetworkHandler().sendPacket(new PlayerActionC2SPacket(action, pos, direction));
    }

    private void swingHand() {
        if (mc.player == null) return;

        switch (swing.get()) {
            case Normal -> mc.player.swingHand(Hand.MAIN_HAND);
            case Packet -> {
                if (mc.getNetworkHandler() != null) {
                    mc.getNetworkHandler().sendPacket(new HandSwingC2SPacket(Hand.MAIN_HAND));
                }
            }
            case Render -> mc.player.swingHand(Hand.MAIN_HAND, false);
            case None -> { }
        }
    }

    private void faceBlock(BlockPos pos) {
        if (mc.player == null) return;

        Vec3d center = Vec3d.ofCenter(pos);
        double dx = center.x - mc.player.getX();
        double dy = center.y - mc.player.getEyeY();
        double dz = center.z - mc.player.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) (-Math.toDegrees(Math.atan2(dy, horizontal)));

        if (rotateMode.get() == RotateMode.Silent) {
            // 只发看向包，不改变本地视角（静默转头）
            if (mc.getNetworkHandler() != null) {
                mc.getNetworkHandler().sendPacket(new PlayerMoveC2SPacket.LookAndOnGround(
                    yaw, pitch, mc.player.isOnGround(), mc.player.horizontalCollision
                ));
            }

            return;
        }

        mc.player.setYaw(yaw);
        mc.player.setPitch(pitch);
    }

    // ---------------------------------------------------------------- 自动切换工具

    private void switchToBestTool(BlockState state) {
        if (mc.player == null) return;

        int current = mc.player.getInventory().getSelectedSlot();

        // Hotbar 模式只看 0-8；Pick 模式看整个背包 0-35
        int limit = swapMode.get() == SwapMode.Hotbar ? 9 : 36;
        int best = -1;
        float bestSpeed = 1.0F;

        for (int i = 0; i < limit; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (stack.isEmpty()) continue;

            float speed = stack.getMiningSpeedMultiplier(state);
            if (speed > bestSpeed) {
                bestSpeed = speed;
                best = i;
            }
        }

        if (best == -1 || best == current) return;

        originalSlot = current;

        if (swapMode.get() == SwapMode.Hotbar || best < 9) {
            // 热键槽：直接切选中槽
            mc.player.getInventory().setSelectedSlot(best);
            if (mc.getNetworkHandler() != null) {
                mc.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(best));
            }
            swappedScreenSlot = -1;
        } else if (mc.interactionManager != null) {
            // 背包里：SWAP 到当前热键槽（playerScreenHandler 里 9..35 主背包、36..44 热键）
            int screenSlot = best;
            mc.interactionManager.clickSlot(
                mc.player.playerScreenHandler.syncId, screenSlot, current, SlotActionType.SWAP, mc.player
            );
            swappedScreenSlot = screenSlot;
        }
    }

    private void restoreTool() {
        if (originalSlot == -1 || mc.player == null) return;

        try {
            if (swappedScreenSlot == -1) {
                mc.player.getInventory().setSelectedSlot(originalSlot);
                if (mc.getNetworkHandler() != null) {
                    mc.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(originalSlot));
                }
            } else if (mc.interactionManager != null) {
                // 换回去：同一个槽位再 SWAP 一次
                mc.interactionManager.clickSlot(
                    mc.player.playerScreenHandler.syncId, swappedScreenSlot, originalSlot, SlotActionType.SWAP, mc.player
                );
            }
        } finally {
            originalSlot = -1;
            swappedScreenSlot = -1;
        }
    }

    // ---------------------------------------------------------------- Grim 绕过

    /** Strict / Time / NewDisabler 在 STOP 之后要等 280ms 才能开下一个（原文 alP()）。 */
    private boolean grimPaused() {
        if (grim.get() == Grim.None || grim.get() == Grim.Disabler) return false;
        return System.currentTimeMillis() - lastStopMs <= 280L;
    }

    /** Strict / Time：按工具真实速度算出"应该花多久"，没到时间就先别发包（原文 xt() 的时序检查）。 */
    private boolean grimMakesWait() {
        if (grim.get() != Grim.Strict && grim.get() != Grim.Time) return false;
        if (progressPerTick <= 0.0F) return false;

        double expectedMs = Math.ceil(1.0 / progressPerTick) * 50.0;
        double elapsedMs = System.currentTimeMillis() - startMs;

        return expectedMs - elapsedMs >= 25.0;
    }
}
