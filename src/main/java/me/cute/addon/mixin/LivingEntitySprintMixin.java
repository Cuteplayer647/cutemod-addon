package me.cute.addon.mixin;

import me.cute.addon.modules.NoWeb;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;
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
    @Inject(method = "setSprinting", at = @At("HEAD"), cancellable = true)
    private void cutemod$noWebForceNoSprint(boolean sprinting, CallbackInfo ci) {
        if (!sprinting) return;
        if ((Object) this != MinecraftClient.getInstance().player) return;

        if (NoWeb.webFixActive()) ci.cancel();
    }
}
