package me.cute.addon.modules;

import me.cute.addon.CuteAddon;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.BowItem;
import net.minecraft.item.CrossbowItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.PotionItem;
import net.minecraft.item.ShieldItem;
import net.minecraft.item.TridentItem;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInputC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.PlayerInput;

/**
 * 使用物品时的减速修改，全部逻辑移植自 OpenHachimi {@code module/movement/NoSlow.java}。
 *
 * <p>三个绕过模式共用同一套「输入 ×5」机制：原版 {@code applyMovementSpeedFactors} 会乘
 * {@code use_effects.speed_multiplier}（默认 0.2），{@code 5 × 0.2 = 1.0}，再被
 * {@code applyDirectionalMovementSpeedFactors} clamp 到 ≤1 —— 正好抵消减速。
 * 所有模式都**不碰疾跑**（保持原版"使用物品时不能疾跑"），否则会撞 Grim 的 sprint-while-using 检查。
 *
 * <ul>
 *   <li><b>Grim50</b>：`getItemUseTime() > 1 && % 2 != 0` 的 tick 放大输入；</li>
 *   <li><b>NCP</b>：使用中一直放大输入；另外在点击物品栏时停用物品、补发 sneak/sprint 释放包，
 *       并在位置包发送前重发选中槽位（原文 {@code onSendImmediately} 的 NCP 分支）；</li>
 *   <li><b>Grim95</b>：使用中一直放大输入，但在"偶数 tick"用 {@code SWAP} 把手中物品换到空槽、
 *       移动包发完再换回来（原文 {@code onSendMovementPacketsTail3}），并带一堆前置条件。</li>
 *   <li><b>Matrix</b>：不复刻原文，保留本项目原有做法（0.5 减速 + 放行疾跑）。</li>
 * </ul>
 */
public class NoSlowPlus extends Module {
    public enum Mode {
        Grim50,
        NCP,
        Grim95,
        Matrix
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgItems = settings.createGroup("Items");

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
        .name("mode")
        .description("Grim50 / NCP / Grim95：移植自 OpenHachimi；Matrix：50% 减速 + 疾跑。")
        .defaultValue(Mode.Grim50)
        .build()
    );

    // ---------------------------------------------------------------------
    //  触发物品（只有勾选的才生效）
    // ---------------------------------------------------------------------

