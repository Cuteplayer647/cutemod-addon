package me.cute.addon.mixin;

import me.cute.addon.modules.Shaders;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderTickCounter;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Shader ESP 的注入点：{@code GameRenderer#renderWorld} 里 {@code WorldRenderer.render(...)}
 * 刚结束、还没切到 HUD 投影矩阵也没渲染手的那一刻。
 *
 * <p>必须在 786 行 {@code profiler.swap("hand")} 之前、788 行
 * {@code setProjectionMatrix(hudProjectionMatrix)} 之前，否则离屏重绘实体用的是错投影。
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Inject(method = "renderWorld", at = @At("HEAD"))
    private void cutemod$shadersWorldHead(CallbackInfo ci) {
        Shaders.onRenderWorldHead();
    }

    @Inject(method = "renderWorld", at = @At("TAIL"))
    private void cutemod$shadersWorldTail(CallbackInfo ci) {
        Shaders.onRenderWorldTail();
    }

    /** 世界实体正式渲染之前（用于纯色模式下隐藏被 ESP 替换的原版实体）。 */
    @Inject(
        method = "renderWorld",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/render/WorldRenderer;render(Lnet/minecraft/client/util/ObjectAllocator;Lnet/minecraft/client/render/RenderTickCounter;ZLnet/minecraft/client/render/Camera;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Lorg/joml/Vector4f;Z)V",
            shift = At.Shift.BEFORE
        )
    )
    private void cutemod$shadersBeforeWorld(RenderTickCounter tickCounter, CallbackInfo ci) {
        Shaders.onWorldEntitiesStart();
    }

    @Inject(
        method = "renderWorld",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/render/WorldRenderer;render(Lnet/minecraft/client/util/ObjectAllocator;Lnet/minecraft/client/render/RenderTickCounter;ZLnet/minecraft/client/render/Camera;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Lorg/joml/Vector4f;Z)V",
            shift = At.Shift.AFTER
        )
    )
    private void cutemod$shadersAfterWorld(RenderTickCounter tickCounter, CallbackInfo ci) {
        Shaders.onRenderWorldEnd(tickCounter.getTickProgress(true));
    }

    /** 第一人称手已经提交到命令队列；在正式绘制前先截一份手部遮罩。 */
    @Inject(method = "renderHand", at = @At("TAIL"))
    private void cutemod$shadersHandTail(float tickProgress, boolean sleeping, Matrix4f positionMatrix, CallbackInfo ci) {
        Shaders.onRenderHandEnd(tickProgress, sleeping, positionMatrix);
    }
}
