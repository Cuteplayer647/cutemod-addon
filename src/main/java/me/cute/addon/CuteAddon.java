package me.cute.addon;

import com.mojang.logging.LogUtils;
import me.cute.addon.gui.ApiKeyWidgetFactory;
import me.cute.addon.modules.Animations;
import me.cute.addon.modules.AutoReply;
import me.cute.addon.modules.ElytraJump;
import me.cute.addon.modules.ItemList;
import me.cute.addon.modules.MovementFix;
import me.cute.addon.modules.NoFallPlus;
import me.cute.addon.modules.NoSlowPlus;
import me.cute.addon.modules.NoWeb;
import me.cute.addon.modules.PacketMinePlus;
import me.cute.addon.modules.Shaders;
import meteordevelopment.meteorclient.addons.GithubRepo;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import org.slf4j.Logger;

/**
 * cutemod 的入口类。
 *
 * <p>Meteor 会通过 fabric.mod.json 里 {@code meteor} 这个 entrypoint 找到它。
 * 所有模块都在 {@link #onInitialize()} 里注册。
 */
public class CuteAddon extends MeteorAddon {
    public static final Logger LOG = LogUtils.getLogger();

    /** Meteor GUI 左侧模块列表里的分组。 */
    public static final Category CATEGORY = new Category("cutemod");

    @Override
    public void onInitialize() {
        LOG.info("Initializing cutemod (Minecraft 1.21.11)");

        // 自定义设置控件（API Key 的掩码显示 / 清除按钮）
        ApiKeyWidgetFactory.register();

        // 模块
        Modules.get().add(new Animations());
        Modules.get().add(new AutoReply());
        Modules.get().add(new ElytraJump());
        Modules.get().add(new NoSlowPlus());
        Modules.get().add(new ItemList());
        Modules.get().add(new MovementFix());
        Modules.get().add(new NoFallPlus());
        Modules.get().add(new NoWeb());
        Modules.get().add(new PacketMinePlus());
        Modules.get().add(new Shaders());
    }

    @Override
    public void onRegisterCategories() {
        Modules.registerCategory(CATEGORY);
    }

    /**
     * 这个包名是 Meteor 扫描 {@code @EventHandler} 的根路径，
     * 必须和你的源码包名一致，否则事件回调不会生效。
     */
    @Override
    public String getPackage() {
        return "me.cute.addon";
    }

    /** Meteor 的"检查更新"按钮会用到。 */
    @Override
    public GithubRepo getRepo() {
        return new GithubRepo("Cuteplayer647", "cutemod-addon");
    }
}