package me.cute.addon.modules;

import me.cute.addon.CuteAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.Vec3d;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.block.CobwebBlock;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;

/**
 * 蜘蛛网不减速 —— 1:1 移植自 OpenHachimi {@code module/movement/NoSlow.java} 的 Web 部分。
 *
 * <p>原文逻辑（照抄，未改动语义）：
 * <ul>
 *   <li>{@code webs} 枚举：{@code Disabled} / {@code Vanilla} / {@code Grim} / {@code GrimMineable}；</li>
 *   <li>{@code webMultiplier}（0~1，默认 1.0）；</li>
 *   <li>拦 {@code Entity#slowMovement}，把 {@code movementMultiplier} 改成
 *       {@code 原版向量 × f}，其中 {@code f = webMultiplier}，且 {@code f == 1.0} 时取 {@code 0.0}；</li>
 *   <li>{@code webs != Vanilla} 时，每 tick 对与玩家碰撞箱相交的蜘蛛网发
 *       {@code STOP_DESTROY_BLOCK}（Grim 绕过）。</li>
 * </ul>
 *
 * <p><b>为什么 f 要取 0</b>：{@code Entity#move} 里只有 {@code movementMultiplier} 非零才进入分支，
 * 而进分支会执行 {@code setVelocity(ZERO)}。所以「零向量」= 完全不限制移动；
 * 如果给 {@code (1,1,1)}，位移虽然不缩放，但每 tick 速度被清零，反而更慢、一顿一顿的。
 */
public class NoWeb extends Module {
    public enum Mode {
        Disabled,
        Vanilla,
        Grim,
        GrimMineable
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    /** 对应原文的 {@code Webs} 设置。原文默认 Disabled；独立模块默认 Grim（否则开启模块等于没开）。 */
    private final Setting<Mode> webs = sgGeneral.add(new EnumSetting.Builder<Mode>()
        .name("webs")
        .description("Disabled=不处理；Vanilla=只取消减速；Grim=取消减速并发送 STOP_DESTROY_BLOCK；GrimMineable=挖方块时不处理。")
        .defaultValue(Mode.Grim)
        .build()
    );

    /** 对应原文的 {@code WebMultiplier}。 */
    private final Setting<Double> webMultiplier = sgGeneral.add(new DoubleSetting.Builder()
        .name("web-multiplier")
        .description("Speed to fall through webs。1.0 = 完全不减速（原文 f 会取 0，即零向量）。")
        .defaultValue(1.0)
        .range(0.0, 1.0)
        .sliderRange(0.0, 1.0)
        .build()
    );

    /** 对应 Hachimi Sprint 的 WebFix：在蜘蛛网中停止疾跑（Grim / GrimMineable 模式）。 */
    private final Setting<Boolean> webFix = sgGeneral.add(new BoolSetting.Builder()
        .name("vanilla-web-fix")
        .description("在蜘蛛网中停止疾跑（Grim / GrimMineable 模式）：避免生存模式在蜘蛛网里发出跳跃包被原版回弹。")
        .defaultValue(true)
        .build()
    );

    public NoWeb() {        super(CuteAddon.CATEGORY, "no-web", "蜘蛛网不减速（移植自 OpenHachimi NoSlow 的 Web 部分）。");
    }

    private static NoWeb instance() {
        return Modules.get().get(NoWeb.class);
    }

    /** 原文 {@code Vw()}。 */
    public static boolean shouldApply() {
        NoWeb module = instance();
        if (module == null || !module.isActive()) return false;

        Mode mode = module.webs.get();
        if (mode == Mode.Disabled) return false;

        if (mode == Mode.GrimMineable) {
            // 原文这里查的是它自己的多任务挖掘目标（BlockPosBoxMultitask）；
            // 本仓库没有那套东西，用「当前是否在破坏方块」等价替代。
            if (module.mc.interactionManager != null && module.mc.interactionManager.isBreakingBlock()) return false;
        }

        return true;
    }

    /**
     * 原文 {@code onSlowMovement} 里对 {@code movementMultiplier} 的改写。
     *
     * @param vanilla 原版传进来的向量（蜘蛛网是 {@code (0.25,0.05,0.25)}，有 weaving 时 {@code (0.5,0.25,0.5)}）
     * @return 改写后的向量；返回 {@code null} 表示不接管（走原版）
     */
    public static net.minecraft.util.math.Vec3d modifiedMultiplier(net.minecraft.util.math.Vec3d vanilla) {
        if (!shouldApply()) return null;

        NoWeb module = instance();
        float f = module.webMultiplier.get().floatValue();
        if (f == 1.0F) f = 0.0F;

        return vanilla.multiply(f);
    }

    /** WebFix 是否生效：模块开启、选项目开启、模式为 Grim/GrimMineable、且碰撞箱外扩 0.3 内有蜘蛛网。 */
    public static boolean webFixActive() {
        NoWeb module = instance();
        if (module == null || !module.isActive() || !module.webFix.get()) return false;

        Mode mode = module.webs.get();
        if (mode != Mode.Grim && mode != Mode.GrimMineable) return false;

        if (module.mc.player == null || module.mc.world == null) return false;

        return inWeb(module.mc.player, 0.3);
    }

    /** WebFix：在蜘蛛网里强制取消疾跑（优先级高于 NoSlowPlus Matrix 的强制疾跑）。 */
    public static void enforceNoSprint(ClientPlayerEntity player) {
        if (player == null) return;
        if (webFixActive()) player.setSprinting(false);
    }

    /** 玩家碰撞箱外扩 {@code expand} 内是否有蜘蛛网（Hachimi {@code WorldUtils.Ng}）。 */
    private static boolean inWeb(ClientPlayerEntity player, double expand) {
        Box box = player.getBoundingBox().expand(expand);

        for (BlockPos pos : BlockPos.iterate(box)) {
            if (player.getEntityWorld().getBlockState(pos).getBlock() instanceof CobwebBlock) return true;
        }

        return false;
    }

    /** 原文 {@code onSendMovementPacketsTail2}：给身上相交的蜘蛛网发 STOP_DESTROY_BLOCK。 */
    public static void sendWebPackets() {
        NoWeb module = instance();
        if (module == null || !module.isActive()) return;

        // 原文条件：webs != Vanilla && Vw()
        if (module.webs.get() == Mode.Vanilla || module.webs.get() == Mode.Disabled) return;
        if (!shouldApply()) return;
        if (module.mc.player == null || module.mc.world == null || module.mc.getNetworkHandler() == null) return;

        Box box = module.mc.player.getBoundingBox();
        BlockPos min = BlockPos.ofFloored(box.minX, box.minY, box.minZ);
        BlockPos max = BlockPos.ofFloored(box.maxX, box.maxY, box.maxZ);

        for (BlockPos pos : BlockPos.iterate(min, max)) {
            if (!(module.mc.world.getBlockState(pos).getBlock() instanceof CobwebBlock)) continue;

            module.mc.getNetworkHandler().sendPacket(new PlayerActionC2SPacket(
                PlayerActionC2SPacket.Action.STOP_DESTROY_BLOCK, pos.toImmutable(), Direction.DOWN
            ));
        }
    }
}
