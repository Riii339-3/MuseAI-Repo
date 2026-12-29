//? if <26.1 {
package io.github.riiimc.basismc.client;

import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * BEE ファイルのパスを入れる画面。
 *
 * <p>Minecraft 実行時は AWT が headless になり OS のファイルダイアログが開けないため、
 * パスをゲーム内画面で受けてパスワード画面へ進む。
 */
public final class BeeFileScreen extends Screen {

    static final int WIDTH = 300;

    private final Screen parent;
    private EditBox pathBox;
    private Button openButton;
    private String error;

    public BeeFileScreen(Screen parent) {
        super(Component.literal("BEEファイルを開く"));
        this.parent = parent;
    }

    /** 戻り先の画面（タイトル画面）。 */
    public Screen parent() {
        return parent;
    }

    @Override
    protected void init() {
        int x = (this.width - WIDTH) / 2;
        int y = this.height / 2 - 60;
        this.pathBox = new EditBox(this.font, x, y, WIDTH, 20,
                Component.literal("BEEファイルのパス"));
        // 既定上限は 32 文字で絶対パスが切れてしまうため延ばす。
        this.pathBox.setMaxLength(1024);
        this.pathBox.setResponder(value -> {
            if (this.openButton != null) {
                this.openButton.active = !value.isBlank();
            }
        });
        addRenderableWidget(this.pathBox);
        this.openButton = addRenderableWidget(Button.builder(
                        Component.literal("次へ（パスワード入力）"), button -> openPassword())
                .bounds(x, y + 30, 170, 20)
                .build());
        this.openButton.active = false;
        addRenderableWidget(Button.builder(Component.literal("キャンセル"), button -> onClose())
                .bounds(x + WIDTH - 120, y + 30, 120, 20)
                .build());
        setInitialFocus(this.pathBox);
    }

    private void openPassword() {
        String text = this.pathBox.getValue().trim();
        Path path;
        try {
            path = Path.of(text);
        } catch (RuntimeException e) {
            this.error = "パスが不正です";
            return;
        }
        if (!Files.isRegularFile(path)) {
            this.error = "ファイルが見つかりません";
            return;
        }
        this.error = null;
        this.minecraft.setScreen(new BeePasswordScreen(this, path));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics, mouseX, mouseY, partialTick);
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(this.font, this.title, this.width / 2, 30, 0xFFFFFF);
        int x = (this.width - WIDTH) / 2;
        int y = this.height / 2 - 60;
        graphics.drawString(this.font, "BEEファイルのパス（絶対パス）", x, y - 12, 0xA0A0A0);
        if (this.error != null) {
            graphics.drawCenteredString(this.font, this.error, this.width / 2, y + 60, 0xFF5555);
        }
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(this.parent);
    }
}
//?}
