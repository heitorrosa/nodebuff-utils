# Old Eating — deep dive

**Feature 2 of `nodebuff-utils`.** While you hold right-click to eat a stacked food, pressing Q drops items *in real time* instead of being swallowed by the eating state, and the eating slow-down flickers off for an instant on every drop. Implemented by a single `@Inject` at `HEAD` of the 26.3 client drop method that momentarily clears `LocalPlayer.startedUsingItem` — the one field `LocalPlayer.isUsingItem()` reads. All toggleable with `oldEating` (default **ON**).

Tags below: **[FACT]** = directly verified in the mod source or in the real 26.3 jar via `javap -p -c`; **[INFERENCE]** = reasoned from those facts, not observed in game. All paths absolute-from-repo-root; javap from `C:\Users\Administrator\.gradle\caches\fabric-loom\26.3\minecraft-client.jar` (JDK on PATH).

---

## 1. Summary

**[FACT]** `src/main/java/dev/heitorrosa/nodebuffutils/mixin/LocalPlayerMixin.java:14` is `@Mixin(MultiPlayerGameMode.class)` — despite its name, it does **not** mix into `LocalPlayer`; it hooks the class that now owns the client-side drop action. Its only method (`LocalPlayerMixin.java:17-28`) injects at `HEAD` of `MultiPlayerGameMode.dropItem(LocalPlayer, boolean)` and, when the player is eating a stack with more than one item, writes `false` into `LocalPlayer.startedUsingItem` through an `@Accessor` (`LocalPlayerAccessor.java:7-12`).

**[FACT]** The net effect is that, at the moment the vanilla drop runs, `LocalPlayer.isUsingItem()` reports `false` even though the eat is still in progress. **[INFERENCE]** That single lie to the client is what makes the drop register immediately and the slow-down stutter, while the server-driven eat continues uninterrupted.

---

## 2. The problem it solves

**[FACT]** In older Minecraft the "drop while eating" feel was a side effect of input handling: dropping did not tear down the use-item state, so a player could keep eating a stack while Q-spamming drops (`docs/FEATURES.md:34-36`). **[FACT]** 26.3 moved the client drop out of `LocalPlayer.drop(Z)Z` into `MultiPlayerGameMode.dropItem(LocalPlayer, boolean)` — the mod source records this explicitly at `LocalPlayerMixin.java:13`.

**[INFERENCE]** The using-item state now gates or delays the drop path and always applies the eating slow-down, so holding a food and dropping feels "stuck": drops lag or do not register until the eat finishes. Old-Eating restores the old feel by hiding the use state from the client for the duration of each drop, without cancelling the drop or the eat.

---

## 3. Minecraft 26.3 API surface (javap-verified)

**`net.minecraft.client.multiplayer.MultiPlayerGameMode.dropItem(LocalPlayer, boolean)`** — **[FACT]** signature and bytecode (relevant offsets):

- `0: iload_2; 1: ifeq 10; 4: getstatic ServerboundPlayerActionPacket$Action.DROP_ALL_ITEMS; 7: goto 13; 10: getstatic ...Action.DROP_ITEM; 13: astore_3` — picks `DROP_ALL_ITEMS` vs `DROP_ITEM` from the `all` boolean.
- `14: aload_1; 15: invokevirtual LocalPlayer.getInventory(); 18: iload_2; 19: invokevirtual Inventory.removeFromSelected(Z)ItemStack; 22: astore 4` — removes one item (or the whole stack) from the selected slot.
- `24-25: ensureHasSentCarriedItem()`; `28: getfield connection:ClientPacketListener`; `32-46: new ServerboundPlayerActionPacket(action, BlockPos.ZERO, Direction.DOWN)` then `46: ClientPacketListener.send(Packet)` — the actual drop, sent to the server.
- `49: aload 4; 51: invokevirtual ItemStack.isEmpty(); 54: ifne 69`; `57-65: LocalPlayer.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false)` — a swing accompanies a non-empty dropped stack. `69: return`.

**[FACT]** The drop packet is sent unconditionally inside this method; the mod injects *before* offset 0 and never cancels, so vanilla drop behavior is preserved exactly.

**`net.minecraft.client.player.LocalPlayer`** — **[FACT]** fields `private boolean startedUsingItem`, `private InteractionHand usingItemHand`, and the inherited `private ItemStack useItem` (declared in `LivingEntity`). Key methods:

- `public boolean isUsingItem()` — bytecode `0: aload_0; 1: getfield startedUsingItem:Z; 4: ireturn`. **[FACT]** It is a *direct read* of `startedUsingItem`; no other state is consulted. This is the load-bearing fact for the whole feature.
- `startUsingItem(InteractionHand)` — sets `startedUsingItem = true` (`28: putfield #775`) and `usingItemHand` (`33: putfield #778`); `stopUsingItem()` clears `startedUsingItem = false` (`6: putfield #775`).
- `private boolean isSlowDueToUsingItem()` — `1: invokevirtual isUsingItem(); 4: ifeq 33`, then reads `useItem`'s `DataComponents.USE_EFFECTS` → `UseEffects.canSprint()`. **[FACT]** The eating slow-down is computed from `isUsingItem()`.
- Input scaling — `20: invokevirtual isUsingItem(); 23: ifeq 42; ... 35: itemUseSpeedMultiplier()` then `Vec2.scale(...)` at `38`. **[FACT]** Movement input is scaled down while using an item, again via `isUsingItem()`. Call sites of `isSlowDueToUsingItem()` at offsets `359` and `32` gate further slow paths.

