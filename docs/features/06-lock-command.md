# Feature 6 — `/lock` (protected item names)

`/lock` is a **client-side** command that stops the player dropping an item whose *exact* custom display name is on a configured list. It combines a Brigadier command tree (`LockCommands.java`) with three cancellable Mixin injects on `MultiPlayerGameMode` (`LockDropMixin.java`) covering all three 26.3 client-side drop paths: world Q-drop, GUI drag-out of the carried stack, and creative-mode trash. Every claim below is a **FACT** verified in source or with `javap` unless explicitly labelled **INFERENCE**. Cross-reference: [FEATURES.md feature 6](../FEATURES.md#6-lock).

## 2. The problem it solves

On Minecraft Java 26.3 all drop actions are initiated client-side in `net.minecraft.client.multiplayer.MultiPlayerGameMode`: the client both mutates its own inventory and sends a serverbound packet. A mis-click of **Q**, a drag of the cursor stack out of a GUI, or a click in the creative trash slot can therefore discard a valuable named item before the player notices. `/lock` gives a purely local safety net: name-based protection that intercepts all three actions *before* vanilla does anything. **INFERENCE** (motivation, not machine-verifiable): this is aimed at PvP/server play where a single accidental drop is unrecoverable. The feature is entirely client-side — no server plugin and no protocol changes are involved.

## 3. Minecraft 26.3 API surface (javap-verified)

Method: `javap -p -c -classpath <jar> <class>`, using the real 26.3 client jar `C:\Users\Administrator\.gradle\caches\fabric-loom\26.3\minecraft-client.jar`, plus `fabric-command-api-v2-3.1.2+fcdff87f5d.jar` for the Fabric classes.

**`net.minecraft.client.multiplayer.MultiPlayerGameMode`** — FACT (javap confirms all three signatures the mixin targets):

- `public void dropItem(net.minecraft.client.player.LocalPlayer, boolean)` — world drop. Bytecode: offsets `0–13` select `ServerboundPlayerActionPacket$Action.DROP_ALL_ITEMS` vs `DROP_ITEM` from the boolean; `14–22` call `LocalPlayer.getInventory()` then `Inventory.removeFromSelected(Z)` — this is the **local inventory mutation**; `24–46` call `ensureHasSentCarriedItem()` and send a `ServerboundPlayerActionPacket` at offset `46`; `49–68` swing the main hand if the returned stack is non-empty. A HEAD cancel prevents both the removal and the packet.
- `public void handleContainerInput(int, int, int, net.minecraft.world.inventory.ContainerInput, net.minecraft.world.entity.player.Player)` — GUI click. Bytecode: `7–39` reject a mismatched `containerId` (logs "Ignoring click in mismatching container…") and `return`; `40–108` snapshot every `Slot.getItem()` into a list; `109–117` call `AbstractContainerMenu.clicked(IILContainerInput;Player)V` — the **local menu mutation**; `120–205` build a changed-slot diff with `HashedStack.create`; `223–258` send a `ServerboundContainerClickPacket`. A HEAD cancel stops before `clicked()` and before the packet.
- `public void handleCreativeModeItemDrop(net.minecraft.world.item.ItemStack)` — creative trash. Bytecode: `0–37` compute `boolean` = (current screen `instanceof AbstractContainerScreen` && !(`CreativeModeInventoryScreen`)); `38–48` require `LocalPlayer.hasInfiniteMaterials()` (creative) and that flag be false; `55–59` require a non-empty stack; `62–76` feature-flag check via `ClientPacketListener.isFeatureEnabled`; `79–95` send `ServerboundSetCreativeModeSlotPacket(-1, stack)` (slot `-1` = trash); `95–105` increment `LocalPlayer.getDropSpamThrottler()`. A HEAD cancel skips all of it.

**`net.minecraft.world.inventory.ContainerInput`** — FACT (javap): `public final class … extends Enum`, constants `PICKUP, QUICK_MOVE, SWAP, CLONE, THROW, QUICK_CRAFT, PICKUP_ALL`; `public int id()`. Static-init bytecode shows `THROW` created with `iconst_4` at offset `62` and `putstatic THROW` at `67` → **ordinal and protocol id 4**. The mixin compares by reference (`== THROW`), never by ordinal.

**`net.minecraft.core.component.DataComponents`** — FACT (javap): `public static final DataComponentType<Component> CUSTOM_NAME` — the component holding a stack's explicit custom name.

**`net.minecraft.network.chat.Component`** — FACT (javap): `public default String getString()`; bytecode `0: aload_0; 1: invokespecial FormattedText.getString(); 4: areturn` — it flattens the component to **plain text**, discarding colour/style. (There is also `getString(int maxLength)`.) The mod uses this deliberately instead of `ItemStack.getHoverName()` (javap: `public Component getHoverName()`), which *falls back to the item's translated name* when no custom name exists and returns a `Component` rather than a `String`.

**`net.minecraft.world.item.ItemStack`** — FACT (javap): `isEmpty()`, `getHoverName()`, plus the generic accessor `get(DataComponentType<T>)` used at `LockDropMixin.java:47`.

**Fabric v2 client commands** — FACT (javap on `fabric-command-api-v2`):

- `ClientCommands.literal(String) → LiteralArgumentBuilder<FabricClientCommandSource>` (bytecode delegates to Brigadier `LiteralArgumentBuilder.literal`); `ClientCommands.argument(String, ArgumentType<T>) → RequiredArgumentBuilder<FabricClientCommandSource,T>` (delegates to `RequiredArgumentBuilder.argument`); `getActiveDispatcher() → CommandDispatcher<FabricClientCommandSource>`; `refreshCommandCompletions()`.
- `ClientCommandRegistrationCallback` — interface with `static final Event<ClientCommandRegistrationCallback> EVENT` and `register(CommandDispatcher<FabricClientCommandSource>, CommandBuildContext)`.
- `FabricClientCommandSource extends SharedSuggestionProvider` — `sendFeedback(Component)`, `sendError(Component)`, `getClient()`, `getPlayer()`, `getLevel()`, `attended()`, etc.
- **INFERENCE**: 26.3 removed the old **v1** `ClientCommandManager`; the mod uses the **v2** API (`net.fabricmc.fabric.api.client.command.v2.*`). The jar confirms v2 exists but cannot by itself prove v1's absence.

## 4. How the mod hooks it

**Command registration — `LockCommands.register()` (`:17–28`).** FACT: `ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> dispatcher.register(…))` adds a listener to the Fabric event; `NodebuffUtilsClient.onInitializeClient()` calls it at `NodebuffUtilsClient.java:13`, right after `NodebuffUtilsConfig.load()` at `:11`. The tree is `literal("lock")` with three children:

- `list` → `.executes(LockCommands::list)` (`:20`);
- `add` → `argument("name", StringArgumentType.greedyString())` → `::add` (`:21–23`);
- `remove` → `argument("name", StringArgumentType.greedyString())` → `::remove` (`:24–26`).

`greedyString` consumes the whole remaining tail, so names may contain spaces. **INFERENCE**: the callback is invoked by Fabric when the client dispatcher is built (on client join / command refresh), not at `register()` time — the jar exposes `EVENT` and `register(…)` but not the timing.

**Handlers.** `list` (`:30–37`) sends `"No locked item names."` if `lockedNames.isEmpty()`, else `"Locked names: " + String.join(", ", lockedNames)`, via `context.getSource().sendFeedback(Component.literal(…))`. `add` (`:39–47`) reads `StringArgumentType.getString(context,"name")`, adds it only if not already present (no duplicates), then **always** calls `NodebuffUtilsConfig.save()` and reports `"Locked item name: <name>"`. `remove` (`:49–55`) calls `lockedNames.remove(name)`, **always** saves, and reports either `"Unlocked item name: …"` or `"Not locked: …"` per the boolean. All three return `1` (success).

**Drop interception — `LockDropMixin` (`:19–50`).** FACT: `@Mixin(MultiPlayerGameMode.class)`; listed as a **client** mixin at `nodebuffutils.mixins.json:12`, with `"required": true` and `defaultRequire: 1` (`:2,:16`) so a failed inject crashes rather than silently passing. Three handlers, all `@Inject(..., at = @At("HEAD"), cancellable = true)`, no `ordinal` (HEAD is unambiguous), each with `CallbackInfo`:

- `:22–27` `nodebuffutils$blockLockedWorldDrop(LocalPlayer, boolean, CallbackInfo)` targets `dropItem(Lnet/minecraft/client/player/LocalPlayer;Z)V`; cancels if `isLocked(player.getMainHandItem())`.
- `:29–34` `nodebuffutils$blockLockedGuiThrow(int, int, int, ContainerInput, Player, CallbackInfo)` targets `handleContainerInput(IILnet/minecraft/world/inventory/ContainerInput;Lnet/minecraft/world/entity/player/Player;)V`; cancels only when `input == ContainerInput.THROW` **and** `isLocked(player.containerMenu.getCarried())`. FACT: `Player.containerMenu` is real (bytecode offset `2` of `handleContainerInput` reads it); `getCarried()` is javap-confirmed on `AbstractContainerMenu`.
- `:36–41` `nodebuffutils$blockLockedCreativeTrash(ItemStack, CallbackInfo)` targets `handleCreativeModeItemDrop(Lnet/minecraft/world/item/ItemStack;)V`; cancels if `isLocked(stack)`.

**Matcher — `nodebuffutils$isLocked(ItemStack)` (`:43–49`).** FACT: returns `false` for null/empty stacks; else `Component name = stack.get(DataComponents.CUSTOM_NAME)` and returns `name != null && NodebuffUtilsConfig.lockedNames.contains(name.getString())`. Exact `List.contains` equality on the plain-text form — **not** substring, **not** case-insensitive, **not** hover name.

## 5. Injection / execution flow

1. Client init: config loads (`NodebuffUtilsClient.java:11`), listener registers (`:13`).
2. Fabric builds the client dispatcher and the listener adds `/lock …`. Typing `/lock add Sword` resolves `greedyString` to `"Sword"`, mutates the static `lockedNames` list and writes `config/nodebuff-utils.json` via `save()`.
3. **Q pressed** → vanilla calls `dropItem(player, all)`. Mixin HEAD runs first, checks `getMainHandItem()`. If locked → `ci.cancel()`: return before `Inventory.removeFromSelected(Z)` (offset `14–22`), before the `ServerboundPlayerActionPacket` (offset `46`), and before the swing (`49–68`). Client inventory is unchanged.
4. **GUI drag-out** → vanilla calls `handleContainerInput(...)`. HEAD checks `input == ContainerInput.THROW` and `player.containerMenu.getCarried()`. If locked → cancel before `AbstractContainerMenu.clicked()` (`109–117`) and before the `ServerboundContainerClickPacket` (`223–258`).
5. **Creative trash** → vanilla calls `handleCreativeModeItemDrop(stack)`. HEAD checks the stack; if locked → cancel before `ServerboundSetCreativeModeSlotPacket(-1, stack)` (`79–95`) and before the throttler increment.
6. If the name is not locked, all three handlers fall through and vanilla proceeds unchanged — zero normal-play impact.

**Why HEAD cancel avoids desync — FACT + reasoning.** Vanilla mutates client-side inventory/menu *and* sends the matching packet inside these methods. `ci.cancel()` at HEAD returns before both, so client and server state both stay untouched and consistent. A later cancel (after `removeFromSelected`) would strip the item locally but suppress the server packet — the server would still think the item is held, producing the classic client/server inventory desync. **INFERENCE**: this is the design intent behind `HEAD` and the comment at `LockDropMixin.java:17–18`.

## 6. Config and user-facing controls

`NodebuffUtilsConfig.java:25` declares `public static final List<String> lockedNames = new ArrayList<>();` — **JSON key `lockedNames`, default `[]`**. `load()` (`:49–59`) only clears/repopulates the list when the JSON value is an array of string primitives (`isJsonArray` at `:69–71`); `save()` (`:73–91`, names at `:80–86`) serializes it back with the other fields. There is **no checkbox** for this feature — the Mod Menu screen exposes only the five booleans ([FEATURES.md](../FEATURES.md#configuration)); names are managed exclusively through `/lock list|add|remove`. I/O exceptions are swallowed (`:61,:89`).

## 7. Edge cases, version notes, caveats

- **Exact plain-text match**: matching uses `getString()`, so colour/style codes are stripped — `§cSword` typed via `/lock add` (literal text) will not match a component whose visible text is "Sword" with red style, and vice versa. No `getHoverName()` fallback, so an unrenamed item can never be locked accidentally. FACT from `Component.getString()` bytecode + `LockDropMixin.java:47–48`.
- **Only these three paths**: other disappearance routes (server-side commands, crafting, non-THROW container clicks) are not intercepted. **INFERENCE** from the inject list — no other injects exist in source.
- **Creative path is conditional**: vanilla only sends the trash packet in creative (`hasInfiniteMaterials`) and inside a non-`CreativeModeInventoryScreen` container screen; the mixin guards only on name, so it never fires where vanilla would ignore it anyway. FACT (bytecode offsets above).
- **Version specifics**: 26.3 consolidated drop logic onto `MultiPlayerGameMode` (all three targets are there, not `LocalPlayer.drop` as in older versions) and uses Fabric **v2** client commands instead of the removed v1 `ClientCommandManager`. **INFERENCE** where the jar proves presence, not historical removal.
- **No-op writes**: `add` of an existing name and `remove` of a non-listed name still call `save()` — harmless but a redundant disk write. FACT (`LockCommands.java:41–44, 51–52`).
- **Not tested in-game**: no build/game launch was permitted for this task; the API surface is javap-verified, runtime behaviour is source-reasoned. **INFERENCE/caveat**.

## 8. Source references

- Mod source: `src/main/java/dev/heitorrosa/nodebuffutils/client/LockCommands.java:17–55`; `src/main/java/dev/heitorrosa/nodebuffutils/mixin/LockDropMixin.java:19–49`; `src/main/java/dev/heitorrosa/nodebuffutils/client/NodebuffUtilsClient.java:11–13`; `src/main/java/dev/heitorrosa/nodebuffutils/NodebuffUtilsConfig.java:25,49–59,73–91`; `src/main/resources/nodebuffutils.mixins.json:2,5–16`.
- Javap'd MC classes (26.3 `minecraft-client.jar`): `net.minecraft.client.multiplayer.MultiPlayerGameMode` (`dropItem`, `handleContainerInput`, `handleCreativeModeItemDrop`); `net.minecraft.world.inventory.ContainerInput` (`THROW`); `net.minecraft.core.component.DataComponents.CUSTOM_NAME`; `net.minecraft.network.chat.Component.getString()`; `net.minecraft.world.item.ItemStack` (`isEmpty`, `getHoverName`).
- Javap'd Fabric classes (`fabric-command-api-v2`): `ClientCommands`, `ClientCommandRegistrationCallback`, `FabricClientCommandSource` (all in package `net.fabricmc.fabric.api.client.command.v2`).
