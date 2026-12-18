package me.cute.addon.modules;

import me.cute.addon.CuteAddon;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.tag.ItemTags;

/**
 * 纯客户端格挡动画。
 *
 * <p>手持剑按住右键时，借用原版（1.21.4 快照 24w44a 加入的）{@code BLOCK} 使用动画：
 * <ul>
 *   <li>第一人称：手和剑摆出格挡姿势</li>
 *   <li>第三人称：胳膊摆出格挡姿势（{@code ArmPose.BLOCK}）</li>
 * </ul>
 *
 * <p>和原版格挡的区别：
 * <ul>
 *   <li>不调用 {@code PlayerEntity.setCurrentHand}，所以 {@code isUsingItem()} 保持 false —— 没有减速、不能被打断；</li>
 *   <li>不发送任何 {@code PlayerInteractItemC2SPacket}，服务器完全不知道你在"格挡"；</li>
 *   <li>没有伤害减免，纯粹是视觉效果。</li>
 * </ul>
 *
 * <p>实际渲染由 {@code HeldItemRendererMixin} 和 {@code BipedEntityModelMixin} 完成，
 * 它们都只调用 {@link #shouldBlock()} 判断当前该不该摆姿势。
 */
public class Animations extends Module {
    private static final MinecraftClient mc = MinecraftClient.getInstance();

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Boolean> swordsOnly = sgGeneral.add(new BoolSetting.Builder()
        .name("swords-only")
        .description("只在手持剑时播放格挡动画。关掉后任何物品按住右键都会触发。")
        .defaultValue(true)
        .build()
    );

    public Animations() {
        super(CuteAddon.CATEGORY, "animations", "客户端格挡动画：手持剑按住右键摆出原版格挡姿势，不减速、不发包。");
    }

    /**
     * 供 Mixin 调用：当前这一刻是否应该渲染格挡动画。
     *
     * <p>每次渲染都会重新判断（不缓存），这样按键和物品切换能立刻反映到画面上。
     */
    public static boolean shouldBlock() {
        Animations module = Modules.get().get(Animations.class);
        if (module == null || !module.isActive()) return false;

        if (mc.player == null || mc.currentScreen != null) return false;

        // 玩家已经在用别的东西（吃东西、拉弓、举盾）时不要抢，交给原版逻辑
        if (mc.player.isUsingItem()) return false;

        // 按住右键
        if (!mc.options.useKey.isPressed()) return false;

        // 1.21.11 已经没有 SwordItem 类了，剑统一用 #minecraft:swords 标签识别（mod 剑只要加了标签也能用）
        return !module.swordsOnly.get() || mc.player.getMainHandStack().isIn(ItemTags.SWORDS);
    }
}
