package me.cute.addon.mixin;

import me.cute.addon.modules.Animations;
import me.cute.addon.modules.Shaders;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemDisplayContext;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import net.minecraft.util.math.RotationAxis;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 第一人称格挡动画。
 *
 * <p>原版里这套姿势在 {@code renderFirstPersonItem} 的
 * {@code case BLOCK} 分支（1.21.4 快照 24w44a 加入，给"非盾牌但 useAction 为 BLOCK"的物品用）：
 * <pre>
 *   matrices.translate(l * -0.14142136F, 0.08F, 0.14142136F);
 *   matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-102.25F));
 *   matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(l * 13.365F));
 *   matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(l * 78.05F));
 * </pre>
 * 但那段代码的前提是玩家 {@code isUsingItem() == true}（也就是真的在"使用"物品），
 * 我们不想改玩家状态（会减速、会发包），所以在方法 HEAD 处直接自己套一遍同样的变换，
 * 然后 cancel 掉原方法，避免和原版的 equip/swing 变换叠加。
 */
@Mixin(HeldItemRenderer.class)
public abstract class HeldItemRendererMixin {
    @Shadow
    public abstract void renderItem(LivingEntity entity, ItemStack stack, ItemDisplayContext renderMode,
                                    MatrixStack matrices, OrderedRenderCommandQueue queue, int light);

    @Inject(method = "renderFirstPersonItem", at = @At("HEAD"), cancellable = true)
    private void cutemod$renderBlockPose(AbstractClientPlayerEntity player,
                                         float tickProgress,
                                         float pitch,
                                         Hand hand,
                                         float swingProgress,
                                         ItemStack item,
                                         float equipProgress,
                                         MatrixStack matrices,
                                         OrderedRenderCommandQueue queue,
                                         int light,
                                         CallbackInfo ci) {
        // 只接管主手；副手照常走原版逻辑
        if (hand != Hand.MAIN_HAND || item.isEmpty()) return;
        if (!Animations.shouldBlock()) return;

        Arm arm = player.getMainArm();
        int dir = arm == Arm.RIGHT ? 1 : -1;

        matrices.push();

        // 原版 applyEquipOffset：BLOCK 的 hasNoOffset() == false，所以先套装备位移
        matrices.translate(dir * 0.56F, -0.52F + equipProgress * -0.6F, -0.72F);

        // 原版 case BLOCK（非盾牌）的姿势
        matrices.translate(dir * -0.14142136F, 0.08F, 0.14142136F);
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-102.25F));
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(dir * 13.365F));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(dir * 78.05F));

        renderItem(
            player,
            item,
            dir > 0 ? ItemDisplayContext.FIRST_PERSON_RIGHT_HAND : ItemDisplayContext.FIRST_PERSON_LEFT_HAND,
            matrices,
            queue,
            light
        );

        matrices.pop();

        ci.cancel();
    }

    /** 纯色 Shaders + Hands 时隐藏正常的第一人称手部，只保留 Shaders 自己的手部效果。 */
    @Inject(
        method = "renderItem(FLnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;Lnet/minecraft/client/network/ClientPlayerEntity;I)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void cutemod$shadersHideFirstPersonItem(
        float tickProgress,
        MatrixStack matrices,
        OrderedRenderCommandQueue queue,
        ClientPlayerEntity player,
        int light,
        CallbackInfo ci
    ) {
        if (Shaders.shouldHideFirstPersonHand()) ci.cancel();
    }
}
