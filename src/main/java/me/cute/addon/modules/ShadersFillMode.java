package me.cute.addon.modules;

/**
 * 填充模式，移植自 OpenHachimi 的 Shaders。
 */
public enum ShadersFillMode {
    DEFAULT(0),
    GRADIENT(1),
    MARBLE(2),
    RAINBOW(3);

    private final int mode;

    ShadersFillMode(int mode) {
        this.mode = mode;
    }

    public int mode() {
        return mode;
    }
}
