package me.cute.addon.mixin;

import me.cute.addon.modules.NoWeb;
import me.cute.addon.modules.MovementFix;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.MathHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * NoWeb 的 vanilla-web-fix：在蜘蛛网里实时保持"不疾跑"状态。
 *
 * <p>只靠 {@code tickMovement} TAIL 的 {@code setSprinting(false)} 不够——
 * 彗星的 Sprint 模块或其它模组可能在之后再次调用 {@code setSprinting(true)}。
 * 这里直接拦掉本地玩家在蜘蛛网内的所有 {@code setSprinting(true)}。
 */
@Mixin(LivingEntity.class)
public class LivingEntitySprintMixin {
    private double cutemod$jumpPrevVelX;
    private double cutemod$jumpPrevVelZ;
    private float cutemod$jumpPacketYaw;
    private boolean cutemod$jumpTracked;

    @Inject(method = "setSprinting", at = @At("HEAD"), cancellable = true)
    private void cutemod$noWebForceNoSprint(boolean sprinting, CallbackInfo ci) {
        if (!sprinting) return;
        if ((Object) this != MinecraftClient.getInstance().player) return;

        if (NoWeb.webFixActive()) ci.cancel();
        // MovementFix New 模式：量化后的按键没有 forward 时，服务端按非冲刺预测；
        // 客户端本 tick 也不能被（原版双击/冲刺键、其它模组）重新打开冲刺。
        if (MovementFix.isSprintSuppressed()) ci.cancel();
    }

    /**
     * 冲刺跳时原版会给 {@code (-sin(yaw)*0.2, cos(yaw)*0.2)} 的水平加速；
     * 服务端（Grim 预测）用的 yaw 是本 tick 移动包里的静默 rotation yaw（没有静默旋转时就是相机 yaw）。
     *
     * <p>这里不假设原版/其它模组是用哪个 yaw 算的（例如彗星 Sprint 的 Rage 模式还会改写
     * {@code getYaw()}），而是直接记录 {@code jump()} 前后水平速度的差值（即实际加上的加速），
     * 再把它校正成本 tick 移动包 yaw 对应的 0.2 加速。
     */
    @Inject(method = "jump", at = @At("HEAD"))
    private void cutemod$movementFixJumpHead(CallbackInfo ci) {
        if ((Object) this != MinecraftClient.getInstance().player) return;

        ClientPlayerEntity player = (ClientPlayerEntity) (Object) this;
        cutemod$jumpPrevVelX = player.getVelocity().x;
        cutemod$jumpPrevVelZ = player.getVelocity().z;
        cutemod$jumpPacketYaw = MovementFix.jumpYaw(player.getYaw());
        cutemod$jumpTracked = true;
    }

    @Inject(method = "jump", at = @At("RETURN"))
    private void cutemod$movementFixJumpReturn(CallbackInfo ci) {
        if (!cutemod$jumpTracked) return;
        cutemod$jumpTracked = false;

        ClientPlayerEntity player = (ClientPlayerEntity) (Object) this;
        if (!player.isSprinting()) return;

        // 原版/模组在 jump() 里实际加上的水平加速
        double actualX = player.getVelocity().x - cutemod$jumpPrevVelX;
        double actualZ = player.getVelocity().z - cutemod$jumpPrevVelZ;

        // 移动包 yaw 对应的冲刺跳加速（与 Grim 的 JumpPower.jumpFromGround 一致）
        float rad = cutemod$jumpPacketYaw * (float) (Math.PI / 180.0);
        double targetX = -MathHelper.sin(rad) * 0.2F;
        double targetZ = MathHelper.cos(rad) * 0.2F;

        double dx = targetX - actualX;
        double dz = targetZ - actualZ;
        if (Math.abs(dx) > 1.0E-7 || Math.abs(dz) > 1.0E-7) {
            player.setVelocity(player.getVelocity().x + dx, player.getVelocity().y, player.getVelocity().z + dz);
        }
    }
}
