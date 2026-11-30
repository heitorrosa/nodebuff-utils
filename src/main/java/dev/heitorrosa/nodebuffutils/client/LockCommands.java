package dev.heitorrosa.nodebuffutils.client;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dev.heitorrosa.nodebuffutils.NodebuffUtilsConfig;
import java.util.LinkedHashSet;
import java.util.Set;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;


public final class LockCommands {

    private static final SuggestionProvider<FabricClientCommandSource> LOCKED_NAMES =
        (context, builder) -> SharedSuggestionProvider.suggest(NodebuffUtilsConfig.lockedNames, builder);

    private static final SuggestionProvider<FabricClientCommandSource> INVENTORY_CUSTOM_NAMES =
        (context, builder) -> {
            LocalPlayer player = Minecraft.getInstance().player;
            if (player == null) {
                return builder.buildFuture();
            }
            Set<String> names = new LinkedHashSet<>();
            Inventory inventory = player.getInventory();
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                ItemStack stack = inventory.getItem(i);
                if (stack.isEmpty()) {
                    continue;
                }
                Component name = stack.get(DataComponents.CUSTOM_NAME);
                if (name != null && !name.getString().isEmpty()) {
                    names.add(name.getString());
                }
            }
            return SharedSuggestionProvider.suggest(names, builder);
        };

    private LockCommands() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> dispatcher.register(
            ClientCommands.literal("lock")
                .then(ClientCommands.literal("list").executes(LockCommands::list))
                .then(ClientCommands.literal("add")
                    .then(ClientCommands.argument("name", StringArgumentType.greedyString())
                        .suggests(INVENTORY_CUSTOM_NAMES)
                        .executes(LockCommands::add)))
                .then(ClientCommands.literal("remove")
                    .then(ClientCommands.argument("name", StringArgumentType.greedyString())
                        .suggests(LOCKED_NAMES)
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
