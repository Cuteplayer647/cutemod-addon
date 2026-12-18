package me.cute.addon.mixin;

import me.cute.addon.modules.Shaders;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderTickCounter;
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
}
