package me.cute.addon.mixin;

import me.cute.addon.modules.Shaders;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.render.entity.EntityRenderManager;
import net.minecraft.client.render.entity.state.EntityRenderState;
import net.minecraft.client.render.state.CameraRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 纯色模式下，隐藏被 Shaders 离屏重绘替换掉的原版实体渲染。
 *
 * <p>在 {@code getAndUpdateRenderState} 返回时按实体筛选并给状态打标记，
 * 随后在世界渲染阶段取消这些状态的 {@code render}。我们自己的离屏重绘不处于
 * “世界实体阶段”，因此不会被打断。
 */
@Mixin(EntityRenderManager.class)
public abstract class EntityRenderManagerMixin {
    @Inject(method = "getAndUpdateRenderState", at = @At("RETURN"))
    private void cutemod$shadersMarkHidden(Entity entity, float tickProgress, CallbackInfoReturnable<EntityRenderState> cir) {
        if (!Shaders.isWorldEntitiesPhase()) return;
        if (Shaders.shouldHideNormalEntity(entity)) Shaders.markHiddenState(cir.getReturnValue());
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void cutemod$shadersHideNormal(
        EntityRenderState state,
        CameraRenderState cameraState,
        double offsetX,
        double offsetY,
        double offsetZ,
        MatrixStack matrices,
        OrderedRenderCommandQueue queue,
        CallbackInfo ci
    ) {
        if (Shaders.shouldCancelNormalRender(state)) ci.cancel();
    }
}
