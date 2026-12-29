//? if <26.1 {
package io.github.riiimc.basismc.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/** 入力値を伏せ字（●）で表示する入力欄。 */
public final class PasswordEditBox extends EditBox {

    public PasswordEditBox(Font font, int x, int y, int width, int height, Component message) {
        super(font, x, y, width, height, message);
    }

    @Override
    public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int left = getX();
        int top = getY();
        int right = left + getWidth();
        int bottom = top + getHeight();
        graphics.fill(left, top, right, bottom, 0xFF000000);
        int border = isFocused() ? 0xFFFFFFFF : 0xFFA0A0A0;
        graphics.fill(left, top, right, top + 1, border);
        graphics.fill(left, bottom - 1, right, bottom, border);
        graphics.fill(left, top, left + 1, bottom, border);
        graphics.fill(right - 1, top, right, bottom, border);

        Font font = Minecraft.getInstance().font;
        String dots = "●".repeat(getValue().length());
        int textY = top + (getHeight() - 8) / 2;
        graphics.enableScissor(left + 1, top + 1, right - 1, bottom - 1);
        graphics.drawString(font, dots, left + 4, textY, 0xE0E0E0);
        graphics.disableScissor();
        if (isFocused() && System.currentTimeMillis() / 500 % 2 == 0) {
            int cursorX = left + 4 + Math.min(font.width(dots), getWidth() - 8);
            graphics.fill(cursorX, top + 4, cursorX + 1, bottom - 4, 0xFFFFFFFF);
        }
    }
}
//?}