**`net.minecraft.world.entity.LivingEntity`** (superclass of `LocalPlayer`) — **[FACT]** `public ItemStack getUseItem()` is `0: aload_0; 1: getfield useItem; 4: areturn`; `public int getUseItemRemainingTicks()` returns `useItemRemaining`. **[FACT]** Neither field is touched by the mod.

**`net.minecraft.world.item.ItemStack`** — **[FACT]** `public ItemUseAnimation getUseAnimation()` and `public int getCount()` exist with those exact names/descriptors.

**`net.minecraft.world.item.ItemUseAnimation`** — **[FACT]** an `Enum` implementing `StringRepresentable`; constants include `NONE`, `EAT`, `DRINK`, `BLOCK`, `BOW`, `CROSSBOW`, ... . `EAT` is a `public static final` enum constant, so `==` comparison in the mod is valid reference identity.

---

## 4. How the mod hooks it

**[FACT]** `LocalPlayerMixin.java:14-15`: `@Mixin(MultiPlayerGameMode.class)`.

**[FACT]** `LocalPlayerMixin.java:17`: `@Inject(method = "dropItem", at = @At("HEAD"))` — runs at the very first instruction of `dropItem`, with **no** `ordinal`, **no** `cancellable`, and a plain `CallbackInfo` (not `CallbackInfoReturnable`).

**[FACT]** `LocalPlayerMixin.java:18` handler signature: `private void nodebuffutils$flickClientUseOffOnDrop(final LocalPlayer player, final boolean all, final CallbackInfo ci)` — Mixin matches the target's `(LocalPlayer, boolean)` parameters plus trailing `CallbackInfo`.

**[FACT]** Line-by-line logic:

1. `19-21`: `if (!NodebuffUtilsConfig.oldEating || all) return;` — disabled feature or whole-stack drop exits before any mutation.
2. `22`: `player.isUsingItem()` — must currently be eating/using (`LocalPlayer.isUsingItem()` → `startedUsingItem`, §3).
3. `23`: `!player.getUseItem().isEmpty()` — the in-use stack must be non-empty.
4. `24`: `player.getUseItem().getUseAnimation() == ItemUseAnimation.EAT` — only food animation qualifies.
5. `25`: `player.getUseItem().getCount() > 1` — the *used* stack must have spare items.
6. `26`: `((LocalPlayerAccessor) player).nodebuffutils$setStartedUsingItem(false)` — casts the target player to the accessor interface and clears the flag.

**[FACT]** `LocalPlayerAccessor.java:7` `@Mixin(LocalPlayer.class)`, `:10` `@Accessor("startedUsingItem")`, `:11` `void nodebuffutils$setStartedUsingItem(boolean value);`. Mixin generates a field setter whose name matches the annotated field exactly; javap confirms `startedUsingItem` exists as a private `boolean` on `LocalPlayer`, so the accessor target is valid.

---

## 5. Injection / execution flow

**[FACT]** Sequence per Q-drop while eating:

1. Client input dispatch calls `MultiPlayerGameMode.dropItem(player, all)`.
2. **Before** vanilla offset 0, the injected handler runs (`@At("HEAD")`, §4).
3. Guards pass (oldEating on, `all == false`, using item, non-empty EAT stack with `count > 1`) → `startedUsingItem` is set `false`.
4. Vanilla `dropItem` body then executes unchanged: remove from selected slot → send `ServerboundPlayerActionPacket(DROP_ITEM/DROP_ALL_ITEMS, BlockPos.ZERO, DOWN)` → swing (`MultiPlayerGameMode.dropItem`, offsets `0-69`).

**[FACT]** From step 4 onward, `LocalPlayer.isUsingItem()` returns `false` (§3), so `isSlowDueToUsingItem()` and the input-scaling branch both see "not using".

**[INFERENCE]** Consequences the feature is designed for:

- **Drops register in real time:** the using-item state no longer masks/defers the drop input while `dropItem` runs, so each Q press produces its own packet instead of being absorbed into the eat.
- **Slow-down flickers off:** `isSlowDueToUsingItem()` and `itemUseSpeedMultiplier()` are consulted on the following input/tick calculations; with the flag cleared they report normal speed for that window, producing the small speed jitters the README describes (`README.md:6`).
- **Eating continues:** the mod writes only `startedUsingItem`; `useItem`, `useItemRemaining`, `usingItemHand` and the server's authoritative use action are untouched, and the very next use/tick re-entry calls `startUsingItem()` (which sets `startedUsingItem = true` again at `28: putfield`), so the eat resumes. The flicker is therefore per-drop and self-healing, not a permanent stop.

