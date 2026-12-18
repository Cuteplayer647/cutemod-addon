package me.cute.addon.modules;

import me.cute.addon.CuteAddon;
import me.cute.addon.render.EntityMaskRenderer;
import me.cute.addon.render.FramebufferFramebuffer3;
import me.cute.addon.render.OffscreenCopy;
import me.cute.addon.satin.ManagedShaderEffect;
import me.cute.addon.satin.PostEffect;
import me.cute.addon.satin.ShaderEffectManager;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.ColorSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.command.OrderedRenderCommandQueueImpl;
import net.minecraft.client.render.entity.EntityRenderManager;
import net.minecraft.client.render.entity.state.EntityRenderState;
import net.minecraft.client.render.state.CameraRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.entity.projectile.thrown.ExperienceBottleEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Quaternionf;

/**
 * Shader ESP（精简稳定版）。
 *
 * <p>只保留一条渲染路径：把选中的实体以纯色遮罩离屏重绘，套 {@code outline} 后处理
 * （描边 + 纯色填充），再合成回主画面。没有贴图模式、没有发光/渐变/图片等分支，
 * 目的是稳定可见、不重影。
 *
 * <p>流程：
 * <ol>
 *   <li>{@code WorldRenderer.render(...)} 返回（GameRendererMixin 注入）；</li>
 *   <li>清空离屏 buffer，用 {@link EntityMaskRenderer} 把实体画成纯色（{@code state.outlineColor}）；</li>
 *   <li>buffer 作为 {@code Diffuse} 输入跑 {@code outline.json}，输出到 {@code swap}；</li>
 *   <li>{@code swap} blit 回主 framebuffer（轮廓内不透明，直接盖住原实体）。</li>
 * </ol>
 */
