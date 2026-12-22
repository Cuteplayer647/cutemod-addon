package me.cute.addon.modules;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTextureView;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import me.cute.addon.CuteAddon;
import me.cute.addon.mixin.GameRendererAccessor;
import me.cute.addon.render.EntityMaskRenderer;
import me.cute.addon.render.FramebufferFramebuffer3;
import me.cute.addon.render.OffscreenCopy;
import me.cute.addon.satin.ManagedShaderEffect;
import me.cute.addon.satin.PostEffect;
import me.cute.addon.satin.ShaderEffectManager;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.ColorSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.IVisible;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.block.entity.EnderChestBlockEntity;
import net.minecraft.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.block.entity.BlockEntityRenderManager;
import net.minecraft.client.render.block.entity.state.BlockEntityRenderState;
import net.minecraft.client.render.command.OrderedRenderCommandQueueImpl;
import net.minecraft.client.render.entity.EntityRenderManager;
import net.minecraft.client.render.entity.state.EntityRenderState;
import net.minecraft.client.render.state.CameraRenderState;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.entity.mob.AmbientEntity;
import net.minecraft.entity.mob.EndermanEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.mob.ZombifiedPiglinEntity;
import net.minecraft.entity.passive.BeeEntity;
import net.minecraft.entity.passive.IronGolemEntity;
import net.minecraft.entity.passive.PassiveEntity;
import net.minecraft.entity.passive.SquidEntity;
import net.minecraft.entity.passive.WolfEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.entity.projectile.thrown.ExperienceBottleEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/**
 * 实体着色器 ESP，移植自 OpenHachimi 的 Shaders 模块。
 *
 * <p>把选中的实体 / 方块实体离屏重绘成遮罩，再跑 {@code outline} 后处理
 * （描边、发光、渐变/彩虹/点阵/图片填充），最后合成回主画面。支持：
 * <ul>
 *   <li>{@code texture} 开关：保留原版实体贴图，或隐藏原版实体只看纯色剪影；类别颜色/描边始终叠加；</li>
 *   <li>描边模式 Custom / Bloom / Default / Off 与发光、内发光；</li>
 *   <li>填充模式 DEFAULT / GRADIENT / MARBLE / RAINBOW、点阵、图片混合；</li>
 *   <li>第一人称手部着色器叠加；</li>
 *   <li>玩家（自己/好友/其他）、怪物、动物、掉落物、末影水晶、投掷物、箱子类方块实体。</li>
 * </ul>
 */
public class Shaders extends Module {
    private static final String SHADER_IMAGE_TEXTURE = "dynamic/shader_image";

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgTargets = settings.createGroup("Targets");

    private final Setting<Double> renderDistance = sgGeneral.add(new DoubleSetting.Builder()
        .name("render-distance")
        .description("着色器渲染距离（格）。0 = 关闭实体/方块实体渲染。")
        .defaultValue(50.0)
        .range(0.0, 200.0)
        .sliderRange(0.0, 200.0)
        .build()
    );

    final Setting<Boolean> texture = sgGeneral.add(new BoolSetting.Builder()
        .name("texture")
        .description("保留实体原版贴图；关闭后隐藏原版实体。着色器颜色在两种模式下都会显示。")
        .defaultValue(true)
        .build()
    );

    final Setting<ShadersOutlineMode> outline = sgGeneral.add(new EnumSetting.Builder<ShadersOutlineMode>()
        .name("outline")
        .description("描边模式（Custom / Bloom / Default / Off）。")
        .defaultValue(ShadersOutlineMode.Default)
        .build()
    );

    private final Setting<ShadersFillMode> fill = sgGeneral.add(new EnumSetting.Builder<ShadersFillMode>()
        .name("fill")
        .description("填充模式（DEFAULT / GRADIENT / MARBLE / RAINBOW）。")
        .defaultValue(ShadersFillMode.DEFAULT)
        .build()
    );

