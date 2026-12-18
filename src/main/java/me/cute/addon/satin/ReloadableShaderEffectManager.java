package me.cute.addon.satin;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.function.Consumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.resource.ResourceFactory;
import net.minecraft.util.Identifier;

/**
 * 1.21.11 版 Satin 管理器。
 *
 * <p>原版（OpenHachimi）在窗口分辨率变化 / 资源重载时通过它自己的事件总线重设 shader；
 * 这里把事件总线依赖去掉，改成由调用方显式 {@link #reload(ResourceFactory)} /
 * {@link #onResolutionChanged(int, int)}。effect 本身是懒加载的
 * （{@code ResettableManagedShaderEffect} 首次 {@code getShaderEffect()} 时读资源），
 * 所以不接事件也能用。
 */
public final class ReloadableShaderEffectManager implements ShaderEffectManager {
    public static final ReloadableShaderEffectManager INSTANCE = new ReloadableShaderEffectManager();

    private final Set managedShaders = new ReferenceOpenHashSet();

    public ReloadableShaderEffectManager() {
    }

    @Override
    public ManagedShaderEffect manage(Identifier id) {
        return this.manage(id, new Consumer() {
            @Override
            public void accept(Object ignored) {
            }
        });
    }

    @Override
    public ManagedShaderEffect manage(Identifier id, Consumer consumer) {
        ResettableManagedShaderEffect effect = new ResettableManagedShaderEffect(id, consumer);
        this.managedShaders.add(effect);
        return effect;
    }

    @Override
    public ManagedCoreShader manageCoreShader(Identifier id) {
        return this.manageCoreShader(id, VertexFormats.POSITION_COLOR_TEXTURE_OVERLAY_LIGHT_NORMAL);
    }

    @Override
    public ManagedCoreShader manageCoreShader(Identifier id, VertexFormat vertexFormat) {
        return this.manageCoreShader(id, vertexFormat, new Consumer() {
            @Override
            public void accept(Object ignored) {
            }
        });
    }

    @Override
    public ManagedCoreShader manageCoreShader(Identifier id, VertexFormat vertexFormat, Consumer consumer) {
        ResettableManagedCoreShader shader = new ResettableManagedCoreShader(id, vertexFormat, consumer);
        this.managedShaders.add(shader);
        return shader;
    }

    public void reload(ResourceFactory resourceFactory) {
        for (Iterator iterator = this.managedShaders.iterator(); iterator.hasNext(); ) {
            ((ResettableManagedShaderBase) iterator.next()).initializeOrLog(resourceFactory);
        }
    }

    public void onResolutionChanged(int width, int height) {
        for (Iterator iterator = this.managedShaders.iterator(); iterator.hasNext(); ) {
            ResettableManagedShaderBase shader = (ResettableManagedShaderBase) iterator.next();
            if (shader.isInitialized()) shader.setup(width, height);
        }
    }

    public void releaseAll() {
        for (Iterator iterator = this.managedShaders.iterator(); iterator.hasNext(); ) {
            ((ResettableManagedShaderBase) iterator.next()).release();
        }
    }
}
