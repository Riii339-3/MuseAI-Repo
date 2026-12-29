//? if <26.1 {
package io.github.riiimc.basismc.mixin;

import io.github.riiimc.basismc.client.BeeFileScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** タイトル画面に BEE を開くボタンを足す入口。 */
@Mixin(TitleScreen.class)
public abstract class TitleScreenBeeMixin extends Screen {

    protected TitleScreenBeeMixin(Component title) {
        super(title);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void basismc$beeButton(CallbackInfo ci) {
        addRenderableWidget(Button.builder(
                        Component.literal("BasisMC: BEEを開く…"),
                        button -> Minecraft.getInstance().setScreen(new BeeFileScreen(this)))
                .bounds(8, this.height - 24, 140, 20)
                .build());
    }
}
//?}
