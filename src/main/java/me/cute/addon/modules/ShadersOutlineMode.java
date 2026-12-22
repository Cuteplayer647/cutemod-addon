package me.cute.addon.modules;

/**
 * 描边模式，移植自 OpenHachimi 的 Shaders。
 */
public enum ShadersOutlineMode {
    Custom,
    Bloom,
    Default,
    Off;

    public boolean enabled(Shaders module) {
        return this != Off;
    }

    public boolean fastOutline(Shaders module) {
        return switch (this) {
            case Custom -> module.fastOutline.get();
            case Bloom, Default -> true;
            case Off -> false;
        };
    }

    public int samples(Shaders module) {
        return switch (this) {
            case Custom -> module.quality.get().intValue();
            case Bloom -> 8;
            case Default -> 10;
            case Off -> 0;
        };
    }

    public int steps(Shaders module) {
        return switch (this) {
            case Custom -> module.steps.get().intValue();
            case Bloom -> 4;
            case Default -> 2;
            case Off -> 0;
        };
    }

    public boolean glow(Shaders module) {
        return switch (this) {
            case Custom -> module.glow.get();
            case Bloom -> true;
            case Default, Off -> false;
        };
    }

    public boolean inner(Shaders module) {
        return switch (this) {
            case Custom -> module.inner.get();
            case Bloom -> true;
            case Default, Off -> false;
        };
    }

    public float glowFactor(Shaders module) {
        return switch (this) {
            case Custom -> module.glowFactor.get().floatValue();
            case Bloom -> 0.35F;
            case Default, Off -> 0.0F;
        };
    }

    public float width(Shaders module) {
        return switch (this) {
            case Custom -> module.width.get().floatValue();
            case Bloom -> 4.0F;
            case Default -> 0.8F;
            case Off -> 0.0F;
        };
    }

    public float radius(Shaders module) {
        if (!enabled(module)) return 0.0F;
        float base = fastOutline(module) ? 0.3F : 1.0F;
        return Math.max(base, width(module));
    }
}
