package me.cute.addon.settings;

import meteordevelopment.meteorclient.settings.Setting;
import net.minecraft.nbt.NbtCompound;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * API Key 设置：在设置界面只以 *** 显示，不能手动改/删，只能通过“设置/清除”按钮操作。
 *
 * <p>存进 Meteor 配置（modules.nbt）时做了一层简单的混淆（XOR + Base64，带 {@code enc:} 前缀），
 * 避免直接在配置文件里一眼看到明文；旧版保存的明文值仍然能正常读取。
 * 注意：密钥本身写死在代码里，这只是防止"随手看到"，不是真正意义上的加密安全。
 */
public class ApiKeySetting extends Setting<String> {
    private static final String ENCODED_PREFIX = "enc:";
    private static final byte[] OBFUSCATION_KEY = "cutemod-api-key-v1".getBytes(StandardCharsets.UTF_8);

    public ApiKeySetting(String name, String description, String defaultValue) {
        super(name, description, defaultValue, null, null, null);
    }

    @Override
    protected String parseImpl(String str) {
        return str;
    }

    @Override
    protected boolean isValueValid(String value) {
        return true;
    }

    @Override
    protected NbtCompound save(NbtCompound tag) {
        String value = get();
        tag.putString("value", ENCODED_PREFIX + encode(value == null ? "" : value));
        return tag;
    }

    @Override
    public String load(NbtCompound tag) {
        String raw = tag.getString("value", "");

        if (raw.startsWith(ENCODED_PREFIX)) {
            String decoded = decode(raw.substring(ENCODED_PREFIX.length()));
            set(decoded == null ? "" : decoded);
        } else {
            // 兼容旧版本直接存的明文
            set(raw);
        }

        return get();
    }

    private static String encode(String plain) {
        byte[] bytes = plain.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] ^= OBFUSCATION_KEY[i % OBFUSCATION_KEY.length];
        }
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static String decode(String encoded) {
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            for (int i = 0; i < bytes.length; i++) {
                bytes[i] ^= OBFUSCATION_KEY[i % OBFUSCATION_KEY.length];
            }
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return null;
        }
    }
}