public class Shaders extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgTargets = settings.createGroup("Targets");

    private final Setting<Double> renderDistance = sgGeneral.add(new DoubleSetting.Builder()
        .name("render-distance")
        .description("只对半径内（格）的实体生效。0 = 关闭。")
        .defaultValue(64.0)
        .range(0.0, 200.0)
        .sliderRange(0.0, 200.0)
        .build()
    );

    private final Setting<Double> width = sgGeneral.add(new DoubleSetting.Builder()
        .name("width")
        .description("描边宽度系数。")
        .defaultValue(1.5)
        .range(0.1, 10.0)
        .sliderRange(0.1, 10.0)
        .build()
    );

    private final Setting<Boolean> self = sgTargets.add(bool("self", "自己", true));
    private final Setting<SettingColor> selfColor = sgTargets.add(color("self-color", "自己的颜色", 200, 60, 60));
    private final Setting<Boolean> players = sgTargets.add(bool("players", "其他玩家", true));
    private final Setting<SettingColor> playersColor = sgTargets.add(color("players-color", "玩家颜色", 200, 60, 60));
    private final Setting<Boolean> monsters = sgTargets.add(bool("monsters", "怪物", true));
    private final Setting<SettingColor> monstersColor = sgTargets.add(color("monsters-color", "怪物颜色", 200, 60, 60));
    private final Setting<Boolean> animals = sgTargets.add(bool("animals", "动物", true));
    private final Setting<SettingColor> animalsColor = sgTargets.add(color("animals-color", "动物颜色", 0, 200, 0));
    private final Setting<Boolean> items = sgTargets.add(bool("items", "掉落物", true));
    private final Setting<SettingColor> itemsColor = sgTargets.add(color("items-color", "掉落物颜色", 200, 100, 0));
    private final Setting<Boolean> crystals = sgTargets.add(bool("crystals", "末影水晶", true));
    private final Setting<SettingColor> crystalsColor = sgTargets.add(color("crystals-color", "水晶颜色", 200, 100, 200));
    private final Setting<Boolean> projectiles = sgTargets.add(bool("projectiles", "投掷物", true));
    private final Setting<SettingColor> projectilesColor = sgTargets.add(color("projectiles-color", "投掷物颜色", 200, 100, 200));

    private final ManagedShaderEffect effect = ShaderEffectManager.getInstance()
        .manage(Identifier.of("comet-addon", "shaders/post/outline.json"));
    private final FramebufferFramebuffer3 buffer = new FramebufferFramebuffer3();

    private boolean errorLogged;

    public Shaders() {
        super(CuteAddon.CATEGORY, "shaders", "实体纯色描边 ESP（Shader ESP 精简版）。");
    }

    private static Setting<Boolean> bool(String name, String desc, boolean def) {
        return new BoolSetting.Builder().name(name).description(desc).defaultValue(def).build();
    }

    private static Setting<SettingColor> color(String name, String desc, int r, int g, int b) {
        return new ColorSetting.Builder().name(name).description(desc).defaultValue(new SettingColor(r, g, b, 255)).build();
    }

    private static Shaders instance() {
        return Modules.get().get(Shaders.class);
    }

    /** GameRendererMixin 在 {@code WorldRenderer.render(...)} 之后调用。 */
    public static void onRenderWorldEnd(float tickDelta) {
        Shaders module = instance();
        if (module == null || !module.isActive()) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null || mc.gameRenderer == null) return;
        if (module.renderDistance.get() <= 0.0) return;

        try {

            module.render(mc, tickDelta);
        } catch (Throwable t) {
            if (!module.errorLogged) {
                module.errorLogged = true;
                meteordevelopment.meteorclient.MeteorClient.LOG.error("Shader ESP render failed", t);
            }
        }
    }

    private void render(MinecraftClient mc, float tickDelta) {
        Framebuffer main = mc.getFramebuffer();
        if (main == null) return;

        if (buffer.textureWidth != main.textureWidth || buffer.textureHeight != main.textureHeight) {
            buffer.resize(main.textureWidth, main.textureHeight);
        }

        OffscreenCopy.clear(buffer);
        captureEntities(mc, tickDelta);

        PostEffect pipeline = effect.getShaderEffect();
        if (pipeline == null || pipeline.isFailed()) return;

        
        pipeline.setScene(buffer);
        applyUniforms(mc);
        effect.render(tickDelta);

        Framebuffer out = pipeline.getFramebuffer("swap");

        if (out != null && out.getColorAttachmentView() != null) {
            out.drawBlit(main.getColorAttachmentView());
        }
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

        EntityMaskRenderer.end(buffer);
    }

    private void applyUniforms(MinecraftClient mc) {
        int w = mc.getWindow().getScaledWidth();
        int h = mc.getWindow().getScaledHeight();

        // sobel=1：mask 里就是纯色轮廓；alpha=1：盖住背后的真实实体，不会重影
        effect.setUniformValue("sobel", 1);
        effect.setUniformValue("color", 1.0F, 1.0F, 1.0F, 1.0F);
        effect.setUniformValue("color2", 1.0F, 1.0F, 1.0F, 1.0F);
        effect.setUniformValue("resolution", (float) w, (float) h);
        effect.setUniformValue("texelSize", 1.0F / w, 1.0F / h);
        effect.setUniformValue("samples", 10);
        effect.setUniformValue("steps", 4);
        effect.setUniformValue("fastOutline", 0);
        effect.setUniformValue("radius", Math.max(1.0F, width.get().floatValue()));
        effect.setUniformValue("glow", 0);
        effect.setUniformValue("inner", 0);
        effect.setUniformValue("glowRadius", 1.0F);
        effect.setUniformValue("time", 0.0F);
        effect.setUniformValue("mode", 0);
        effect.setUniformValue("image", 0);
        effect.setUniformValue("syncColor", 1);
        effect.setUniformValue("dots", 0);
        effect.setUniformValue("dotRadius", 8);
        effect.setUniformValue("mixColor", 0);
        effect.setUniformValue("mixFactor", 0.5F);
        effect.setUniformValue("factor", 1.0F);
        effect.setUniformValue("saturation", 1.0F);
        effect.setUniformValue("brightness", 1.0F);
    }

    private boolean shouldRender(Entity entity) {
        if (entity instanceof PlayerEntity) return entity == mc.player ? self.get() : players.get();
        if (entity instanceof Monster) return monsters.get();
        if (entity instanceof AnimalEntity) return animals.get();
        if (entity instanceof EndCrystalEntity) return crystals.get();
        if (entity instanceof ItemEntity) return items.get();
        if (entity instanceof EnderPearlEntity || entity instanceof ExperienceBottleEntity) return projectiles.get();
        return false;
    }

    private SettingColor colorOf(Entity entity) {
        if (entity instanceof PlayerEntity) return entity == mc.player ? selfColor.get() : playersColor.get();
        if (entity instanceof Monster) return monstersColor.get();
        if (entity instanceof AnimalEntity) return animalsColor.get();
        if (entity instanceof EndCrystalEntity) return crystalsColor.get();
        if (entity instanceof ItemEntity) return itemsColor.get();
        if (entity instanceof EnderPearlEntity || entity instanceof ExperienceBottleEntity) return projectilesColor.get();
        return null;
    }
}
