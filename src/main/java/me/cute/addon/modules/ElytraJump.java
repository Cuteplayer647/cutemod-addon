package me.cute.addon.modules;

import me.cute.addon.CuteAddon;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.block.BlockState;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec2f;
import net.minecraft.world.World;

/**
 * 贴地滑翔（ElytraJump）。
 *
 * <p>移植自 SlimefunHelper 的同名模块，只保留本体行为，原版里依赖框架的部分
 * （Baritone 寻路、自动挖障碍、射线避障、丢包队列、QueueMine）已全部删除。
 *
 * <p>逻辑：
 * <ol>
 *   <li>每 tick 检查脚下 {@code ground-height} 格内有没有可站立方块；有就进入 "work" 状态；</li>
 *   <li>work 状态下，如果正在滑翔（或上一 tick 在滑翔），把 pitch 固定成 {@code pitch}（默认 80，俯冲）；</li>
 *   <li>可选的 {@code axis-strict}：把 yaw 吸附到最近的 45° 轴线上；</li>
 *   <li>输入采样之后：在地面就强制"前进 + 疾跑 + 跳跃"；在空中就强制"前进 + 疾跑"，
 *       如果满足开鞘条件但还没滑翔，就补发 {@code START_FALL_FLYING} 包。</li>
 * </ol>
 *
 * <p>效果就是贴着地面连续起跳/开鞘，保持低空滑翔前进。
 */
public class ElytraJump extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Double> pitch = sgGeneral.add(new DoubleSetting.Builder()
        .name("pitch")
        .description("贴地滑翔时固定的俯仰角（80 就是几乎垂直向下俯冲）。")
        .defaultValue(80.0)
        .range(-90.0, 90.0)
        .sliderRange(-90.0, 90.0)
        .build()
    );

    private final Setting<Double> groundHeight = sgGeneral.add(new DoubleSetting.Builder()
        .name("ground-height")
        .description("脚下多少格内有方块就算「贴地」。")
        .defaultValue(3.0)
        .range(0.0, 10.0)
        .sliderRange(0.0, 10.0)
        .build()
    );

    private final Setting<Boolean> axisStrict = sgGeneral.add(new BoolSetting.Builder()
        .name("axis-strict")
        .description("把朝向吸附到最近的 45° 轴线上（偏差 10° 以内才吸）。")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> sneak = sgGeneral.add(new BoolSetting.Builder()
        .name("sneak")
        .description("强制潜行（原模块的 sneak 选项）。")
        .defaultValue(false)
        .build()
    );

    /** 本 tick 是否处于"贴地"状态。 */
    private boolean workThisTick;

    /** 上一 tick 是否在滑翔（贴地瞬间滑翔状态可能被清掉，用这个兜一帧）。 */
    private boolean lastGliding;

    public ElytraJump() {
        super(CuteAddon.CATEGORY, "elytra-jump", "贴地滑翔：自动俯冲、跳跃并补开鞘，保持低空飞行。");
    }

    private static ElytraJump instance() {
        return Modules.get().get(ElytraJump.class);
    }

    /** Mixin 在 {@code ClientPlayerEntity#tickMovement} HEAD 调用（输入采样之前）。 */
    public static void preTick(ClientPlayerEntity player) {
        ElytraJump module = instance();
        if (module == null) return;

        module.workThisTick = false;
        if (!module.isActive() || player == null) return;

        BlockPos ground = findGround(player, module.groundHeight.get());
        if (ground == null) return;

        module.workThisTick = true;

        if (player.isGliding() || module.lastGliding) {
            player.setPitch(module.pitch.get().floatValue());
        }

        if (module.axisStrict.get()) {
            player.setYaw(axis(player.getYaw()));
        }
    }

    /** Mixin 在 {@code ClientPlayerEntity#tickMovement} 里 {@code input.tick()} 之后调用。 */
    public static Vec2f afterInput(ClientPlayerEntity player) {
        ElytraJump module = instance();
        if (module == null || player == null) return null;

        if (!module.isActive()) {
            module.lastGliding = player.isGliding();
            return null;
        }

        Vec2f forced = null;

        if (module.workThisTick) {
            if (player.isOnGround()) {
                // 贴地：跳
                forced = forceInput(player, true, module.sneak.get());
                player.setSprinting(true);
            } else {
                // 空中：没在滑翔就补开鞘，然后继续往前
                if (!player.isGliding() && player.checkGliding()) {
                    if (module.mc.getNetworkHandler() != null) {
                        module.mc.getNetworkHandler().sendPacket(new ClientCommandC2SPacket(
                            player, ClientCommandC2SPacket.Mode.START_FALL_FLYING
                        ));
                    }
                }

                forced = forceInput(player, false, module.sneak.get());
            }
        }

        module.lastGliding = player.isGliding();
        return forced;
    }

    /** 强制按住"前进 + 疾跑"，并按需给跳跃/潜行，保留左右平移。 */
    private static Vec2f forceInput(ClientPlayerEntity player, boolean jump, boolean sneak) {
        PlayerInput current = player.input.playerInput;

        player.input.playerInput = new PlayerInput(
            true,               // forward
            false,              // backward
            current.left(),
            current.right(),
            jump,
            sneak,
            true                // sprint
        );

        float x = (current.right() ? 1.0F : 0.0F) - (current.left() ? 1.0F : 0.0F);
        return new Vec2f(x, 1.0F);
    }

    /** 找脚下 groundHeight 格内最高的非空碰撞方块。 */
    private static BlockPos findGround(ClientPlayerEntity player, double height) {
        if (player.getEntityWorld() == null) return null;

        World world = player.getEntityWorld();
        Box box = player.getBoundingBox().stretch(0.0, -height, 0.0);

        BlockPos min = BlockPos.ofFloored(box.minX, box.minY, box.minZ);
        BlockPos max = BlockPos.ofFloored(box.maxX, box.maxY, box.maxZ);

        BlockPos best = null;
        for (BlockPos pos : BlockPos.iterate(min, max)) {
            BlockState state = world.getBlockState(pos);
            if (state.isAir()) continue;
            if (state.getCollisionShape(world, pos).isEmpty()) continue;

            if (best == null || pos.getY() > best.getY()) best = pos.toImmutable();
        }

        return best;
    }

    /** 把 yaw 吸附到最近的 45° 轴线上，偏差超过 10° 就不动。 */
    private static float axis(float currentYaw) {
        float yaw = currentYaw % 360.0F;
        if (yaw > 180.0F) yaw -= 360.0F;
        if (yaw < -180.0F) yaw += 360.0F;

        float nearest = Math.round(yaw / 45.0F) * 45.0F;
        if (nearest > 180.0F) nearest -= 360.0F;
        if (nearest < -180.0F) nearest += 360.0F;

        float diff = Math.abs(yaw - nearest);
        if (diff > 180.0F) diff = 360.0F - diff;

        return diff <= 10.0F ? nearest : currentYaw;
    }
}