    private final Setting<Boolean> syncColor = sgGeneral.add(new BoolSetting.Builder()
        .name("sync-color")
        .description("描边使用填充颜色；关闭时使用描边自身的颜色。")
        .defaultValue(true)
        .visible(() -> outline.get() != ShadersOutlineMode.Off)
        .build()
    );

    final Setting<Double> width = sgGeneral.add(new DoubleSetting.Builder()
        .name("width")
        .description("自定义描边宽度。")
        .defaultValue(1.5)
        .range(0.1, 10.0)
        .sliderRange(0.1, 10.0)
        .visible(() -> outline.get() == ShadersOutlineMode.Custom)
        .build()
    );

    final Setting<Boolean> fastOutline = sgGeneral.add(new BoolSetting.Builder()
        .name("fast-outline")
        .description("快速描边（径向采样，而不是逐像素方框扫描）。")
        .defaultValue(false)
        .visible(() -> outline.get() == ShadersOutlineMode.Custom)
        .build()
    );

    final Setting<Integer> quality = sgGeneral.add(new IntSetting.Builder()
        .name("quality")
        .description("快速描边的采样数。")
        .defaultValue(10)
        .range(2, 32)
        .sliderRange(2, 32)
        .visible(() -> outline.get() == ShadersOutlineMode.Custom && fastOutline.get())
        .build()
    );

    final Setting<Integer> steps = sgGeneral.add(new IntSetting.Builder()
        .name("steps")
        .description("快速描边的步数。")
        .defaultValue(4)
        .range(2, 32)
        .sliderRange(2, 32)
        .visible(() -> outline.get() == ShadersOutlineMode.Custom && fastOutline.get())
        .build()
    );

    final Setting<Boolean> glow = sgGeneral.add(new BoolSetting.Builder()
        .name("glow")
        .description("发光描边。")
        .defaultValue(false)
        .visible(() -> outline.get() == ShadersOutlineMode.Custom)
        .build()
    );

    final Setting<Boolean> inner = sgGeneral.add(new BoolSetting.Builder()
        .name("inner")
        .description("内发光。")
        .defaultValue(false)
        .visible(() -> outline.get() == ShadersOutlineMode.Custom && glow.get())
        .build()
    );

    final Setting<Double> glowFactor = sgGeneral.add(new DoubleSetting.Builder()
        .name("glow-factor")
        .description("发光半径系数。")
        .defaultValue(1.0)
        .range(0.1, 3.0)
        .sliderRange(0.1, 3.0)
        .visible(() -> outline.get() == ShadersOutlineMode.Custom && glow.get())
        .build()
    );

    private final Setting<Double> speed = sgGeneral.add(new DoubleSetting.Builder()
        .name("speed")
        .description("渐变 / 彩虹动画速度。")
        .defaultValue(1.5)
        .range(0.01, 10.0)
        .sliderRange(0.01, 10.0)
        .build()
    );

    private final Setting<Boolean> dots = sgGeneral.add(new BoolSetting.Builder()
        .name("dots")
        .description("点阵填充。")
        .defaultValue(false)
        .build()
    );

    private final Setting<Integer> dotRadius = sgGeneral.add(new IntSetting.Builder()
        .name("dot-radius")
        .description("点阵间距。")
        .defaultValue(8)
        .range(5, 16)
        .sliderRange(5, 16)
        .visible(dots::get)
        .build()
    );

    private final Setting<SettingColor> fillColor = sgGeneral.add(new ColorSetting.Builder()
        .name("fill-color")
        .description("渐变的第二个颜色（GRADIENT）。")
        .defaultValue(new SettingColor(255, 255, 255, 255))
        .visible(() -> fill.get() == ShadersFillMode.GRADIENT)
        .build()
    );

    private final Setting<Double> factor = sgGeneral.add(new DoubleSetting.Builder()
        .name("factor")
        .description("渐变 / 彩虹的缩放系数。")
        .defaultValue(1.0)
        .range(0.1, 2.0)
        .sliderRange(0.1, 2.0)
        .visible(() -> fill.get() == ShadersFillMode.GRADIENT || fill.get() == ShadersFillMode.RAINBOW)
        .build()
    );

