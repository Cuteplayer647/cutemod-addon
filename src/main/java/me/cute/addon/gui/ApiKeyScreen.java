package me.cute.addon.gui;

import me.cute.addon.settings.ApiKeySetting;
import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.WindowScreen;
import meteordevelopment.meteorclient.gui.widgets.containers.WTable;
import meteordevelopment.meteorclient.gui.widgets.input.WTextBox;
import meteordevelopment.meteorclient.gui.widgets.pressable.WButton;
import meteordevelopment.meteorclient.utils.Utils;

/** 输入新的 API Key 的界面。保存后设置界面只显示 ***。 */
public class ApiKeyScreen extends WindowScreen {
    private final ApiKeySetting setting;
    private final Runnable onChanged;

    public ApiKeyScreen(GuiTheme theme, ApiKeySetting setting, Runnable onChanged) {
        super(theme, "API Key");
        this.setting = setting;
        this.onChanged = onChanged;
    }

    @Override
    public void initWidgets() {
        WTable table = add(theme.table()).expandX().widget();

        table.add(theme.label("输入新的 API Key（保存后只显示 ***，只能点“清除”按钮清除）：")).expandX();
        table.row();

        WTextBox box = table.add(theme.textBox("", "API Key"))
            .expandX()
            .minWidth(Utils.getWindowWidth() * 0.5)
            .widget();
        table.row();

        Runnable save = () -> {
            String value = box.get().trim();
            if (!value.isEmpty()) {
                setting.set(value);
                if (onChanged != null) onChanged.run();
            }
            close();
        };
        box.action = save;

        WButton saveButton = table.add(theme.button("保存")).widget();
        saveButton.action = save;

        WButton cancelButton = table.add(theme.button("取消")).widget();
        cancelButton.action = this::close;
    }
}
