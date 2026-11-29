package dev.heitorrosa.nodebuffutils.mixin;

import dev.heitorrosa.nodebuffutils.NodebuffUtilsConfig;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;


// 26.3 SDL3 can drop an external autoclicker's attack click; a rising edge on isDown still registers it.
@Mixin(Minecraft.class)
public class ClickDownMixin {

    @Shadow
    private Options options;

    private boolean nodebuffutils$prevAttackDown;

    @Redirect(method = "handleKeybinds", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/KeyMapping;consumeClick()Z"))
    private boolean nodebuffutils$clickOnDown(KeyMapping instance) {
        boolean down = instance.isDown();
        if (NodebuffUtilsConfig.clickOnDown && instance == this.options.keyAttack) {
            boolean edge = down && !this.nodebuffutils$prevAttackDown;
            this.nodebuffutils$prevAttackDown = down;
            return edge;
        }
        return instance.consumeClick();
    }
}
