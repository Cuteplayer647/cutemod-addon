package me.cute.addon.modules;

import me.cute.addon.CuteAddon;
import me.cute.addon.ModSounds;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.ColorSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.ItemListSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import net.minecraft.client.sound.PositionedSoundInstance;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 物品列表 HUD：把渲染距离内的掉落物列在屏幕右上角。
 *
 * <p>字体使用**原版** {@link TextRenderer}（{@code mc.textRenderer}），通过
 * {@link Render2DEvent#drawContext} 绘制，不使用 Meteor 自带字体。
 *
 * <p>文本分段着色：物品名 / 数量 / 距离各自独立颜色；优先物品的名字有单独颜色并置顶。
 * 排序默认按**文本像素宽度**从长到短，而不是按距离。
 */
public class ItemList extends Module {
    /** 行高：原版字体 9px + 2px 间距。 */
    private static final int LINE_HEIGHT = 11;

    public enum SortMode {
        Length,
        Distance,
        Count
    }

    public enum Align {
        Left,
        Right,
        Center
    }

    /** 聊天提示用的原版 16 色。 */
    public enum ChatColor {
        Black(Formatting.BLACK),
        DarkBlue(Formatting.DARK_BLUE),
        DarkGreen(Formatting.DARK_GREEN),
        DarkAqua(Formatting.DARK_AQUA),
        DarkRed(Formatting.DARK_RED),
        DarkPurple(Formatting.DARK_PURPLE),
        Gold(Formatting.GOLD),
        Gray(Formatting.GRAY),
        DarkGray(Formatting.DARK_GRAY),
        Blue(Formatting.BLUE),
        Green(Formatting.GREEN),
        Aqua(Formatting.AQUA),
        Red(Formatting.RED),
        LightPurple(Formatting.LIGHT_PURPLE),
        Yellow(Formatting.YELLOW),
        White(Formatting.WHITE);

        public final Formatting formatting;

        ChatColor(Formatting formatting) {
            this.formatting = formatting;
        }
    }
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgColors = settings.createGroup("Colors");

    private final Setting<Integer> maxTypes = sgGeneral.add(new IntSetting.Builder()
        .name("max-types")
        .description("最多显示多少种物品。")
        .defaultValue(15)
        .range(1, 50)
        .sliderRange(1, 30)
        .build()
    );

    private final Setting<Boolean> merge = sgGeneral.add(new BoolSetting.Builder()
        .name("merge")
        .description("同种物品合并成一行（显示总数量）。")
        .defaultValue(true)
        .build()
    );

    private final Setting<List<Item>> ignoreItems = sgGeneral.add(new ItemListSetting.Builder()
        .name("ignore-items")
        .description("忽略的物品：不显示在列表中。")
        .defaultValue()
        .build()
    );

    private final Setting<Boolean> showCount = sgGeneral.add(new BoolSetting.Builder()
        .name("show-count")
        .description("显示数量。")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> showDistance = sgGeneral.add(new BoolSetting.Builder()
        .name("show-distance")
        .description("显示最近一组的距离（格）。")
        .defaultValue(false)
        .build()
    );

    private final Setting<SortMode> sortMode = sgGeneral.add(new EnumSetting.Builder<SortMode>()
        .name("sort")
        .description("排序方式：Length = 按文本像素宽度（默认，长的在上）；Distance = 按距离；Count = 按数量。")
        .defaultValue(SortMode.Length)
        .build()
    );

    private final Setting<Boolean> background = sgGeneral.add(new BoolSetting.Builder()
        .name("background")
        .description("绘制半透明背景。")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> shadow = sgGeneral.add(new BoolSetting.Builder()
        .name("shadow")
        .description("文字阴影（原版默认样式）。")
        .defaultValue(true)
        .build()
    );

    private final Setting<Align> alignment = sgGeneral.add(new EnumSetting.Builder<Align>()
        .name("alignment")
        .description("每行文本在列表块内的水平对齐方式：Left 靠左、Right 靠右、Center 居中。")
        .defaultValue(Align.Right)
        .build()
    );

    private final Setting<Integer> offsetX = sgGeneral.add(new IntSetting.Builder()
        .name("offset-x")
        .description("距离屏幕右边的距离。")
        .defaultValue(4)
        .range(0, 1000)
        .sliderRange(0, 1000)
        .build()
    );

    private final Setting<Integer> offsetY = sgGeneral.add(new IntSetting.Builder()
        .name("offset-y")
        .description("距离屏幕顶部的距离。")
        .defaultValue(4)
        .range(0, 500)
        .sliderRange(0, 200)
        .build()
    );

    // ------------------------------------------------------------------ 颜色

    private final Setting<SettingColor> nameColor = sgColors.add(new ColorSetting.Builder()
        .name("name-color")
        .description("物品名称的颜色。")
        .defaultValue(new SettingColor(255, 255, 255, 255))
        .build()
    );

    private final Setting<SettingColor> countColor = sgColors.add(new ColorSetting.Builder()
        .name("count-color")
        .description("数量的颜色。")
        .defaultValue(new SettingColor(170, 170, 170, 255))
        .build()
    );

    private final Setting<SettingColor> distanceColor = sgColors.add(new ColorSetting.Builder()
        .name("distance-color")
        .description("距离的颜色。")
        .defaultValue(new SettingColor(120, 200, 120, 255))
        .build()
    );

    private final Setting<Boolean> tracers = sgGeneral.add(new BoolSetting.Builder()
        .name("tracers")
        .description("对优先显示的物品画一条从准星到物品的连线（颜色沿用 priority-color）。")
        .defaultValue(false)
        .build()
    );

    private final Setting<ChatColor> chatColor = sgGeneral.add(new EnumSetting.Builder<ChatColor>()
        .name("chat-color")
        .description("聊天提示文字的颜色（原版 16 色）。")
        .defaultValue(ChatColor.White)
        .build()
    );

    private final Setting<Boolean> chatSound = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-sound")
        .description("聊天提示时播放自定义提示音。")
        .defaultValue(true)
        .build()
    );

    private final Setting<Double> chatSoundVolume = sgGeneral.add(new DoubleSetting.Builder()
        .name("chat-sound-volume")
        .description("提示音音量（0~1）。")
        .defaultValue(1.0)
        .range(0.0, 1.0)
        .sliderRange(0.0, 1.0)
        .build()
    );

    private final Setting<Boolean> chatNotify = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notify")
        .description("渲染距离内出现优先物品时，在聊天框提示。")
        .defaultValue(false)
        .build()
    );

    private final Setting<List<Item>> priorityItems = sgColors.add(new ItemListSetting.Builder()
        .name("priority-items")
        .description("优先显示的物品：永远置顶，名字用 priority-color。")
        .defaultValue()
        .build()
    );

    private final Setting<SettingColor> priorityColor = sgColors.add(new ColorSetting.Builder()
        .name("priority-color")
        .description("优先显示物品的名称颜色。")
        .defaultValue(new SettingColor(255, 200, 60, 255))
        .build()
    );

    /** 当前缓存的显示行。 */
    private final List<Line> lines = new ArrayList<>();
    /** 优先物品的实体（用于 Tracers 连线）。 */
    private final List<ItemEntity> priorityEntities = new ArrayList<>();
    /** 已提示过的优先物品类型（离开视野后清除，便于下次再提示）。 */
    private final Set<Item> notifiedTypes = new HashSet<>();

    /** 每 5 tick 刷新一次列表。 */
    private int refreshTimer;

    public ItemList() {
        super(CuteAddon.CATEGORY, "item-list", "把渲染距离内的掉落物列在 HUD 上（原版字体）。");
    }

    @Override
    public void onActivate() {
        lines.clear();
        priorityEntities.clear();
        notifiedTypes.clear();
        refreshTimer = 0;
    }

    @Override
    public void onDeactivate() {
        lines.clear();
        priorityEntities.clear();
        notifiedTypes.clear();
    }

    private static final class Line {
        final String name;
        final String count;
        final String distance;
        final boolean priority;

        final int nameWidth;
        final int countWidth;
        final int distanceWidth;

        double dist;
        int itemCount;

        Line(String name, String count, String distance, boolean priority, TextRenderer textRenderer) {
            this.name = name;
            this.count = count;
            this.distance = distance;
            this.priority = priority;

            this.nameWidth = textRenderer.getWidth(name);
            this.countWidth = textRenderer.getWidth(count);
            this.distanceWidth = textRenderer.getWidth(distance);
        }

        int totalWidth() {
            return nameWidth + countWidth + distanceWidth;
        }
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null || mc.textRenderer == null) {
            lines.clear();
            return;
        }

        if (++refreshTimer < 5) return;
        refreshTimer = 0;


        double maxDistance = mc.options.getClampedViewDistance() * 16.0;
        List<ItemEntity> found = new ArrayList<>();

        for (Entity entity : mc.world.getEntities()) {
            if (!(entity instanceof ItemEntity item)) continue;
            if (!item.isAlive()) continue;

            if (Math.sqrt(item.squaredDistanceTo(mc.player)) > maxDistance) continue;

            found.add(item);
        }

        // 收集优先物品实体（Tracers 用）
        priorityEntities.clear();
        if (tracers.get() && !priorityItems.get().isEmpty()) {
            for (ItemEntity item : found) {
                ItemStack stack = item.getStack();
                if (!stack.isEmpty() && priorityItems.get().contains(stack.getItem())) {
                    priorityEntities.add(item);
                }
            }
        }

        // 聊天提示：渲染距离内出现优先物品
        if (chatNotify.get()) {
            Set<Item> inView = new HashSet<>();

            for (ItemEntity item : found) {
                ItemStack stack = item.getStack();
                if (stack.isEmpty() || !priorityItems.get().contains(stack.getItem())) continue;

                inView.add(stack.getItem());
            }

            for (Item type : inView) {
                if (notifiedTypes.add(type)) {
                    Formatting color = chatColor.get().formatting;
                    String itemName = new ItemStack(type).getName().getString();

                    // 两端各一个 "§k 111"（obfuscated，实时打乱字符），中间正文保持正常显示。
                    // 注意：不能把 OBFUSCATED 设在父 Text 上——子 Text 会继承父级样式，
                    // 导致整行都被打乱。这里用空的父 Text，三段各自带样式。
                    var message = Text.empty()
                        .append(Text.literal("111").formatted(Formatting.OBFUSCATED, Formatting.BOLD, color))
                        .append(Text.literal("捡东西啦！发现：" + itemName + "！").formatted(Formatting.BOLD, color))
                        .append(Text.literal("111").formatted(Formatting.OBFUSCATED, Formatting.BOLD, color));

                    mc.inGameHud.getChatHud().addMessage(message);

                    if (chatSound.get()) {
                        mc.getSoundManager().play(PositionedSoundInstance.master(
                            ModSounds.ITEMLIST_PICKUP, 1.0F, chatSoundVolume.get().floatValue()
                        ));
                    }
                }
            }

            notifiedTypes.retainAll(inView);
        } else {
            notifiedTypes.clear();
        }

        List<Line> result = new ArrayList<>();
        TextRenderer textRenderer = mc.textRenderer;

        if (merge.get()) {
            Map<Item, Integer> counts = new LinkedHashMap<>();
            Map<Item, Double> nearest = new LinkedHashMap<>();

            for (ItemEntity item : found) {
                ItemStack stack = item.getStack();
                if (stack.isEmpty()) continue;

                Item type = stack.getItem();
                counts.merge(type, stack.getCount(), Integer::sum);
                nearest.merge(type, Math.sqrt(item.squaredDistanceTo(mc.player)), Math::min);
            }

            for (Map.Entry<Item, Integer> entry : counts.entrySet()) {
                Item type = entry.getKey();
                if (ignoreItems.get().contains(type)) continue;
                int count = entry.getValue();
                double dist = nearest.getOrDefault(type, 0.0);

                result.add(buildLine(type, count, dist, textRenderer));
            }
        } else {
            for (ItemEntity item : found) {
                ItemStack stack = item.getStack();
                if (stack.isEmpty()) continue;
                if (ignoreItems.get().contains(stack.getItem())) continue;

                result.add(buildLine(stack.getItem(), stack.getCount(),
                    Math.sqrt(item.squaredDistanceTo(mc.player)), textRenderer));
            }
        }

        // 优先物品置顶；组内按设定方式排序
        Comparator<Line> comparator = switch (sortMode.get()) {
            case Distance -> Comparator.comparingDouble(l -> l.dist);
            case Count -> Comparator.comparingInt((Line l) -> -l.itemCount);
            case Length -> Comparator.comparingInt((Line l) -> -l.totalWidth());
        };

        result.sort(Comparator.comparing((Line l) -> !l.priority).thenComparing(comparator));

        lines.clear();
        for (Line line : result) {
            if (lines.size() >= maxTypes.get()) break;
            lines.add(line);
        }
    }


    private Line buildLine(Item type, int count, double dist, TextRenderer textRenderer) {
        String name = new ItemStack(type).getName().getString();

        String countText = showCount.get() ? " x" + count : "";
        String distanceText = showDistance.get() ? " (" + String.format("%.1f", dist) + "m)" : "";

        boolean priority = priorityItems.get().contains(type);

        Line line = new Line(name, countText, distanceText, priority, textRenderer);
        line.dist = dist;
        line.itemCount = count;

        return line;
    }

    /** Tracers：从准星方向连一条线到优先物品。 */
    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (!tracers.get() || priorityEntities.isEmpty() || mc.player == null || mc.gameRenderer == null) return;

        var camera = mc.gameRenderer.getCamera();
        Vec3d eye = camera.getCameraPos();

        // 从视线方向稍微往前一点起画，避免被近裁剪面切掉
        Vec3d direction = Vec3d.fromPolar(camera.getPitch(), camera.getYaw());
        Vec3d start = eye.add(direction.multiply(0.5));

        var color = priorityColor.get();

        for (ItemEntity item : priorityEntities) {
            if (!item.isAlive()) continue;

            Vec3d end = item.getEntityPos().add(0.0, item.getHeight() * 0.5, 0.0);
            event.renderer.line(start.x, start.y, start.z, end.x, end.y, end.z, color);
        }
    }

    @EventHandler
    private void onRender2D(Render2DEvent event) {
        // 和原版 HUD 一样，按 F1 隐藏 HUD 时不显示
        if (mc.options.hudHidden) return;
        if (lines.isEmpty() || mc.textRenderer == null) return;

        TextRenderer textRenderer = mc.textRenderer;

        int width = 0;
        for (Line line : lines) {
            width = Math.max(width, line.totalWidth());
        }

        // 列表块本身固定在右侧；alignment 控制每行文本在块内的对齐方式
        int blockRight = event.screenWidth - offsetX.get();
        // 屏幕内钳制：偏移再大也不会把列表推到屏幕外
        blockRight = Math.max(width + 2, Math.min(blockRight, event.screenWidth - 2));
        int blockLeft = blockRight - width;

        int listHeight = lines.size() * LINE_HEIGHT;
        int top = Math.max(2, Math.min(offsetY.get(), Math.max(2, event.screenHeight - listHeight)));
        int bottom = top + listHeight;

        if (background.get()) {
            event.drawContext.fill(blockLeft - 2, top - 2, blockRight + 2, bottom, 0x66000000);
        }

        int nameArgb = nameColor.get().getPacked();
        int priorityArgb = priorityColor.get().getPacked();
        int countArgb = countColor.get().getPacked();
        int distanceArgb = distanceColor.get().getPacked();
        boolean hasShadow = shadow.get();

        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            int y = top + i * LINE_HEIGHT;
            int x = switch (alignment.get()) {
                case Left -> blockLeft;
                case Right -> blockRight - line.totalWidth();
                case Center -> blockLeft + (width - line.totalWidth()) / 2;
            };

            event.drawContext.drawText(textRenderer, line.name, x, y, line.priority ? priorityArgb : nameArgb, hasShadow);
            x += line.nameWidth;

            if (!line.count.isEmpty()) {
                event.drawContext.drawText(textRenderer, line.count, x, y, countArgb, hasShadow);
                x += line.countWidth;
            }

            if (!line.distance.isEmpty()) {
                event.drawContext.drawText(textRenderer, line.distance, x, y, distanceArgb, hasShadow);
            }
        }
    }
}