    private final Setting<Double> saturation = sgGeneral.add(new DoubleSetting.Builder()
        .name("saturation")
        .description("彩虹饱和度。")
        .defaultValue(1.0)
        .range(0.0, 1.0)
        .sliderRange(0.0, 1.0)
        .visible(() -> fill.get() == ShadersFillMode.RAINBOW)
        .build()
    );

    private final Setting<Double> brightness = sgGeneral.add(new DoubleSetting.Builder()
        .name("brightness")
        .description("彩虹亮度。")
        .defaultValue(1.0)
        .range(0.0, 1.0)
        .sliderRange(0.0, 1.0)
        .visible(() -> fill.get() == ShadersFillMode.RAINBOW)
        .build()
    );

    private final Setting<Boolean> image = sgGeneral.add(new BoolSetting.Builder()
        .name("image")
        .description("使用图片填充。读取 Hachimi/shader.png|jpg、meteor-client/shader.png|jpg 或 config/shader.png|jpg。")
        .defaultValue(false)
        .onChanged(v -> imageLoadAttempted = false)
        .build()
    );

    private final Setting<Boolean> mix = sgGeneral.add(new BoolSetting.Builder()
        .name("mix")
        .description("图片与填充颜色混合。")
        .defaultValue(true)
        .visible(image::get)
        .build()
    );

    private final Setting<Double> mixFactor = sgGeneral.add(new DoubleSetting.Builder()
        .name("mix-factor")
        .description("图片混合比例。")
        .defaultValue(0.5)
        .range(0.0, 1.0)
        .sliderRange(0.0, 1.0)
        .visible(() -> image.get() && mix.get())
        .build()
    );

    private final Setting<Double> opacity = sgGeneral.add(new DoubleSetting.Builder()
        .name("opacity")
        .description("填充不透明度。")
        .defaultValue(0.35)
        .range(0.0, 1.0)
        .sliderRange(0.0, 1.0)
        .build()
    );

    private final Setting<Boolean> hands = sgGeneral.add(new BoolSetting.Builder()
        .name("hands")
        .description("对第一人称手部也应用着色器。")
        .defaultValue(true)
        .build()
    );

    private final Setting<SettingColor> handsColor = sgGeneral.add(new ColorSetting.Builder()
        .name("hands-color")
        .description("第一人称手部的填充颜色。")
        .defaultValue(new SettingColor(0, 100, 255, 255))
        .visible(hands::get)
        .build()
    );

    private final Setting<Boolean> self = sgTargets.add(bool("self", "自己", true));
    private final Setting<SettingColor> selfColor = sgTargets.add(color("self-color", "自己的颜色", 200, 60, 60, self::get));
    private final Setting<Boolean> players = sgTargets.add(bool("players", "其他玩家（同时也控制自己）", true));
    private final Setting<Boolean> friends = sgTargets.add(bool("friends", "好友使用单独颜色", true, players::get));
    private final Setting<SettingColor> friendsColor = sgTargets.add(color("friends-color", "好友颜色", 102, 255, 255, () -> players.get() && friends.get()));
    private final Setting<SettingColor> playersColor = sgTargets.add(color("players-color", "玩家颜色", 200, 60, 60, players::get));
    private final Setting<Boolean> monsters = sgTargets.add(bool("monsters", "怪物", true));
    private final Setting<SettingColor> monstersColor = sgTargets.add(color("monsters-color", "怪物颜色", 200, 60, 60, monsters::get));
    private final Setting<Boolean> animals = sgTargets.add(bool("animals", "动物", true));
    private final Setting<SettingColor> animalsColor = sgTargets.add(color("animals-color", "动物颜色", 0, 200, 0, animals::get));
    private final Setting<Boolean> items = sgTargets.add(bool("items", "掉落物", true));
    private final Setting<SettingColor> itemsColor = sgTargets.add(color("items-color", "掉落物颜色", 200, 100, 0, items::get));
    private final Setting<Boolean> crystals = sgTargets.add(bool("crystals", "末影水晶", true));
    private final Setting<SettingColor> crystalsColor = sgTargets.add(color("crystals-color", "水晶颜色", 200, 100, 200, crystals::get));
    private final Setting<Boolean> projectiles = sgTargets.add(bool("projectiles", "投掷物", true));
    private final Setting<SettingColor> projectilesColor = sgTargets.add(color("projectiles-color", "投掷物颜色", 200, 100, 200, projectiles::get));
    private final Setting<Boolean> chests = sgTargets.add(bool("chests", "箱子", false));
    private final Setting<SettingColor> chestsColor = sgTargets.add(color("chests-color", "箱子颜色", 200, 200, 101, chests::get));
    private final Setting<Boolean> enderChests = sgTargets.add(bool("ender-chests", "末影箱", false));
    private final Setting<SettingColor> enderChestsColor = sgTargets.add(color("ender-chests-color", "末影箱颜色", 155, 0, 200, enderChests::get));
    private final Setting<Boolean> shulkers = sgTargets.add(bool("shulkers", "潜影盒", false));
    private final Setting<SettingColor> shulkersColor = sgTargets.add(color("shulkers-color", "潜影盒颜色", 200, 0, 106, shulkers::get));

