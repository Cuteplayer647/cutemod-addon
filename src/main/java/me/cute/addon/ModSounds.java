package me.cute.addon;

import net.minecraft.sound.SoundEvent;
import net.minecraft.util.Identifier;

/**
 * 自定义音效。
 *
 * <p>不往 {@code Registries.SOUND_EVENT} 注册——客户端启动到这个阶段时该 registry 已经 frozen。
 * 声音文件通过 {@code assets/comet-addon/sounds.json} 按 id 加载，
 * {@code SoundManager} 是按 id 查找 {@code WeightedSoundSet} 的，所以直接用
 * {@link SoundEvent#of(Identifier)} 创建即可播放。
 */
public final class ModSounds {
    public static final SoundEvent ITEMLIST_PICKUP =
        SoundEvent.of(Identifier.of("comet-addon", "itemlist_pickup"));

    private ModSounds() {
    }
}
