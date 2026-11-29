package dev.heitorrosa.nodebuffutils.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

public final class NodeBuffKeys {
    public static final KeyMapping DROP_STACK_MODIFIER = new KeyMapping(
        "key.nodebuffutils.drop_stack_modifier",
        InputConstants.KEY_LCONTROL,
        KeyMapping.Category.register(Identifier.fromNamespaceAndPath("nodebuffutils", "nodebuffutils"))
    );

    private NodeBuffKeys() {
    }
}
