# Item Use Priority — deep dive

> Feature 1 of [../FEATURES.md](../FEATURES.md). **FACT** = verified against repo source at HEAD `f470f87` and/or `javap -p -c` on the real 26.3 client jar (`~/.gradle/caches/fabric-loom/26.3/minecraft-client.jar`). **INFERENCE** = reasoned, not verifiable from source + bytecode alone (no game launch/build was permitted for this task).

## 1. Summary

**FACT** `itemUsePriority` (default `true`) lets a deliberate right-click start using the held item (drinking a potion, eating, shielding) even while the player is mid-mining — i.e. while `MultiPlayerGameMode.isDestroying()` is `true`. **FACT** The whole feature lives in `src/main/java/dev/heitorrosa/nodebuffutils/mixin/MinecraftMixin.java` and uses two injectors into `Minecraft`: a MixinExtras `@ModifyExpressionValue` that forces the `isDestroying()` expression to `false` inside `Minecraft.startUseItem()`, and a `@Redirect` that suppresses the *hold-repeat* `Minecraft.startUseItem()` call inside `Minecraft.handleKeybinds()`. **INFERENCE** The net effect is that the explicit click wins over the swing, while holding right-click does not auto-spam item use on top of mining.

## 2. The problem it solves

**FACT** In 26.3, `Minecraft.startUseItem()` opens with a hard gate (bytecode offsets `0–10`, `Minecraft.startUseItem`):

```
 0: aload_0
 1: getfield      gameMode : MultiPlayerGameMode
 4: invokevirtual MultiPlayerGameMode.isDestroying:()Z
 7: ifeq          11
10: return
```

