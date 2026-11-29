package dev.heitorrosa.nodebuffutils.client;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.heitorrosa.nodebuffutils.NodebuffUtilsConfig;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;


public final class LockCommands {

    private LockCommands() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> dispatcher.register(
            ClientCommands.literal("lock")
                .then(ClientCommands.literal("list").executes(LockCommands::list))
                .then(ClientCommands.literal("add")
                    .then(ClientCommands.argument("name", StringArgumentType.greedyString())
                        .executes(LockCommands::add)))
                .then(ClientCommands.literal("remove")
                    .then(ClientCommands.argument("name", StringArgumentType.greedyString())
                        .executes(LockCommands::remove)))
        ));
    }

    private static int list(CommandContext<FabricClientCommandSource> context) {
        if (NodebuffUtilsConfig.lockedNames.isEmpty()) {
            context.getSource().sendFeedback(Component.literal("No locked item names."));
        } else {
            context.getSource().sendFeedback(Component.literal("Locked names: " + String.join(", ", NodebuffUtilsConfig.lockedNames)));
        }
        return 1;
    }

    private static int add(CommandContext<FabricClientCommandSource> context) {
        String name = StringArgumentType.getString(context, "name");
        if (!NodebuffUtilsConfig.lockedNames.contains(name)) {
            NodebuffUtilsConfig.lockedNames.add(name);
        }
        NodebuffUtilsConfig.save();
        context.getSource().sendFeedback(Component.literal("Locked item name: " + name));
        return 1;
    }

    private static int remove(CommandContext<FabricClientCommandSource> context) {
        String name = StringArgumentType.getString(context, "name");
        boolean removed = NodebuffUtilsConfig.lockedNames.remove(name);
        NodebuffUtilsConfig.save();
        context.getSource().sendFeedback(Component.literal((removed ? "Unlocked item name: " : "Not locked: ") + name));
        return 1;
    }
}
