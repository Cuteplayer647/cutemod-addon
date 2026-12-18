package me.cute.addon.mixin;

import me.cute.addon.modules.Animations;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.render.entity.model.BipedEntityModel;
import net.minecraft.entity.PlayerLikeEntity;
import net.minecraft.util.Arm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 第三人称格挡动画。
 *
 * <p>1.21.11 的渲染状态架构里，胳膊姿势是在
 * {@code PlayerEntityRenderer#getArmPose(PlayerLikeEntity, Arm)} 里算出来的，
 * 最终变成 {@code PlayerEntityRenderState#rightArmPose/leftArmPose}，
 * 再由 {@code BipedEntityModel#positionBlockingArm} 摆出原版格挡姿势。
 *
 * <p>这里在返回值处拦截：只对<b>本地玩家</b>、且是<b>主手</b>时把姿势改成
 * {@link BipedEntityModel.ArmPose#BLOCK}，其它玩家（服务端根本没收到格挡包）保持原样。
 */
@Mixin(PlayerEntityRenderer.class)
public abstract class PlayerEntityRendererMixin {
    @Inject(
        method = "getArmPose(Lnet/minecraft/entity/PlayerLikeEntity;Lnet/minecraft/util/Arm;)Lnet/minecraft/client/render/entity/model/BipedEntityModel$ArmPose;",
        at = @At("RETURN"),
        cancellable = true
    )
    private static void cutemod$blockArmPose(PlayerLikeEntity player, Arm arm,
                                             CallbackInfoReturnable<BipedEntityModel.ArmPose> cir) {
        if (player != MinecraftClient.getInstance().player) return;
        if (arm != player.getMainArm()) return;
        if (!Animations.shouldBlock()) return;

        cir.setReturnValue(BipedEntityModel.ArmPose.BLOCK);
    }
}
