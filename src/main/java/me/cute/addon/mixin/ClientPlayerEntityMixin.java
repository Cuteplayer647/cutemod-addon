package me.cute.addon.mixin;

import me.cute.addon.modules.ElytraJump;
import me.cute.addon.modules.NoSlowPlus;
import me.cute.addon.modules.MovementFix;
import me.cute.addon.modules.NoFallPlus;
import me.cute.addon.modules.NoWeb;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.util.math.Vec2f;
import net.minecraft.component.type.UseEffectsComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * NoSlowPlus 的实际生效点。四个注入全部落在 {@link ClientPlayerEntity} 上：
 *
 * <ol>
 *   <li>{@code tickMovement} HEAD：推进"使用物品第几 tick"的计数；</li>
 *   <li>{@code isBlockedFromSprinting} RETURN：使用物品时放行疾跑；</li>
 *   <li>{@code applyMovementSpeedFactors} 里的 {@code getActiveItemSpeedMultiplier()}：
 *       把 {@code use_effects.speed_multiplier} 换成 1.0（无减速）或 0.5（Matrix）；</li>
 *   <li>{@code tickMovement} TAIL：真正调用 {@code setSprinting}，
 *       这样 {@code sendMovementPackets()} 会在同一 tick 里把 START/STOP_SPRINTING 发出去。</li>
 * </ol>
 */
@Mixin(ClientPlayerEntity.class)
public abstract class ClientPlayerEntityMixin {
    /** 玩家 tick 结束、渲染之前还原相机朝向（Meteor 的旋转流程已经结束）。 */
    @Inject(method = "tick", at = @At("TAIL"))
    private void cutemod$restoreRotation(CallbackInfo ci) {
        MovementFix.restoreCameraRotation((ClientPlayerEntity) (Object) this);
    }

    @Inject(method = "tickMovement", at = @At("HEAD"))
    private void cutemod$noSlowTick(CallbackInfo ci) {
        ClientPlayerEntity self = (ClientPlayerEntity) (Object) this;

        // 记录本 tick 的真实相机 yaw（此时 Meteor 还没应用静默旋转）
        MovementFix.captureCameraYaw(self);
        ElytraJump.preTick(self);
    }

    /**
     * 输入采样之后（{@code input.tick()} 之后、{@code super.tickMovement()} 之前）：
     * ElytraJump 要在这时候覆盖 playerInput / movementVector 才能影响本 tick 的移动。
     */
    @Inject(
        method = "tickMovement",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/input/Input;tick()V",
            shift = At.Shift.AFTER
        )
    )
    private void cutemod$elytraJumpAfterInput(CallbackInfo ci) {
        ClientPlayerEntity self = (ClientPlayerEntity) (Object) this;

        // ElytraJump 需要覆盖输入向量（它自己只返回向量，写由这里做）
        Vec2f forced = ElytraJump.afterInput(self);
        if (forced != null) {
            ((InputAccessor) self.input).cutemod$setMovementVector(forced);
        }

        // NoSlowPlus Grim50：复刻 OpenHachimi，把移动输入 ×5（后续再乘 0.2 → 约等于 1.0）
        // NoFallPlus GrimPlus：强制跳跃/前移必须在 input.tick() 之后改，否则会被覆盖
        // GRIM_LATEST 序列期间：水平输入清零（原文把 movementVector 两个分量都置 0）
        if (NoFallPlus.grimLatestZeroInput()) {
            ((InputAccessor) self.input).cutemod$setMovementVector(new Vec2f(0.0F, 0.0F));
        }

        float noFallForward = NoFallPlus.afterInputTick(self);
        if (noFallForward >= 0.0F) {
            ((InputAccessor) self.input).cutemod$setMovementVector(new Vec2f(0.0F, noFallForward));
        }

        float scale = NoSlowPlus.inputScale(self);
        if (scale != 1.0F) {
            Vec2f input = self.input.getMovementInput();
            ((InputAccessor) self.input).cutemod$setMovementVector(new Vec2f(input.x * scale, input.y * scale));
        }

        // 静默转头时的移动方向修复（移植自 OpenHachimi MovementSync）
        Vec2f fixed = MovementFix.correctInput(self);
        if (fixed != null) {
            ((InputAccessor) self.input).cutemod$setMovementVector(fixed);
        }
    }

    @Inject(method = "tickMovement", at = @At("TAIL"))
    private void cutemod$noSlowSprint(CallbackInfo ci) {
        ClientPlayerEntity self = (ClientPlayerEntity) (Object) this;
        NoSlowPlus.enforceSprintState(self);
        // WebFix 优先：在蜘蛛网里强制取消疾跑（放在 NoSlowPlus 之后，覆盖 Matrix 的强制疾跑）
        NoWeb.enforceNoSprint(self);
    }

    /**
     * 对应原文 {@code SendMovementPacketsTailEvent}（PRE 阶段）里的发包：
     * 在移动包发送前，给身上相交的蜘蛛网补发 {@code STOP_DESTROY_BLOCK}。
     */
    @Inject(method = "sendMovementPackets", at = @At("HEAD"))
    private void cutemod$noWebPackets(CallbackInfo ci) {
        ClientPlayerEntity self = (ClientPlayerEntity) (Object) this;
        NoWeb.sendWebPackets();
        NoSlowPlus.beforeMovementPackets(self);
    }

    /** NoFallPlus：需要时拦掉这一 tick 的正常位置包，改发伪造包。 */
    @Inject(method = "sendMovementPackets", at = @At("HEAD"), cancellable = true)
    private void cutemod$noFall(CallbackInfo ci) {
        if (NoFallPlus.onSendMovementPackets((ClientPlayerEntity) (Object) this)) ci.cancel();
    }

    /** 移动包发完之后：Grim95 把换到空槽的物品换回来。 */
    @Inject(method = "sendMovementPackets", at = @At("TAIL"))
    private void cutemod$noSlowAfterMovementPackets(CallbackInfo ci) {
        NoFallPlus.afterMovementPackets((ClientPlayerEntity) (Object) this);
        NoSlowPlus.afterMovementPackets((ClientPlayerEntity) (Object) this);
    }

    @Inject(method = "isBlockedFromSprinting", at = @At("RETURN"), cancellable = true)
    private void cutemod$noSlowAllowSprint(CallbackInfoReturnable<Boolean> cir) {
        if (NoSlowPlus.allowSprinting()) cir.setReturnValue(false);
    }

    @Redirect(
        method = "applyMovementSpeedFactors",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayerEntity;getActiveItemSpeedMultiplier()F"
        )
    )
    private float cutemod$noSlowMultiplier(ClientPlayerEntity self) {
        // 等价于原版 getActiveItemSpeedMultiplier()，只是把结果交给模块改写
        float vanilla = self.getActiveItem()
            .getOrDefault(DataComponentTypes.USE_EFFECTS, UseEffectsComponent.DEFAULT)
            .speedMultiplier();

        return NoSlowPlus.modifySpeedMultiplier(vanilla);
    }
}
