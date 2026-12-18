package me.cute.addon.mixin;

import me.cute.addon.modules.NoWeb;
import net.minecraft.block.BlockState;
import net.minecraft.block.CobwebBlock;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 蜘蛛网不减速的生效点，对应原文 {@code EntityMixin2#hookSlowMovement}：
 *
 * <pre>
 * @Inject(method = "slowMovement", at = @At("HEAD"), cancellable = true)
 * private void hookSlowMovement(BlockState state, Vec3d vec, CallbackInfo ci) {
 *     if (this == mc.player) { ... 取消并 movementMultiplier = vec.multiply(f); }
 * }
 * </pre>
 *
 * <p>原文还会把 {@code fallDistance} 归零，这里保持一致。
 */
@Mixin(Entity.class)
public abstract class EntitySlowMovementMixin {
    @Shadow
    protected Vec3d movementMultiplier;

    @Shadow
    public double fallDistance;

    @Inject(method = "slowMovement", at = @At("HEAD"), cancellable = true)
    private void cutemod$noWeb(BlockState state, Vec3d multiplier, CallbackInfo ci) {
        if (!((Object) this instanceof ClientPlayerEntity)) return;
        if (!(state.getBlock() instanceof CobwebBlock)) return;

        Vec3d modified = NoWeb.modifiedMultiplier(multiplier);
        if (modified == null) return;

        ci.cancel();

        this.fallDistance = 0.0;
        this.movementMultiplier = modified;
    }
}
