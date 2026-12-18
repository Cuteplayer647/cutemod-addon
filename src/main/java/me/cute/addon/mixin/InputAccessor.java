package me.cute.addon.mixin;

import net.minecraft.client.input.Input;
import net.minecraft.util.math.Vec2f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * {@code Input#movementVector} 是 protected，ElytraJump 需要在 {@code input.tick()}
 * 之后改掉它（否则只改 {@code playerInput} 不会影响本 tick 的移动向量）。
 */
@Mixin(Input.class)
public interface InputAccessor {
    @Accessor("movementVector")
    void cutemod$setMovementVector(Vec2f movementVector);
}