    private final ManagedShaderEffect effect = ShaderEffectManager.getInstance()
        .manage(Identifier.of("comet-addon", "shaders/post/outline.json"));
    private final FramebufferFramebuffer3 buffer = new FramebufferFramebuffer3();

    private boolean errorLogged;
    private NativeImageBackedTexture shaderImage;
    private boolean imageLoadAttempted;
    private long startTime = System.currentTimeMillis();

    // ---- 供 Mixin 使用的跨阶段状态 ----
    private static boolean inRenderWorld;
    private static boolean worldEntitiesPhase;
    private static final Set<EntityRenderState> hiddenStates = Collections.newSetFromMap(new IdentityHashMap<>());
    private static boolean handMaskRender;

    public Shaders() {
        super(CuteAddon.CATEGORY, "shaders", "实体着色器 ESP（移植自 OpenHachimi 的 Shaders）。");
    }

    private static Setting<Boolean> bool(String name, String desc, boolean def) {
        return new BoolSetting.Builder().name(name).description(desc).defaultValue(def).build();
    }

    private static Setting<Boolean> bool(String name, String desc, boolean def, IVisible visible) {
        return new BoolSetting.Builder().name(name).description(desc).defaultValue(def).visible(visible).build();
    }

    private static Setting<SettingColor> color(String name, String desc, int r, int g, int b, IVisible visible) {
        return new ColorSetting.Builder().name(name).description(desc).defaultValue(new SettingColor(r, g, b, 255)).visible(visible).build();
    }

    private static Shaders instance() {
        return Modules.get().get(Shaders.class);
    }

    @Override
    public void onActivate() {
        errorLogged = false;
        imageLoadAttempted = false;
        startTime = System.currentTimeMillis();
    }

    @Override
    public void onDeactivate() {
        hiddenStates.clear();
    }

    // ------------------------------------------------------------------ Mixin 回调

    /** GameRenderer.renderWorld HEAD。 */
    public static void onRenderWorldHead() {
        inRenderWorld = true;
    }

    /** WorldRenderer.render 之前（世界实体阶段开始）。 */
    public static void onWorldEntitiesStart() {
        worldEntitiesPhase = true;
        hiddenStates.clear();
    }

    /** WorldRenderer.render 之后：世界实体阶段结束，绘制着色器遮罩。 */
    public static void onRenderWorldEnd(float tickDelta) {
        worldEntitiesPhase = false;

        Shaders module = instance();
        if (module == null) return;

        module.renderWorldPass(MinecraftClient.getInstance(), tickDelta);
    }

    /** GameRenderer.renderWorld TAIL：本帧的 Shaders 渲染阶段结束。 */
    public static void onRenderWorldTail() {
        inRenderWorld = false;
    }

