//? if <26.1 {
package io.github.riiimc.basismc.client;

import io.github.riiimc.basismc.avatar.AvatarDisplayMode;
import io.github.riiimc.basismc.avatar.AvatarSource;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * BasisMC の設定画面（要件 3.12）。キー K で開く。
 *
 * <p>入力: アバターの場所（絶対パス または https の直リンク）、表示モード（バニラ / 分割 / アバター）。
 * 「適用」で保存して読み込みを始める（描画は止めない）。「解除」で表示をバニラの形へ戻す。
 */
@Environment(EnvType.CLIENT)
public final class BasisSettingsScreen extends Screen {

    private static final AvatarDisplayMode[] MODES = {
            AvatarDisplayMode.VANILLA, AvatarDisplayMode.SPLIT, AvatarDisplayMode.AVATAR};

    private final Screen parent;
    private EditBox sourceBox;
    private Button modeButton;
    private AvatarDisplayMode pendingMode;
    private Component message = Component.empty();

    public BasisSettingsScreen(Screen parent) {
        super(Component.translatable("screen.basismc.title"));
        this.parent = parent;
        this.pendingMode = ClientSettings.configuredMode();
    }

    @Override
    protected void init() {
        int left = width / 2 - 150;
        int top = height / 4;
        sourceBox = new EditBox(font, left, top, 300, 20, Component.translatable("screen.basismc.source"));
        sourceBox.setMaxLength(AvatarSource.MAX_INPUT_CHARS);
        sourceBox.setValue(ClientSettings.source());
        addRenderableWidget(sourceBox);

        modeButton = addRenderableWidget(Button.builder(modeLabel(), button -> {
            pendingMode = next(pendingMode);
            button.setMessage(modeLabel());
        }).bounds(left, top + 30, 300, 20).build());

        addRenderableWidget(Button.builder(Component.translatable("screen.basismc.apply"),
                button -> apply()).bounds(left, top + 60, 146, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.basismc.clear"),
                button -> clear()).bounds(left + 154, top + 60, 146, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE,
                button -> onClose()).bounds(width / 2 - 100, top + 100, 200, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        super.render(graphics, mouseX, mouseY, partialTick);
        int left = width / 2 - 150;
        int top = height / 4;
        graphics.drawCenteredString(font, title, width / 2, top - 30, 0xFFFFFF);
        graphics.drawString(font, Component.translatable("screen.basismc.source"), left, top - 12, 0xA0A0A0);
        graphics.drawCenteredString(font, statusLine(), width / 2, top + 130, 0xFFFFFF);
        graphics.drawCenteredString(font, message, width / 2, top + 145, 0xFF8080);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    private void apply() {
        String text = sourceBox.getValue().trim();
        AvatarSource source = null;
        if (!text.isEmpty()) {
            AvatarSource.Result parsed = AvatarSource.parse(text);
            if (!parsed.ok()) {
                message = Component.translatable("screen.basismc.invalid_source", parsed.code());
                return;
            }
            source = parsed.source();
        }
        ClientSettings.update(pendingMode, text);
        AvatarRuntime.request(source);
        message = Component.empty();
    }

    private void clear() {
        sourceBox.setValue("");
        ClientSettings.update(pendingMode, "");
        AvatarRuntime.clear();
        message = Component.empty();
    }

    private Component modeLabel() {
        return Component.translatable("screen.basismc.mode", modeName(pendingMode));
    }

    private static Component modeName(AvatarDisplayMode mode) {
        return Component.translatable("screen.basismc.mode." + mode.key());
    }

    private Component statusLine() {
        return switch (AvatarRuntime.state()) {
            case NONE -> Component.translatable("screen.basismc.status.none");
            case LOADING -> Component.translatable("screen.basismc.status.loading");
            case READY -> Component.translatable("screen.basismc.status.ready");
            case FAILED -> Component.translatable("screen.basismc.status.failed", AvatarRuntime.failCode());
        };
    }

    private static AvatarDisplayMode next(AvatarDisplayMode mode) {
        for (int i = 0; i < MODES.length; i++) {
            if (MODES[i] == mode) {
                return MODES[(i + 1) % MODES.length];
            }
        }
        return MODES[0];
    }
}
//?}