**[FACT]** The hook fires on every invocation of `dropItem` (world Q drop). It does **not** cover GUI drag-out (`handleContainerInput`, `ContainerInput.THROW`) or creative trash (`handleCreativeModeItemDrop`) — those are separate paths cancelled by `LockDropMixin` (`docs/FEATURES.md:80`).

---

## 6. Config and user-facing controls

**[FACT]** `NodebuffUtilsConfig.java:20`: `public static boolean oldEating = true;` — default **ON**.

**[FACT]** JSON key `oldEating` in `config/nodebuff-utils.json` (path at `NodebuffUtilsConfig.java:18`, resolved via `FabricLoader.getConfigDir()`). `load()` reads it only when present and boolean (`:34-36`, `hasBoolean` at `:65-67`); `save()` writes it at `:75`. Missing/malformed file → defaults (I/O exceptions swallowed, `:61`, `:89`).

**[FACT]** Config screen: `Mod Menu → nodebuff-utils → Config`, first checkbox, keyed `screen.nodebuffutils.old_eating` → label **"Old Eating"** (`src/main/resources/assets/nodebuffutils/lang/en_us.json:3`). Built at `NodebuffUtilsScreen.java:21-28`; `onValueChange` sets `oldEating` and calls `save()` immediately (`:24-27`).

**[FACT]** No keybind or command is associated with this feature (feature 7 owns the only keybind, `docs/FEATURES.md:88`).

---

## 7. Edge cases, version notes, caveats

- **[FACT] `all == true` is skipped** (`LocalPlayerMixin.java:19`). `all` selects `DROP_ALL_ITEMS` (`MultiPlayerGameMode.dropItem` offset `4`); whole-stack drops are a single event, so no per-drop flicker is needed. **[INFERENCE]** This also avoids interfering with the Drop Stack Modifier (Ctrl+Q, `docs/FEATURES.md:82-90`), which sets `all`.
- **[FACT] `count > 1` guard** (`LocalPlayerMixin.java:25`) means a single remaining food is excluded. **[INFERENCE]** Dropping your last item ends the eat naturally; clearing the flag there could let the client restart a use on an empty/half-consumed stack and is unnecessary.
- **[FACT] `EAT`-only guard** (`LocalPlayerMixin.java:24`); `DRINK`, `BLOCK`, `BOW`, etc. are not affected. **[INFERENCE]** The feature targets the old *eating* feel specifically; potions/blocks keep vanilla drop behavior.
- **[FACT] Cancellation-free:** no `ci.cancel()`; the handler only mutates one flag, so the drop packet and swing always happen.
- **[FACT] Version-specific:** the hook targets 26.3's `MultiPlayerGameMode.dropItem`. `docs/FEATURES.md:36` and `LocalPlayerMixin.java:13` note the 26.3 move from `LocalPlayer.drop(Z)Z`. On versions where the drop lives on `LocalPlayer`, this mixin target would not resolve. **[INFERENCE]** The `@Accessor("startedUsingItem")` and `getUseAnimation()` symbols are likewise 26.3-specific and would need re-verification on a version bump.
- **[INFERENCE] No in-game runtime test** was performed for this doc (no build/game launch permitted); all behavioral descriptions are reasoned from the verified bytecode and source. **[FACT]** observable feel is asserted by `README.md:6` and `docs/FEATURES.md:34-40`.
- **[INFERENCE] Server authority:** because only client state is changed, a server that resends the use state can override the flicker; the server still sees a normal eat.

---

## 8. Source references

- `src/main/java/dev/heitorrosa/nodebuffutils/mixin/LocalPlayerMixin.java:13-28` — mixin target, `@Inject` at `HEAD` of `dropItem`, guards, accessor call.
- `src/main/java/dev/heitorrosa/nodebuffutils/mixin/LocalPlayerAccessor.java:7-12` — `@Mixin(LocalPlayer)` + `@Accessor("startedUsingItem")` setter.
- `src/main/java/dev/heitorrosa/nodebuffutils/NodebuffUtilsConfig.java:18,20,34-36,65-67,75` — config path, default, load/save.
- `src/main/java/dev/heitorrosa/nodebuffutils/client/NodebuffUtilsScreen.java:21-28`; `src/main/resources/assets/nodebuffutils/lang/en_us.json:3` — checkbox + label.
- `docs/FEATURES.md:32-40` — feature 2 summary; `docs/FEATURES.md:80,82-90` — related drop paths / keybind. `docs/click-on-down-older-mc-diff.md` — older-MC input context. `README.md:6`.
- Javap'd MC classes (all `javap -p -c -classpath <26.3 client jar>`): `net.minecraft.client.multiplayer.MultiPlayerGameMode` (`dropItem`, offsets `0-69`), `net.minecraft.client.player.LocalPlayer` (`isUsingItem`, `startUsingItem`, `stopUsingItem`, `isSlowDueToUsingItem`, `itemUseSpeedMultiplier`, input-scaling call sites), `net.minecraft.world.entity.LivingEntity` (`getUseItem`, `getUseItemRemainingTicks`), `net.minecraft.world.item.ItemStack` (`getUseAnimation`, `getCount`), `net.minecraft.world.item.ItemUseAnimation` (`EAT` constant).