    /** GameRenderer.renderHand TAIL。 */
    public static void onRenderHandEnd(float tickProgress, boolean sleeping, Matrix4f positionMatrix) {
        if (!inRenderWorld || handMaskRender) return;

        Shaders module = instance();
        if (module == null || !module.isActive() || !module.hands.get()) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null || mc.gameRenderer == null) return;

        try {
            module.captureAndRenderHand(mc, tickProgress, sleeping, positionMatrix);
        } catch (Throwable throwable) {
            module.logError(throwable);
        }
    }

    /** 纯色模式下隐藏正常的第一人称手部（之后只显示着色器手部）。 */
    public static boolean shouldHideFirstPersonHand() {
        Shaders module = instance();
        return module != null && module.isActive() && module.hands.get() && !module.texture.get() && inRenderWorld && !handMaskRender;
    }

    public static boolean isWorldEntitiesPhase() {
        return worldEntitiesPhase;
    }

    /** 仅当开启纯色模式（texture=false）且目标可见时，隐藏世界里的原版实体。 */
    public static boolean shouldHideNormalEntity(Entity entity) {
        Shaders module = instance();
        if (module == null || !module.isActive() || module.texture.get()) return false;
        double distance = module.renderDistance.get();
        if (distance <= 0.0) return false;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) return false;
        if (!module.shouldRender(entity)) return false;
        return mc.player.squaredDistanceTo(entity) <= distance * distance;
    }

    public static void markHiddenState(EntityRenderState state) {
        if (state != null) hiddenStates.add(state);
    }

    public static boolean shouldCancelNormalRender(EntityRenderState state) {
        return worldEntitiesPhase && state != null && hiddenStates.contains(state);
    }

    // ------------------------------------------------------------------ 模块渲染

    private void renderWorldPass(MinecraftClient mc, float tickDelta) {
        if (!isActive() || mc.player == null || mc.world == null || mc.gameRenderer == null) return;
        if (renderDistance.get() <= 0.0) return;

        try {
            render(mc, tickDelta);
        } catch (Throwable throwable) {
            logError(throwable);
        }
    }

    private void render(MinecraftClient mc, float tickDelta) {
        Framebuffer main = mc.getFramebuffer();
        if (main == null) return;

        ensureBuffer(main);
        ensureShaderImage(mc);

        OffscreenCopy.clear(buffer);
        captureEntities(mc, tickDelta);

        PostEffect pipeline = effect.getShaderEffect();
        if (pipeline == null || pipeline.isFailed()) return;

        pipeline.setScene(buffer);
        applyUniforms(mc, false);
        effect.render(tickDelta);
        blit(main, pipeline);
    }

    private void captureEntities(MinecraftClient mc, float tickDelta) {
        Camera camera = mc.gameRenderer.getCamera();
        Vec3d cameraPos = camera.getCameraPos();

        MatrixStack matrices = new MatrixStack();
        matrices.multiply(new Quaternionf(camera.getRotation()).conjugate());

        CameraRenderState cameraState = new CameraRenderState();
        cameraState.initialized = true;
        cameraState.pos = cameraPos;
        cameraState.blockPos = camera.getBlockPos();
        cameraState.entityPos = camera.getFocusedEntity() != null ? camera.getFocusedEntity().getEntityPos() : cameraPos;
        cameraState.orientation = new Quaternionf(camera.getRotation());

        OrderedRenderCommandQueueImpl queue = EntityMaskRenderer.begin();
        EntityRenderManager renderManager = mc.getEntityRenderDispatcher();

        double maxDistanceSq = renderDistance.get() * renderDistance.get();
        ClientPlayerEntity player = mc.player;

        for (Entity entity : mc.world.getEntities()) {
            if (!shouldRender(entity)) continue;
            if (player.squaredDistanceTo(entity) > maxDistanceSq) continue;

            try {
                EntityRenderState state = renderManager.getAndUpdateRenderState(entity, tickDelta);
                state.displayName = null;
                state.leashDatas = null;

                // 无论是否保留贴图，都把类别颜色写进纯色描边层：
                // 贴图模式下最终画面 = 原版贴图 + 半透明颜色填充 + 类别颜色描边。
                SettingColor color = colorOf(entity);
                if (color != null) state.outlineColor = 0xFF000000 | (color.r << 16) | (color.g << 8) | color.b;

                double dx = MathHelper.lerp(tickDelta, entity.lastRenderX, entity.getX()) - cameraPos.x;
                double dy = MathHelper.lerp(tickDelta, entity.lastRenderY, entity.getY()) - cameraPos.y;
                double dz = MathHelper.lerp(tickDelta, entity.lastRenderZ, entity.getZ()) - cameraPos.z;

                renderManager.render(state, cameraState, dx, dy, dz, matrices, queue);
            } catch (Throwable ignored) {
                // 单个实体渲染失败不能拖垮整帧
            }
        }

        captureBlockEntities(mc, tickDelta, matrices, cameraPos, cameraState, queue);
        EntityMaskRenderer.end(buffer);
    }

    private void captureBlockEntities(
        MinecraftClient mc,
        float tickDelta,
        MatrixStack matrices,
        Vec3d cameraPos,
        CameraRenderState cameraState,
        OrderedRenderCommandQueueImpl queue
    ) {
        if (!chests.get() && !enderChests.get() && !shulkers.get()) return;

        BlockEntityRenderManager manager = mc.getBlockEntityRenderDispatcher();

        for (BlockEntity blockEntity : mc.world.getBlockEntities()) {
            if (blockEntity.isRemoved() || !shouldRenderBlockEntity(blockEntity)) continue;

            try {
                BlockEntityRenderState state = manager.getRenderState(blockEntity, tickDelta, null);
                if (state == null) continue;

                BlockPos pos = blockEntity.getPos();
                matrices.push();
                matrices.translate(pos.getX() - cameraPos.x, pos.getY() - cameraPos.y, pos.getZ() - cameraPos.z);
                manager.render(state, matrices, queue, cameraState);
            } catch (Throwable ignored) {
                // 单个方块实体渲染失败不能拖垮整帧
            } finally {
                matrices.pop();
            }
        }
    }

    private boolean shouldRenderBlockEntity(BlockEntity blockEntity) {
        if (blockEntity instanceof EnderChestBlockEntity) return enderChests.get();
        if (blockEntity instanceof ChestBlockEntity) return chests.get();
        return blockEntity instanceof ShulkerBoxBlockEntity && shulkers.get();
    }

    // ------------------------------------------------------------------ 第一人称手部

    private void captureAndRenderHand(MinecraftClient mc, float tickProgress, boolean sleeping, Matrix4f positionMatrix) {
        Framebuffer main = mc.getFramebuffer();
        if (main == null) return;

        ensureBuffer(main);
        ensureShaderImage(mc);

        if (buffer.getColorAttachment() != null && buffer.getDepthAttachment() != null) {
            RenderSystem.getDevice()
                .createCommandEncoder()
                .clearColorAndDepthTextures(buffer.getColorAttachment(), 0, buffer.getDepthAttachment(), 1.0);
        } else {
            OffscreenCopy.clear(buffer);
        }

        GameRendererAccessor accessor = (GameRendererAccessor) mc.gameRenderer;
        GpuTextureView previousColor = RenderSystem.outputColorTextureOverride;
        GpuTextureView previousDepth = RenderSystem.outputDepthTextureOverride;

        handMaskRender = true;
        try {
            RenderSystem.outputColorTextureOverride = buffer.getColorAttachmentView();
            RenderSystem.outputDepthTextureOverride = buffer.getDepthAttachmentView();

            // 再渲染一次手部；HeldItemRenderer 会在方法结束前把命令刷到当前输出目标（这里就是遮罩）。
            accessor.cutemod$renderHand(tickProgress, sleeping, positionMatrix);
        } finally {
            handMaskRender = false;
            RenderSystem.outputColorTextureOverride = previousColor;
            RenderSystem.outputDepthTextureOverride = previousDepth;
        }

        // 此时正常手部已经在主画面里（或者纯色模式下被隐藏），直接把着色器手部叠上去。

        PostEffect pipeline = effect.getShaderEffect();
        if (pipeline == null || pipeline.isFailed()) return;

        pipeline.setScene(buffer);
        applyUniforms(mc, true);
        effect.render(0.0F);
        blit(main, pipeline);
    }

    // ------------------------------------------------------------------ 着色器参数

    private void applyUniforms(MinecraftClient mc, boolean hand) {
        int w = mc.getWindow().getScaledWidth();
        int h = mc.getWindow().getScaledHeight();
        float opacityValue = opacity.get().floatValue();

        ShadersOutlineMode outlineMode = outline.get();
        ShadersFillMode fillMode = fill.get();

        effect.setUniformValue("sobel", hand ? 0 : 1);

        if (hand) {
            SettingColor color = handsColor.get();
            effect.setUniformValue("color", color.r / 255.0F, color.g / 255.0F, color.b / 255.0F, opacityValue);
        } else {
            effect.setUniformValue("color", 1.0F, 1.0F, 1.0F, opacityValue);
        }

        SettingColor gradient = fillColor.get();
        effect.setUniformValue("color2", gradient.r / 255.0F, gradient.g / 255.0F, gradient.b / 255.0F, gradient.a / 255.0F);

        effect.setUniformValue("resolution", (float) w, (float) h);
        effect.setUniformValue("texelSize", 1.0F / w, 1.0F / h);
        effect.setUniformValue("samples", outlineMode.samples(this));
        effect.setUniformValue("steps", outlineMode.steps(this));
        effect.setUniformValue("fastOutline", outlineMode.fastOutline(this) ? 1 : 0);
        effect.setUniformValue("radius", outlineMode.radius(this));
        effect.setUniformValue("glow", outlineMode.glow(this) ? 1 : 0);
        effect.setUniformValue("inner", outlineMode.inner(this) ? 1 : 0);
        effect.setUniformValue("glowRadius", outlineMode.glowFactor(this));

        float timeValue = (System.currentTimeMillis() - startTime) / 5.0F * speed.get().floatValue();
        effect.setUniformValue("time", timeValue);
        effect.setUniformValue("mode", fillMode.mode());

        boolean imageEnabled = image.get() && shaderImage != null;
        effect.setUniformValue("image", imageEnabled ? 1 : 0);
        effect.setUniformValue("syncColor", syncColor.get() ? 1 : 0);
        effect.setUniformValue("dots", dots.get() ? 1 : 0);
        effect.setUniformValue("dotRadius", dotRadius.get());
        effect.setUniformValue("mixColor", mix.get() ? 1 : 0);
        effect.setUniformValue("mixFactor", mixFactor.get().floatValue());
        effect.setUniformValue("factor", factor.get().floatValue());
        effect.setUniformValue("saturation", saturation.get().floatValue());
        effect.setUniformValue("brightness", brightness.get().floatValue());

        if (imageEnabled) {
            effect.setSamplerTexture("user", shaderImage.getGlTextureView());
        }
    }

    private void ensureShaderImage(MinecraftClient mc) {
        if (shaderImage != null || imageLoadAttempted || !image.get()) return;
        imageLoadAttempted = true;

        File runDir = mc.runDirectory;
        File[] candidates = {
            new File(runDir, "Hachimi/shader.png"),
            new File(runDir, "Hachimi/shader.jpg"),
            new File(runDir, "meteor-client/shader.png"),
            new File(runDir, "meteor-client/shader.jpg"),
            new File(runDir, "config/shader.png"),
            new File(runDir, "config/shader.jpg")
        };

        for (File file : candidates) {
            if (!file.isFile()) continue;

            try (InputStream input = new FileInputStream(file)) {
                NativeImage nativeImage = NativeImage.read(input);
                NativeImageBackedTexture texture = new NativeImageBackedTexture(() -> "cutemod shader image", nativeImage);
                mc.getTextureManager().registerTexture(Identifier.of("comet-addon", SHADER_IMAGE_TEXTURE), texture);
                shaderImage = texture;
                CuteAddon.LOG.info("Shaders: loaded image {}", file);
                return;
            } catch (Throwable throwable) {
                CuteAddon.LOG.warn("Shaders: failed to load image {}", file, throwable);
            }
        }
    }

    private void ensureBuffer(Framebuffer main) {
        if (buffer.textureWidth != main.textureWidth || buffer.textureHeight != main.textureHeight) {
            buffer.resize(main.textureWidth, main.textureHeight);
        }
    }

    private static void blit(Framebuffer main, PostEffect pipeline) {
        Framebuffer out = pipeline.getFramebuffer("swap");
        if (out != null && out.getColorAttachmentView() != null) {
            out.drawBlit(main.getColorAttachmentView());
        }
    }

    private void logError(Throwable throwable) {
        if (!errorLogged) {
            errorLogged = true;
            CuteAddon.LOG.error("Shaders render failed", throwable);
        }
    }

    // ------------------------------------------------------------------ 目标筛选与颜色

    private static boolean isNeutralMob(Entity entity) {
        return (entity instanceof EndermanEntity enderman && !enderman.isAttacking())
            || (entity instanceof ZombifiedPiglinEntity piglin && !piglin.isAttacking())
            || (entity instanceof WolfEntity wolf && !wolf.isAttacking())
            || (entity instanceof IronGolemEntity golem && !golem.isAttacking())
            || (entity instanceof BeeEntity bee && !bee.isAttacking());
    }

    private static boolean isMonsterForShader(Entity entity) {
        return entity instanceof Monster && !isNeutralMob(entity);
    }

    private static boolean isAnimalForColor(Entity entity) {
        return entity instanceof PassiveEntity
            || entity instanceof AmbientEntity
            || entity instanceof SquidEntity
            || entity instanceof EndermanEntity
            || entity instanceof ZombifiedPiglinEntity
            || entity instanceof WolfEntity
            || entity instanceof IronGolemEntity;
    }

    private static boolean isAnimalForVisibility(Entity entity) {
        return entity instanceof PassiveEntity || entity instanceof AmbientEntity || entity instanceof SquidEntity;
    }

    private boolean shouldRender(Entity entity) {
        MinecraftClient mc = MinecraftClient.getInstance();

        if (entity instanceof PlayerEntity) {
            if (!players.get()) return false;

            if (entity == mc.player) {
                if (!self.get()) return false;
                boolean firstPersonSelf = mc.getCameraEntity() == mc.player && mc.options.getPerspective().isFirstPerson();
                return !firstPersonSelf;
            }

            return true;
        }

        if (isMonsterForShader(entity)) return monsters.get();
        if (isAnimalForVisibility(entity)) return animals.get();
        if (entity instanceof EndCrystalEntity) return crystals.get();
        if (entity instanceof ItemEntity) return items.get();
        if (entity instanceof EnderPearlEntity || entity instanceof ExperienceBottleEntity) return projectiles.get();
        return false;
    }

    private SettingColor colorOf(Entity entity) {
        MinecraftClient mc = MinecraftClient.getInstance();

        if (entity instanceof PlayerEntity player) {
            if (entity == mc.player) return selfColor.get();
            if (friends.get() && Friends.get().isFriend(player)) return friendsColor.get();
            return playersColor.get();
        }

        if (isMonsterForShader(entity)) return monstersColor.get();
        if (isAnimalForColor(entity) || isAnimalForVisibility(entity)) return animalsColor.get();
        if (entity instanceof EndCrystalEntity) return crystalsColor.get();
        if (entity instanceof ItemEntity) return itemsColor.get();
        if (entity instanceof EnderPearlEntity || entity instanceof ExperienceBottleEntity) return projectilesColor.get();
        return null;
    }

}
