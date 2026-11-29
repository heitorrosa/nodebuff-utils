package dev.heitorrosa.nodebuffutils.mixin;

import dev.heitorrosa.nodebuffutils.NodebuffUtilsConfig;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;


// 26.3 has three separate client-side drop paths, all on MultiPlayerGameMode.
// HEAD cancel keeps the client inventory untouched so it cannot desync.
@Mixin(MultiPlayerGameMode.class)
public class LockDropMixin {

    @Inject(method = "dropItem(Lnet/minecraft/client/player/LocalPlayer;Z)V", at = @At("HEAD"), cancellable = true)
    private void nodebuffutils$blockLockedWorldDrop(final LocalPlayer player, final boolean all, final CallbackInfo ci) {
        if (nodebuffutils$isLocked(player.getMainHandItem())) {
            ci.cancel();
        }
    }

    @Inject(method = "handleContainerInput(IIILnet/minecraft/world/inventory/ContainerInput;Lnet/minecraft/world/entity/player/Player;)V", at = @At("HEAD"), cancellable = true)
    private void nodebuffutils$blockLockedGuiThrow(final int slotId, final int button, final int modifier, final ContainerInput input, final Player player, final CallbackInfo ci) {
        if (input == ContainerInput.THROW && nodebuffutils$isLocked(player.containerMenu.getCarried())) {
            ci.cancel();
        }
    }

    @Inject(method = "handleCreativeModeItemDrop(Lnet/minecraft/world/item/ItemStack;)V", at = @At("HEAD"), cancellable = true)
    private void nodebuffutils$blockLockedCreativeTrash(final ItemStack stack, final CallbackInfo ci) {
        if (nodebuffutils$isLocked(stack)) {
            ci.cancel();
        }
    }

    private static boolean nodebuffutils$isLocked(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        Component name = stack.get(DataComponents.CUSTOM_NAME);
        return name != null && NodebuffUtilsConfig.lockedNames.contains(name.getString());
    }
}