    private final Setting<Boolean> shield = sgItems.add(new BoolSetting.Builder()
        .name("shield")
        .description("使用盾牌格挡时触发。")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> food = sgItems.add(new BoolSetting.Builder()
        .name("food")
        .description("进食任何食物时触发（金苹果、牛排、面包……图标用金苹果表示）。")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> bow = sgItems.add(new BoolSetting.Builder()
        .name("bow")
        .description("拉弓时触发。")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> crossbow = sgItems.add(new BoolSetting.Builder()
        .name("crossbow")
        .description("给弩上弦时触发。")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> waterBottle = sgItems.add(new BoolSetting.Builder()
        .name("water-bottle")
        .description("喝水瓶 / 药水时触发。")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> trident = sgItems.add(new BoolSetting.Builder()
        .name("trident")
        .description("蓄力投掷三叉戟时触发。")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> spear = sgItems.add(new BoolSetting.Builder()
        .name("spear")
        .description("使用任何材质的矛时触发（木/石/铜/铁/金/钻石/下钻）。")
        .defaultValue(true)
        .build()
    );

    /** Grim95 每 tick 换物品时暂存的目标槽位（-1 = 没有待换回的）。 */
    private int grim95Slot = -1;

    public NoSlowPlus() {
        super(CuteAddon.CATEGORY, "no-slow-plus", "使用物品时的减速修改：Grim50 / NCP / Grim95 / Matrix。");
    }

    private static NoSlowPlus instance() {
        return Modules.get().get(NoSlowPlus.class);
    }

    private static MinecraftClient mc() {
        return MinecraftClient.getInstance();
    }

    private static ClientPlayerEntity player() {
        return mc().player;
    }

    // ------------------------------------------------------------------
    //  Grim50 / NCP / Grim95 共用：判定 + 输入放大
    // ------------------------------------------------------------------

    /** 原文 {@code Vx()} 的本项目版本（Matrix 不走这里）。 */
    private static boolean itemBypassActive(NoSlowPlus module, ClientPlayerEntity player) {
        if (module == null || !module.isActive()) return false;
        if (player == null || player.isRiding() || !player.isUsingItem()) return false;
        if (!matchesActiveItem(module, player)) return false;

        int useTime = player.getItemUseTime();

        return switch (module.mode.get()) {
            case Grim50 -> useTime > 1 && useTime % 2 != 0;
            case NCP -> true;
            case Grim95 -> {
                if (player.isGliding()) yield false;
                if (useTime < 2) yield false;
                // 有界面打开时不行（原文比较 playerScreenHandler / currentScreenHandler 的 syncId）
                if (player.playerScreenHandler.syncId != player.currentScreenHandler.syncId) yield false;
                // 必须能找到一个空槽来做交换
                if (findEmptySlot(player) == -1) yield false;
                // 副手使用时只在奇数 tick 生效
                if (player.getActiveHand() == Hand.OFF_HAND && (useTime <= 1 || useTime % 2 == 0)) yield false;
                yield true;
            }
            default -> false;
        };
    }

    /**
     * 本 tick 要把移动输入放大多少倍（1.0 = 不处理）。
     *
     * <p>对应原文 {@code onTickMovementPost} 里的 {@code ×5}。
     */
    public static float inputScale(ClientPlayerEntity player) {
        NoSlowPlus module = instance();
        if (module == null || !module.isActive() || module.mode.get() == Mode.Matrix) return 1.0F;
        return itemBypassActive(module, player) ? 5.0F : 1.0F;
    }

    /** 原文 {@code Vz()}：在玩家背包界面里找一个空槽（跳过 0-4 装甲/副手、跳过合成格 1-4 之外）。 */
    public static int findEmptySlot(ClientPlayerEntity player) {
        for (Slot slot : player.playerScreenHandler.slots) {
            if ((slot.id > 0 && slot.id < 5 || slot.id > 8) && slot.getStack().isEmpty()) return slot.id;
        }
        return -1;
    }

    /** 原文 {@code onSendMovementPacketsTail3} 的 PRE 阶段条件：这一 tick 要不要换物品。 */
    private static boolean grim95NeedsSwap(NoSlowPlus module, ClientPlayerEntity player) {
        if (module.mode.get() != Mode.Grim95) return false;
        if (!itemBypassActive(module, player)) return false;
        if (player.getActiveHand() == Hand.OFF_HAND) return false;

        int useTime = player.getItemUseTime();
        return useTime >= 2 && (useTime <= 1 || useTime % 2 == 0);
    }

    // ------------------------------------------------------------------
    //  发包时机（由 ClientPlayerEntityMixin / ClientPlayerInteractionManagerMixin 调）
    // ------------------------------------------------------------------

    /** {@code sendMovementPackets()} 之前（原文里的 PRE 阶段）。 */
    public static void beforeMovementPackets(ClientPlayerEntity player) {
        NoSlowPlus module = instance();
        if (module == null || !module.isActive() || player == null) return;

        // NCP：位置包发送前重发一次选中槽位（原文 onSendImmediately 的 NCP 分支）
        if (module.mode.get() == Mode.NCP && itemBypassActive(module, player) && mc().getNetworkHandler() != null) {
            int selected = player.getInventory().getSelectedSlot();
            mc().getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(selected));
        }

        // Grim95：把手中物品换到空槽
        if (grim95NeedsSwap(module, player)) {
            int slot = findEmptySlot(player);
            if (slot != -1) {
                module.grim95Slot = slot;
                clickSwap(player, slot);
            }
        }
    }

    /** {@code sendMovementPackets()} 之后（原文里的 POST 阶段）。 */
    public static void afterMovementPackets(ClientPlayerEntity player) {
        NoSlowPlus module = instance();
        if (module == null || player == null) return;

        if (module.grim95Slot != -1) {
            clickSwap(player, module.grim95Slot);
            module.grim95Slot = -1;
        }
    }

    /** 原文 NCP 分支：点击物品栏时停用物品、并补发 sneak / sprint 的释放包。 */
    public static void ncpOnClickSlot(ClientPlayerEntity player) {
        NoSlowPlus module = instance();
        if (module == null || !module.isActive() || module.mode.get() != Mode.NCP) return;
        if (!itemBypassActive(module, player)) return;

        if (player.isUsingItem()) player.stopUsingItem();

        if (mc().getNetworkHandler() != null) {
            PlayerInput base = player.input.playerInput;

            if (base.sneak()) {
                mc().getNetworkHandler().sendPacket(new PlayerInputC2SPacket(new PlayerInput(
                    base.forward(), base.backward(), base.left(), base.right(), base.jump(), false, base.sprint()
                )));
            }

            if (player.isSprinting()) {
                mc().getNetworkHandler().sendPacket(new ClientCommandC2SPacket(player, ClientCommandC2SPacket.Mode.STOP_SPRINTING));
            }
        }
    }

    private static void clickSwap(ClientPlayerEntity player, int slot) {
        MinecraftClient client = mc();
        if (client.interactionManager == null) return;

        client.interactionManager.clickSlot(
            player.playerScreenHandler.syncId,
            slot,
            player.getInventory().getSelectedSlot(),
            SlotActionType.SWAP,
            player
        );
    }

    // ------------------------------------------------------------------
    //  Matrix（保持本项目原有实现）
    // ------------------------------------------------------------------

    private static boolean matrixActive(NoSlowPlus module) {
        if (module == null || !module.isActive() || module.mode.get() != Mode.Matrix) return false;

        ClientPlayerEntity player = player();
        if (player == null || !player.isUsingItem()) return false;

        return matchesActiveItem(module, player);
    }

    public static boolean allowSprinting() {
        // WebFix 优先：蜘蛛网里不放行疾跑
        if (NoWeb.webFixActive()) return false;
        return matrixActive(instance());
    }

    public static float modifySpeedMultiplier(float vanilla) {
        return matrixActive(instance()) ? 0.5F : vanilla;
    }

    public static void enforceSprintState(ClientPlayerEntity player) {
        if (!matrixActive(instance())) return;
        // WebFix 优先级更高：蜘蛛网里不强制疾跑
        if (NoWeb.webFixActive()) return;
        if (player == null || !player.isUsingItem()) return;

        if (player.input.hasForwardMovement()) player.setSprinting(true);
    }

    /** 正在使用的物品是否属于勾选的类别。 */
    private static boolean matchesActiveItem(NoSlowPlus module, ClientPlayerEntity player) {
        ItemStack active = player.getActiveItem();
        if (active.isEmpty()) return false;

        if (module.shield.get() && active.getItem() instanceof ShieldItem) return true;

        // 任何带 food 组件的物品（金苹果、牛排、面包……）
        if (module.food.get() && active.get(net.minecraft.component.DataComponentTypes.FOOD) != null) return true;

        if (module.bow.get() && active.getItem() instanceof BowItem) return true;
        if (module.crossbow.get() && active.getItem() instanceof CrossbowItem) return true;

        // 喝的全部算（水瓶、各种药水）
        if (module.waterBottle.get() && active.getItem() instanceof PotionItem) return true;

        if (module.trident.get() && active.getItem() instanceof TridentItem) return true;

        // 任何材质的矛
        if (module.spear.get() && active.isIn(ItemTags.SPEARS)) return true;

        return false;
    }
}
