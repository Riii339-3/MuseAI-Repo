//? if <26.1 {
package io.github.riiimc.basismc.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * BEE ファイルのパスワードを入れる画面。パスワードは伏せ字で表示し、読み込み後に残さない。
 */
public final class BeePasswordScreen extends Screen {

    private static final Logger LOGGER = LoggerFactory.getLogger("basismc");

    private final BeeFileScreen fileScreen;
    private final Path path;
    private PasswordEditBox passwordBox;
    private Button okButton;
    private String error;

    public BeePasswordScreen(BeeFileScreen fileScreen, Path path) {
        super(Component.literal("BEEファイルのパスワード"));
        this.fileScreen = fileScreen;
        this.path = path;
    }

    @Override
    protected void init() {
        int x = (this.width - BeeFileScreen.WIDTH) / 2;
        int y = this.height / 2 - 60;
        this.passwordBox = new PasswordEditBox(this.font, x, y, BeeFileScreen.WIDTH, 20,
                Component.literal("パスワード"));
        this.passwordBox.setMaxLength(1024);
        this.passwordBox.setResponder(value -> {
            if (this.okButton != null) {
                this.okButton.active = !value.isEmpty();
            }
        });
        addRenderableWidget(this.passwordBox);
        this.okButton = addRenderableWidget(Button.builder(Component.literal("開く"),
                        button -> load())
                .bounds(x, y + 30, 170, 20)
                .build());
        this.okButton.active = false;
        addRenderableWidget(Button.builder(Component.literal("キャンセル"), button -> onClose())
                .bounds(x + BeeFileScreen.WIDTH - 120, y + 30, 120, 20)
                .build());
        setInitialFocus(this.passwordBox);
    }

    private void load() {
        String password = this.passwordBox.getValue();
        this.passwordBox.setValue("");
        this.error = null;
        try {
            byte[] fileBytes;
            try {
                fileBytes = Files.readAllBytes(this.path);
            } catch (IOException e) {
                this.error = "ファイルを読み込めませんでした";
                LOGGER.error("BasisMC BEE読み込み: NG（{}）", e.getClass().getName());
                return;
            }
            try {
                BeeGuiLoader.load(fileBytes, password);
            } finally {
                Arrays.fill(fileBytes, (byte) 0);
            }
            this.minecraft.setScreen(this.fileScreen.parent());
        } finally {
            password = null;
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics, mouseX, mouseY, partialTick);
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(this.font, this.title, this.width / 2, 30, 0xFFFFFF);
        int x = (this.width - BeeFileScreen.WIDTH) / 2;
        int y = this.height / 2 - 60;
        graphics.drawString(this.font, "BEEファイルのパスワード", x, y - 12, 0xA0A0A0);
        if (this.error != null) {
            graphics.drawCenteredString(this.font, this.error, this.width / 2, y + 60, 0xFF5555);
        }
    }

    @Override
    public void onClose() {
        if (this.passwordBox != null) {
            this.passwordBox.setValue("");
        }
        this.minecraft.setScreen(this.fileScreen);
    }
}
//?}
