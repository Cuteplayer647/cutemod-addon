package me.cute.addon.modules;

import me.cute.addon.CuteAddon;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.combat.AutoTotem;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.item.BowItem;
import net.minecraft.item.CrossbowItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.PotionItem;
import net.minecraft.item.ShieldItem;
import net.minecraft.item.TridentItem;
import net.minecraft.item.consume.UseAction;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInputC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.network.packet.s2c.play.BossBarS2CPacket;
import net.minecraft.network.packet.s2c.play.ChatMessageS2CPacket;
import net.minecraft.network.packet.s2c.play.ClearTitleS2CPacket;
import net.minecraft.network.packet.s2c.play.EntitiesDestroyS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityDamageS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityEquipmentUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityPositionS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityPositionSyncS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityS2CPacket;
import net.minecraft.network.packet.s2c.play.EntitySetHeadYawS2CPacket;
import net.minecraft.network.packet.s2c.play.HealthUpdateS2CPacket;
import net.minecraft.network.packet.s2c.common.KeepAliveS2CPacket;
import net.minecraft.network.packet.s2c.play.PlaySoundFromEntityS2CPacket;
import net.minecraft.network.packet.s2c.play.PlaySoundS2CPacket;
import net.minecraft.network.packet.s2c.play.ProfilelessChatMessageS2CPacket;
import net.minecraft.network.packet.s2c.play.ScoreboardDisplayS2CPacket;
import net.minecraft.network.packet.s2c.play.ScoreboardObjectiveUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.ScoreboardScoreResetS2CPacket;
import net.minecraft.network.packet.s2c.play.ScoreboardScoreUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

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
 *   <li><b>GrimAlink</b>：弓/食物/药水使用前取消原使用包，改成 SWAP 换手再用另一只手重发使用包，
 *       期间延迟服务端"重要"数据包（参考 Southside NoSlow），结束时补包并再换一次手换回来。</li>
 *   <li><b>Matrix</b>：不复刻原文，保留本项目原有做法（0.5 减速 + 放行疾跑）。</li>
 * </ul>
 */
public class NoSlowPlus extends Module {
    public enum Mode {
        Grim50,
        NCP,
        Grim95,
        Matrix,
        GrimAlink
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgItems = settings.createGroup("Items");

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
        .name("mode")
        .description("Grim50 / NCP / Grim95：移植自 OpenHachimi；Matrix：50% 减速 + 疾跑；GrimAlink：弓/食物/药水（其它物品按 Grim50）。")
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

    // ---------------------------------------------------------------------
    //  GrimAlink 运行时状态
    // ---------------------------------------------------------------------

    /** 正在进行 GrimAlink 流程（已把服务端视角的副手/主手交换）。 */
    private boolean alinkActive;
    /** 正在延迟服务端发来的数据包。netty 线程也会读，必须 volatile。 */
    private volatile boolean alinkDelayActive;
    /** 开始流程时的连接，用来避免把旧连接的延迟包应用到新连接。 */
    private ClientPlayNetworkHandler alinkConnection;
    /** 延迟的服务端数据包，按收到顺序保存。 */
    private final Deque<Packet<?>> alinkQueue = new ArrayDeque<>();
    /** 被临时停用的 Meteor AutoTotem（流程结束后恢复）。 */
    private AutoTotem pausedAutoTotem;
    private boolean pausedAutoTotemChatFeedback;
    /** 是否已经发过开始时的 SWAP（结束时需要再换回来）。 */
    private boolean alinkSwapPending;
    /** 本次使用的 tick 计数 / 上限（参考 Southside：食物/药水 32、弓 35，这里留 1 tick 余量）。 */
    private int alinkTicks;
    private int alinkLimit;
    /** 结束后延迟恢复 AutoTotem 的 tick 数（等换手同步包回来）。 */
    private int alinkResumeTotemTicks;

