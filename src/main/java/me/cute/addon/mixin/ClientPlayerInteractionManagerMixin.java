package me.cute.addon.mixin;

import me.cute.addon.modules.NoSlowPlus;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.screen.slot.SlotActionType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * NoSlowPlus 的 NCP 分支：原文在 {@code ClickSlotC2SPacket} 发出时做处理
 * （{@code stopUsingItem()} + 补发 sneak / sprint 释放包）。
 * 这里直接挂在 {@code clickSlot} 入口上，效果等价。
 */
@Mixin(ClientPlayerInteractionManager.class)
public abstract class ClientPlayerInteractionManagerMixin {
    @Inject(method = "clickSlot", at = @At("HEAD"))
    private void cutemod$ncpClickSlot(int syncId, int slotId, int button, SlotActionType actionType,
                                      PlayerEntity player, CallbackInfo ci) {
        if (player instanceof net.minecraft.client.network.ClientPlayerEntity clientPlayer) {
            NoSlowPlus.ncpOnClickSlot(clientPlayer);
        }
    }
}
