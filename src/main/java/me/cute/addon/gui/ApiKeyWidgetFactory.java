package me.cute.addon.gui;

import me.cute.addon.settings.ApiKeySetting;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.gui.utils.SettingsWidgetFactory;
import meteordevelopment.meteorclient.gui.widgets.WLabel;
import meteordevelopment.meteorclient.gui.widgets.pressable.WButton;

/**
 * 给 {@link ApiKeySetting} 注册自定义设置控件：
 * 显示“***”（或“未设置”），再加“设置”和“清除”两个按钮。
 */
public final class ApiKeyWidgetFactory {
    private ApiKeyWidgetFactory() {
    }

    public static void register() {
        SettingsWidgetFactory.registerCustomFactory(ApiKeySetting.class, theme -> (table, setting) -> {
            ApiKeySetting apiKey = (ApiKeySetting) setting;

            WLabel masked = table.add(theme.label(mask(apiKey))).widget();
            WButton setButton = table.add(theme.button("设置")).widget();
            WButton clearButton = table.add(theme.button("清除")).widget();

            Runnable refresh = () -> masked.set(mask(apiKey));

            setButton.action = () -> MeteorClient.mc.setScreen(new ApiKeyScreen(theme, apiKey, refresh));
            clearButton.action = () -> {
                apiKey.set("");
                refresh.run();
            };
        });
    }

    private static String mask(ApiKeySetting setting) {
        String value = setting.get();
        return value == null || value.isEmpty() ? "未设置" : "***";
    }
}