    public NoSlowPlus() {
        super(CuteAddon.CATEGORY, "no-slow-plus", "使用物品时的减速修改：Grim50 / NCP / Grim95 / Matrix / GrimAlink。");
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
            case GrimAlink -> {
                // 弓/食物/药水走 GrimAlink 流程时全程无减速；其他物品仍按 Grim50 的奇数 tick 规则
                if (module.alinkActive) yield true;
                yield useTime > 1 && useTime % 2 != 0;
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

    /** GrimAlink 的适用范围：弓 / 食物 / 药水（还要满足 Items 分组里对应类别勾选）。 */
    private static boolean isAlinkUse(NoSlowPlus module, ItemStack stack, UseAction action) {
        if (stack.isEmpty()) return false;

        if (module.bow.get() && action == UseAction.BOW && stack.getItem() instanceof BowItem) return true;
        if (module.food.get() && action == UseAction.EAT && stack.get(net.minecraft.component.DataComponentTypes.FOOD) != null) return true;
        if (module.waterBottle.get() && action == UseAction.DRINK && stack.getItem() instanceof PotionItem) return true;

        return false;
    }

    /** 参考 Southside NoSlow：两只手都能“使用”或拿着同一种物品时不做换手。 */
    private static boolean bothHandsUsable(ClientPlayerEntity player) {
        ItemStack main = player.getMainHandStack();
        ItemStack off = player.getOffHandStack();
        if (main.isEmpty() || off.isEmpty()) return false;
        if (ItemStack.areItemsEqual(main, off)) return true;
        return isUsableUseAction(main.getUseAction()) && isUsableUseAction(off.getUseAction());
    }

    private static boolean isUsableUseAction(UseAction action) {
        return action == UseAction.EAT || action == UseAction.DRINK || action == UseAction.BOW || action == UseAction.CROSSBOW;
    }

    /** 客户端本地交换主手槽与副手槽（不发包；服务端那边由 SWAP_ITEM_WITH_OFFHAND 动作包交换）。 */
    private static void mirrorSwapHands(ClientPlayerEntity player) {
        ItemStack main = player.getStackInHand(Hand.MAIN_HAND);
        ItemStack off = player.getStackInHand(Hand.OFF_HAND);
        player.setStackInHand(Hand.MAIN_HAND, off);
        player.setStackInHand(Hand.OFF_HAND, main);
    }

    // ------------------------------------------------------------------
    //  GrimAlink：交换副手 + 延迟服务端数据包（参考 Southside NoSlow）
    // ------------------------------------------------------------------

    /** 由 {@code ClientPlayerEntityMixin} 在 {@code tickMovement} HEAD 调用：计数与收尾。 */
    public static void tickGrimAlink(ClientPlayerEntity player) {
        NoSlowPlus module = instance();
        if (module == null || player == null) return;

        MinecraftClient client = mc();

        // 收尾后等换手同步包回来再恢复 AutoTotem
        if (module.alinkResumeTotemTicks > 0 && --module.alinkResumeTotemTicks == 0) {
            module.resumeAutoTotem();
        }

        if (module.alinkActive
            && (module.alinkConnection == null || client.getNetworkHandler() != module.alinkConnection)) {
            module.finishGrimAlink(false, false);
            return;
        }

        if (!module.isActive() || module.mode.get() != Mode.GrimAlink) {
            if (module.alinkActive) module.finishGrimAlink(true, true);
            return;
        }

        if (!module.alinkActive) return;

        // 松手 / 被打断
        if (!player.isUsingItem()) {
            module.finishGrimAlink(true, true);
            return;
        }

        // 到时间：让客户端松开使用键，然后收尾
        if (++module.alinkTicks >= module.alinkLimit) {
            client.options.useKey.setPressed(false);
            module.finishGrimAlink(true, true);
        }
    }

    /** 发包钩子：拦截“开始使用”包，按 GrimAlink 流程处理。 */
    @EventHandler
    private void onSendPacket(PacketEvent.Send event) {
        if (!isActive() || mode.get() != Mode.GrimAlink || alinkActive) return;
        if (!(event.packet instanceof PlayerInteractItemC2SPacket usePacket)) return;

        MinecraftClient client = mc();
        ClientPlayerEntity player = client.player;
        if (player == null || client.getNetworkHandler() == null) return;

        ItemStack stack = player.getStackInHand(usePacket.getHand());
        UseAction action = stack.getUseAction();
        if (!isAlinkUse(this, stack, action)) return;

        // 只有客户端本地真的成功开始使用（例如满饱食度吃普通食物时 use() 会返回 FAIL、不会进入使用状态）才处理，
        // 否则不能绕过原版的"现在不能吃"检查把食物换到副手强行开吃。
        if (!player.isUsingItem()
            || player.getActiveHand() != usePacket.getHand()
            || !ItemStack.areItemsEqual(player.getActiveItem(), stack)) {
            return;
        }

        alinkActive = true;
        alinkTicks = -1;
        alinkLimit = action == UseAction.BOW ? 35 : 33;
        alinkConnection = client.getNetworkHandler();
        alinkSwapPending = false;

        // 期间暂停 Meteor 的 AutoTotem，防止它把图腾强行换回副手打断流程
        pauseAutoTotem();

        synchronized (alinkQueue) {
            alinkQueue.clear();
            alinkDelayActive = true;
        }

        if (bothHandsUsable(player)) {
            // 参考 Southside：两只手都能用时不做换手，只延迟服务端包 + 不减速
            return;
        }

        // 取消原来的使用包，改成：SWAP 换手 -> 用另一只手重新发“开始使用”包
        event.cancel();
        alinkSwapPending = true;

        event.sendSilently(new PlayerActionC2SPacket(
            PlayerActionC2SPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ORIGIN, Direction.DOWN
        ));

        Hand otherHand = usePacket.getHand() == Hand.MAIN_HAND ? Hand.OFF_HAND : Hand.MAIN_HAND;
        event.sendSilently(new PlayerInteractItemC2SPacket(
            otherHand, usePacket.getSequence(), usePacket.getYaw(), usePacket.getPitch()
        ));

        // 客户端本地也做同样的换手，并在另一只手上继续“使用”（本地看得见切换，且和服务端一致）
        mirrorSwapHands(player);
        player.clearActiveItem();
        player.setCurrentHand(otherHand);
    }

    private void finishGrimAlink(boolean applyDelayed, boolean swapBack) {
        if (!alinkActive && !alinkDelayActive && !alinkSwapPending && pausedAutoTotem == null) return;

        MinecraftClient client = mc();
        boolean sameConnection = alinkConnection != null && client.getNetworkHandler() == alinkConnection;

        alinkActive = false;

        // 1) 按原顺序补上延迟的服务端数据包
        List<Packet<?>> delayed;
        synchronized (alinkQueue) {
            alinkDelayActive = false;
            delayed = new ArrayList<>(alinkQueue);
            alinkQueue.clear();
        }

        if (applyDelayed && sameConnection) {
            ClientPlayNetworkHandler handler = client.getNetworkHandler();
            for (Packet<?> packet : delayed) {
                try {
                    applyPacket(handler, packet);
                } catch (Throwable t) {
                    CuteAddon.LOG.warn("GrimAlink: failed to apply delayed packet {}: {}", packet.getClass().getName(), t.toString());
                }
            }
        }

        // 2) 再换一次手，把物品换回原来的手
        if (swapBack && sameConnection && alinkSwapPending) {
            client.getNetworkHandler().sendPacket(new PlayerActionC2SPacket(
                PlayerActionC2SPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ORIGIN, Direction.DOWN
            ));
        }

        boolean resumeNow = !sameConnection || !applyDelayed;
        alinkSwapPending = false;
        alinkTicks = 0;
        alinkLimit = 0;
        alinkConnection = null;

        if (pausedAutoTotem != null) {
            if (resumeNow) {
                alinkResumeTotemTicks = 0;
                resumeAutoTotem();
            } else {
                alinkResumeTotemTicks = 10;
            }
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void applyPacket(ClientPlayNetworkHandler handler, Packet<?> packet) {
        ((Packet) packet).apply(handler);
    }

    @EventHandler
    private void onReceivePacket(PacketEvent.Receive event) {
        if (!alinkDelayActive || event.packet == null) return;
        if (!isActive() || mode.get() != Mode.GrimAlink) return;
        if (!shouldDelayPacket(event.packet)) return;

        synchronized (alinkQueue) {
            if (!alinkDelayActive) return;
            alinkQueue.addLast(event.packet);
        }

        event.cancel();
    }

    /**
     * 参考 Southside：只延迟“重要”的服务端包（物品栏 / 实体数据 / 位置 / 玩家列表等），
     * 聊天、音效、标题、记分板、实体移动、KeepAlive 等直接放行，避免长时间使用被踢或界面卡住。
     */
    private static boolean shouldDelayPacket(Packet<?> packet) {
        return !(packet instanceof KeepAliveS2CPacket
            || packet instanceof ChatMessageS2CPacket
            || packet instanceof ProfilelessChatMessageS2CPacket
            || packet instanceof BossBarS2CPacket
            || packet instanceof ScoreboardDisplayS2CPacket
            || packet instanceof ScoreboardObjectiveUpdateS2CPacket
            || packet instanceof ScoreboardScoreUpdateS2CPacket
            || packet instanceof ScoreboardScoreResetS2CPacket
            || packet instanceof EntityEquipmentUpdateS2CPacket
            || packet instanceof ClearTitleS2CPacket
            || packet instanceof TitleS2CPacket
            || packet instanceof SubtitleS2CPacket
            || packet instanceof TitleFadeS2CPacket
            || packet instanceof EntitiesDestroyS2CPacket
            || packet instanceof HealthUpdateS2CPacket
            || packet instanceof PlaySoundS2CPacket
            || packet instanceof PlaySoundFromEntityS2CPacket
            || packet instanceof EntitySetHeadYawS2CPacket
            || packet instanceof EntityS2CPacket
            || packet instanceof EntityPositionS2CPacket
            || packet instanceof EntityPositionSyncS2CPacket
            || packet instanceof EntityDamageS2CPacket);
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        if (alinkActive || alinkDelayActive || alinkSwapPending || pausedAutoTotem != null) {
            finishGrimAlink(false, false);
        }
    }

    @Override
    public void onDeactivate() {
        if (alinkActive || alinkDelayActive || alinkSwapPending || pausedAutoTotem != null) {
            finishGrimAlink(true, true);
        }
    }

    private void pauseAutoTotem() {
        if (pausedAutoTotem != null) return;

        AutoTotem totem = Modules.get().get(AutoTotem.class);
        if (totem == null || !totem.isActive()) return;

        pausedAutoTotem = totem;
        pausedAutoTotemChatFeedback = totem.chatFeedback;
        totem.chatFeedback = false;
        totem.disable();
    }

    private void resumeAutoTotem() {
        if (pausedAutoTotem == null) return;

        AutoTotem totem = pausedAutoTotem;
        pausedAutoTotem = null;

        if (!totem.isActive()) totem.enable();
        totem.chatFeedback = pausedAutoTotemChatFeedback;
    }
}
