package dev.heitorrosa.nodebuffutils.client;

import dev.heitorrosa.nodebuffutils.NodebuffUtilsConfig;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;

public class NodebuffUtilsClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        NodebuffUtilsConfig.load();
        SdlDedupePatch.apply();
        LockCommands.register();
        KeyMappingHelper.registerKeyMapping(NodeBuffKeys.DROP_STACK_MODIFIER);
    }
}