So while a block break is in progress the use-item routine returns before it can set `rightClickDelay` or reach `MultiPlayerGameMode.useItem(...)`. **FACT** The mining state is owned by `MultiPlayerGameMode`: `private boolean isDestroying;` (field #210) is set on `startDestroyBlock`/`continueDestroyBlock` and cleared in `stopDestroyBlock()` (`MultiPlayerGameMode.stopDestroyBlock`, offsets `91–93`: `iconst_0; putfield isDestroying`). **FACT** `Minecraft.handleKeybinds()` drives that state — the attack branch calls `MultiPlayerGameMode.stopDestroyBlock` (offset 43), `continueDestroyBlock` (offset 124), `startDestroyBlock` (offset 326). **FACT** Lifecycle of the field (`MultiPlayerGameMode`): `startDestroyBlock(BlockPos, Direction)` and `continueDestroyBlock(BlockPos, Direction)` set `#210` true (the predictive lambda `lambda$startDestroyBlock$1` writes it at offset 90; `continueDestroyBlock` writes it at offsets 162 and 247), while `stopDestroyBlock()` clears it. **FACT** `isDestroying()` (`MultiPlayerGameMode.isDestroying`, line 1383 of the javap dump) is a plain getter — `aload_0; getfield #210; ireturn` — with no side effects, so both mod handlers can call it cheaply and repeatedly.

**FACT (from docs/FEATURES.md:26)** The mod's stated rationale is PvP: when you are punching/holding mine, you want the potion to win over the swing. **INFERENCE** Without the second hook below, merely defeating the gate would let a *held* right-click repeatedly start using the item every 4 ticks while mining, which is not the intended "one deliberate click wins" behaviour.

## 3. Minecraft 26.3 API surface (javap evidence)

All members below are **FACT** from `javap -p -c` on `minecraft-client.jar`.

- `net.minecraft.client.Minecraft.gameMode` — `public net.minecraft.client.multiplayer.MultiPlayerGameMode gameMode;` (field #2876). The mod shadows it as `private` (`MinecraftMixin.java:19-20`); a narrower shadow of a public field is legal in Mixin. **FACT** Every relevant call site reads this field via `getfield #2876`.
- `net.minecraft.client.Minecraft.startUseItem()` — `private void startUseItem()` (declares no args, returns `void`). Bytecode map: `0–10` destroying gate; `11–13` `rightClickDelay = 4` (`iconst_4; putfield #3053`); `16–26` early return if `LocalPlayer.isHandsBusy()`; `28–40` null `hitResult` → `LOGGER.warn`; `45` loop over `InteractionHand.values()`; `70` `LocalPlayer.getItemInHand(hand)`; `84` `ItemStack.isItemEnabled(...)`; `93` `ItemStack.getInteractAnimation()`; `102–118` `hitResult` type switch; `199` `MultiPlayerGameMode.interact(Player, Entity, EntityHitResult, InteractionHand)` (entity branch); `274` `MultiPlayerGameMode.useItemOn(LocalPlayer, InteractionHand, BlockHitResult)` (block branch); `385` `MultiPlayerGameMode.useItem(Player, InteractionHand)` (fallback); `363/375` `LocalPlayer.itemUsed(InteractionHand)`. **FACT** `private int rightClickDelay;` exists (field #3053) and is the hold-repeat throttle read in `handleKeybinds` at offset 661.
- `net.minecraft.client.Minecraft.handleKeybinds()` — `private void handleKeybinds()`. It contains exactly **two** `invokevirtual Minecraft.startUseItem:()V` instructions: offset **582** inside the `Options.keyUse.consumeClick()` branch (`575` consumeClick, `578` ifeq), and offset **678** inside the hold-repeat branch `Options.keyUse.isDown()` (654) `&& rightClickDelay == 0` (661) `&& !LocalPlayer.isUsingItem()` (671). Also relevant: offset `424–430` `Options.keyDrop.consumeClick()` and offset `444–455` `gameMode.dropItem(LocalPlayer, hasControlDown())`.
- `net.minecraft.client.Minecraft.hasControlDown()` — `public boolean hasControlDown()`, checks `InputConstants.isKeyDown(224)` (left Ctrl) then `228` (right Ctrl). Adjacent to this feature only as the unrelated drop-stack hook.
- `net.minecraft.client.multiplayer.MultiPlayerGameMode.isDestroying()` — `public boolean isDestroying()`; body is `0: aload_0; 1: getfield #210 (isDestroying); 4: ireturn`. Other touched members: `startDestroyBlock(BlockPos, Direction)`, `continueDestroyBlock(BlockPos, Direction)`, `stopDestroyBlock()`, `useItemOn(...)`, `useItem(...)`, `interact(...)`, `releaseUsingItem(Player)`, `dropItem(LocalPlayer, boolean)`.

**FACT** The two call sites, verbatim from `javap` (`Minecraft.handleKeybinds`):

```
568: aload_0
569: getfield      options : Options
572: getfield      Options.keyUse : KeyMapping
575: invokevirtual KeyMapping.consumeClick:()Z      // single-click path (ordinal 0)
578: ifeq          588
581: aload_0
582: invokevirtual Minecraft.startUseItem:()V       // ORDINAL 0 — not hooked
585: goto          568

647: aload_0
648: getfield      options : Options
651: getfield      Options.keyUse : KeyMapping
654: invokevirtual KeyMapping.isDown:()Z            // held
657: ifeq          681
660: aload_0
661: getfield      rightClickDelay : I             // throttle must be 0
664: ifne          681
667: aload_0
668: getfield      player : LocalPlayer
671: invokevirtual LocalPlayer.isUsingItem:()Z      // not already using
674: ifne          681
677: aload_0
678: invokevirtual Minecraft.startUseItem:()V       // ORDINAL 1 — redirected
681: ...
```

**FACT** `Minecraft.tick()` decrements `rightClickDelay` once per tick when positive (offsets `35–48`: `getfield #3053; ifle 51; ... isub; putfield #3053`) and calls `handleKeybinds()` at offset `174`. This is the vanilla hold-repeat throttle the second hook intentionally leaves in place.

## 4. How the mod hooks it

All line refs are `src/main/java/dev/heitorrosa/nodebuffutils/mixin/MinecraftMixin.java`.

1. **Gate override — `@ModifyExpressionValue` (lines 26–32).** The mixin is on `Minecraft.class` (line 16). `@Definition(id="gameMode", field="Lnet/minecraft/client/Minecraft;gameMode:Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;")` and `@Definition(id="isDestroying", method="Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;isDestroying()Z")` bind the two identifiers; `@Expression("this.gameMode.isDestroying()")` selects the expression; `@ModifyExpressionValue(method="startUseItem", at=@At("MIXINEXTRAS:EXPRESSION"))` targets it. Handler `nodebuffutils$ignoreDestroying(final boolean original)` returns `NodebuffUtilsConfig.itemUsePriority ? false : original;`. **FACT** The expression exists verbatim in the target bytecode (offsets `1–7` above); **INFERENCE** that MixinExtras resolves it to the boolean produced at offset 4 and consumed by `ifeq` at 7 (this is how `@Expression` matches, but it was not run in-game).
2. **Hold-repeat gate — `@Redirect` (lines 34–42).** `@Redirect(method="handleKeybinds", at=@At(value="INVOKE", target="Lnet/minecraft/client/Minecraft;startUseItem()V", ordinal=1))`. Handler `nodebuffutils$noHoldRepeatWhileDestroying(final Minecraft instance)` calls `this.startUseItem()` only when `!NodebuffUtilsConfig.itemUsePriority || !this.gameMode.isDestroying()`. **FACT** `ordinal=1` is the second invoke, the hold-repeat call at offset 678 (verified: only two invokes exist in `handleKeybinds`). The handler's `Minecraft instance` parameter is the receiver operand of that invoke (`aload_0` at offset 677); the shadowed `startUseItem()` (lines 22–24) is invoked on `this`.
3. **Neighbour, not this feature (lines 44–50):** a separate `@ModifyExpressionValue` replaces the single `Minecraft.hasControlDown()` in `handleKeybinds` with `NodeBuffKeys.DROP_STACK_MODIFIER.isDown()` — feature 7, not item-use priority.

## 5. Injection / execution flow

Step by step for one game tick with `itemUsePriority = true`:

1. **FACT** `Minecraft.handleKeybinds()` reaches the attack branch; holding left-click calls `MultiPlayerGameMode.continueDestroyBlock/startDestroyBlock`, setting `isDestroying = true`.
2. **FACT** Deliberate right-click: `keyUse.consumeClick()` (offset 575) is true → vanilla calls `startUseItem()` (offset 582, ordinal 0, *not* redirected).
3. **FACT** Inside `Minecraft.startUseItem()`, the `isDestroying()` result is replaced by the handler (§4.1) with `false`, so `ifeq 11` is taken and the `return` at offset 10 is skipped. **INFERENCE** Execution then continues normally: `rightClickDelay = 4`, hands-busy check, and `gameMode.useItemOn` / `useItem` (offsets 274/385) start the item use — the potion/eat wins over the punch.
4. **FACT** On subsequent ticks while right-click is still held, the hold-repeat branch (offsets 647–678) is reached once `rightClickDelay == 0` and `!isUsingItem()`. Its `invokevirtual startUseItem()` is the one intercepted by the `@Redirect` (ordinal 1). The handler sees `itemUsePriority && gameMode.isDestroying()` and **skips** the call. **INFERENCE** Only the explicit click starts the use; the vanilla `rightClickDelay` throttle and its conditions are left untouched, so they behave exactly as before.
5. **FACT** With `itemUsePriority = false`, the handlers are pass-throughs: `ignoreDestroying` returns `original`, and the redirect handler always calls `this.startUseItem()` — vanilla behaviour is restored.

## 6. Config and user-facing controls

**FACT** Field `public static boolean itemUsePriority = true;` (`NodebuffUtilsConfig.java:21`). JSON key `"itemUsePriority"`, read in `load()` via `hasBoolean` (`:37-39`) and written in `save()` (`:76`); a missing/malformed file yields the default. Path is `config/nodebuff-utils.json` resolved through `FabricLoader.getConfigDir()` (`:18`). **FACT** In-game control is the Mod Menu screen checkbox built at `NodebuffUtilsScreen.java:29-36`, translation key `screen.nodebuffutils.item_use_priority` = "Item Use Priority" (`src/main/resources/assets/nodebuffutils/lang/en_us.json:4`); toggling sets the field and calls `save()` immediately. **FACT** No keybind or command controls this feature.

## 7. Edge cases, version notes, caveats

- **INFERENCE/caveat** `ordinal = 1` is positional: it assumes exactly two `startUseItem()` invokes in `handleKeybinds` in this order. Verified for 26.3 (offsets 582, 678); a future MC that adds/reorders one would mis-target or fail to apply the redirect.
- **INFERENCE** The `@Expression` match depends on MixinExtras resolving the exact `aload_0; getfield gameMode; invokevirtual isDestroying()` pattern; obfuscation/yarn→mojmap remapping is handled by the named field/method descriptors supplied in `@Definition`, but runtime matching was not verified.
- **FACT** The two hooks are complementary, not redundant: the first defeats the early return; the second re-gates only the held-repeat path. Removing either changes behaviour (item use loses while mining, or item use spams while held).
- **FACT** Both handlers check the live static field each call, so toggling the checkbox mid-game takes effect without restart.
- **FACT** This is a client-only input/input-state change; no packets are modified directly by these two injectors.
- **INFERENCE** Behaviour was not exercised in-game (no build/launch permitted); all runtime outcomes are reasoned from bytecode.

## 8. Source references

- Mod: `src/main/java/dev/heitorrosa/nodebuffutils/mixin/MinecraftMixin.java:16-42` (mixin, shadows, two injectors); `NodebuffUtilsConfig.java:18,21,37-39,76`; `client/NodebuffUtilsScreen.java:29-36`; `src/main/resources/assets/nodebuffutils/lang/en_us.json:4`; `docs/FEATURES.md:22-30`.
- Javap'd MC classes (26.3 `minecraft-client.jar`): `net.minecraft.client.Minecraft` (`gameMode`, `rightClickDelay`, `startUseItem`, `handleKeybinds`, `hasControlDown`); `net.minecraft.client.multiplayer.MultiPlayerGameMode` (`isDestroying`, `isDestroying()`, `startDestroyBlock`, `continueDestroyBlock`, `stopDestroyBlock`, `useItem`, `useItemOn`, `interact`).
