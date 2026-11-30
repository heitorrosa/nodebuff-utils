# Drop Stack Modifier — deep dive

> Feature 7 of [../FEATURES.md](../FEATURES.md). **FACT** = verified against repo source at HEAD `f470f87` and/or `javap -p -c` on the real 26.3 client jar (`~/.gradle/caches/fabric-loom/26.3/minecraft-client.jar`) and the Fabric API module jar `fabric-key-mapping-api-v1-2.0.8+3434d6d95d.jar`. **INFERENCE** = reasoned, not verifiable from source + bytecode alone (no game launch/build was permitted for this task).

## 1. Summary

**FACT** The Drop Stack Modifier is a client-side, rebindable keybind (`nodebuffutils.drop_stack_modifier`, default **Left Ctrl**) that replaces the vanilla "hold Control while pressing Q" gate for dropping an entire item stack. **FACT** It is declared as a `net.minecraft.client.KeyMapping` in `src/main/java/dev/heitorrosa/nodebuffutils/client/NodeBuffKeys.java:8-12`, registered in `NodebuffUtilsClient.java:14`, and applied by a single MixinExtras `@ModifyExpressionValue` in `MinecraftMixin.java:44-50` that swaps the vanilla `Minecraft.hasControlDown()` expression for `KeyMapping.isDown()`. **INFERENCE** The net effect is that the *bound* key becomes the sole stack-drop modifier: rebinding to `B` means only `B+Q` drops a stack, and `Ctrl+Q` no longer does.

## 2. The problem it solves

**FACT** In vanilla 26.3 the drop-stack check is hard-wired to the Control key. `Minecraft.handleKeybinds()` (`javap` on the client jar) evaluates the drop branch as:

```
427: invokevirtual KeyMapping.consumeClick:()Z       // Options.keyDrop (Q)
430: ifeq          461
433: aload_0 / 434: getfield player:LocalPlayer
437: invokevirtual LocalPlayer.isSpectator:()Z
440: ifne          420
443: aload_0 / 444: getfield gameMode:MultiPlayerGameMode   // field #2876
447: aload_0 / 448: getfield player:LocalPlayer            // field #2888
451: aload_0
452: invokevirtual Minecraft.hasControlDown:()Z      // <-- the only gate
455: invokevirtual MultiPlayerGameMode.dropItem:(Lnet/minecraft/client/player/LocalPlayer;Z)V
458: goto          420
461: ...
```

**FACT** `Minecraft.hasControlDown()` (`javap`) is a pure query over two raw GLFW key codes:

```
0: sipush 224                                  // GLFW_KEY_LEFT_CONTROL
3: invokestatic InputConstants.isKeyDown:(I)Z
6: ifne 18
9: sipush 228                                  // GLFW_KEY_RIGHT_CONTROL
12: invokestatic InputConstants.isKeyDown:(I)Z
15: ifeq 22
18: iconst_1 / 19: goto 23
22: iconst_0
23: ireturn
```

So vanilla treats either Control key as the modifier, with no way for the player to change it and no config hook in `Options`. **FACT (from `docs/FEATURES.md` §7)** The mod's stated goal is "Fast stack dropping with a configurable key." **INFERENCE** Because the gate is a *boolean expression* consumed once inline by `dropItem`, the cleanest fix is to rewrite that expression at the bytecode level rather than reimplement the whole drop branch.

## 3. Minecraft 26.3 API surface (javap evidence)

All members below are **FACT** from `javap -p -c` unless labelled otherwise.

- `net.minecraft.client.Minecraft.handleKeybinds()` — `private void`. The `hasControlDown()` invocation is **unique** within this method: it occurs at offset **452**, immediately followed by `MultiPlayerGameMode.dropItem` at offset **455**. (The class contains a second `hasControlDown()` call at offset 22, but that is in a *different* method — the `@At` target is scoped by `method = "handleKeybinds"`, so ordinal disambiguation is unnecessary.) This uniqueness is what makes the injector unambiguous.
- `net.minecraft.client.Minecraft.hasControlDown()` — `public boolean`; body shown in §2; checks key codes `224` and `228` via `com.mojang.blaze3d.platform.InputConstants.isKeyDown(int)`. No side effects.
- `net.minecraft.client.multiplayer.MultiPlayerGameMode.dropItem(net.minecraft.client.player.LocalPlayer, boolean)` — `public void`; the boolean parameter is the "drop whole stack" flag. **FACT** The method exists in 26.3 (`javap` on `MultiPlayerGameMode`); the mod does not hook it directly (that is feature 2's `LocalPlayerMixin` concern).
- `net.minecraft.client.KeyMapping` — `public class ... implements Comparable<KeyMapping>`. Relevant members:
  - `public KeyMapping(String, int, Category)` — bytecode `0–10` delegates to `KeyMapping(String, InputConstants$Type, int, Category)` with type `InputConstants$Type.KEYBOARD`. **FACT** So the mod's `int`-key constructor is the keyboard-key overload.
  - `public boolean isDown()` — `0: aload_0; 1: getfield isDown:Z; 4: ireturn` — a plain getter of the `private boolean isDown` field, which Fabric/Minecraft update from key state each tick. **INFERENCE** The handler can call it every frame cheaply and without consuming the click.
  - `public static KeyMapping get(String)` and the static `ALL` map — `INFERENCE` these back lookup/duplicate detection; not touched directly by this feature.
- `net.minecraft.client.KeyMapping$Category` — `public final ... extends Record`. Relevant members:
  - `public static Category register(net.minecraft.resources.Identifier)` — bytecode `0–8` constructs `new Category(id)`, `9–18` rejects duplicates via `SORT_ORDER.contains`, `21+` throws `IllegalArgumentException("Category '%s' is already registered.")` and otherwise appends. **FACT** Calling it at static-init time is therefore safe only once per identifier.
  - `public Component label()` — bytecode `0–12` calls `id.toLanguageKey("key.category")` then `Component.translatable(...)`, i.e. it resolves the translation key **`key.category.nodebuffutils.nodebuffutils`**. **FACT** This explains the matching lang entry.
- `net.minecraft.resources.Identifier.fromNamespaceAndPath(String, String)` — `public static Identifier`, delegates to `createUntrusted(String, String)`. **FACT** The mod passes `("nodebuffutils", "nodebuffutils")` → identifier `nodebuffutils:nodebuffutils` (`INFERENCE`: the rendered string follows from `createUntrusted`'s namespace/path semantics, not directly disassembled here).
- `net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper` — **FACT** verified in the `fabric-key-mapping-api-v1` module jar: `public static KeyMapping registerKeyMapping(KeyMapping)`; bytecode `0–6` does `Objects.requireNonNull(mapping, "key mapping cannot be null")` then `7–11` delegates to `KeyMappingRegistryImpl.registerKeyMapping`, returning the mapping. **FACT** In 26.3 the old `KeyBindingHelper`/`keybinding.v1` module was renamed to `KeyMappingHelper`/`keymapping.v1` (class path confirmed in the jar).

## 4. How the mod hooks it

**FACT** Three source locations, in registration order:

1. `NodeBuffKeys.java:7-16` — `public final class NodeBuffKeys` with a private constructor. Line 8-12 declares:
   `public static final KeyMapping DROP_STACK_MODIFIER = new KeyMapping("key.nodebuffutils.drop_stack_modifier", InputConstants.KEY_LCONTROL, KeyMapping.Category.register(Identifier.fromNamespaceAndPath("nodebuffutils", "nodebuffutils")));`
   Line 3 imports `com.mojang.blaze3d.platform.InputConstants` — so the default is the **`int`** keycode `InputConstants.KEY_LCONTROL` (Left Ctrl), not a `net.minecraft.client.InputConstants` (no such class exists in the jar). **FACT** The category is created at class-load time via the static initializer, so it registers once.
2. `NodebuffUtilsClient.java:9-15` — `onInitializeClient()` loads config (line 11), applies `SdlDedupePatch` (12), registers lock commands (13), then line 14 calls `KeyMappingHelper.registerKeyMapping(NodeBuffKeys.DROP_STACK_MODIFIER)`. **INFERENCE** Registering through Fabric (rather than relying on the `KeyMapping.ALL` map side effect) is what makes the binding appear in the vanilla Controls screen and persist to `options.txt`.
3. `MinecraftMixin.java:44-50` — the hook itself:

```java
@ModifyExpressionValue(
    method = "handleKeybinds",
    at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;hasControlDown()Z")
)
private boolean nodebuffutils$dropStackModifier(final boolean original) {
    return NodeBuffKeys.DROP_STACK_MODIFIER.isDown();
}
```

**FACT** `@ModifyExpressionValue` (MixinExtras) targets the *value produced by* the matched expression, not the method call's control flow. Here `@At(value="INVOKE", target="...hasControlDown()Z")` matches the unique invocation at offset 452, and the handler's return value is substituted into the `dropItem(LocalPlayer, Z)` call at offset 455. **FACT** The handler ignores its `original` parameter entirely and returns the keybind's `isDown()`. **INFERENCE** That is a **REPLACE**, not an OR: vanilla's `hasControlDown()` result is discarded, so once the player rebinds to any other key, Control no longer acts as the stack-drop modifier. This is deliberate (it gives a single, configurable modifier) but is a behaviour change from vanilla even for players who keep the default.

## 5. Injection / execution flow

**INFERENCE** (control flow reasoned from the verified bytecode; no game launch):

1. Each client tick, `Minecraft.handleRunTick` (or its tick driver) invokes `private Minecraft.handleKeybinds()`.
2. At offset 427 it calls `Options.keyDrop.consumeClick()` — the rising-edge Q press. If Q was not clicked, `ifeq 461` skips the block and the player drops nothing.
3. The spectator guard (`437–440`) skips dropping for spectators.
4. The stack-drop flag is computed: `aload gameMode`, `aload player`, then **offset 452** calls `hasControlDown()`. MixinExtras intercepts the returned boolean and runs `nodebuffutils$dropStackModifier(original)`, which returns `NodeBuffKeys.DROP_STACK_MODIFIER.isDown()` — the live pressed state of the bound key (Left Ctrl by default).
5. **Offset 455** calls `MultiPlayerGameMode.dropItem(player, <handler result>)`. If true the whole stack is dropped; if false a single item is dropped.
6. On the next tick the `KeyMapping.isDown` field is refreshed from GLFW key state by Minecraft/Fabric, so releasing the modifier restores single-item drops. **FACT** `isDown()` reads that field (§3); the refresh mechanism itself is `INFERENCE`.

## 6. Config / default / user-facing controls

**FACT** There is **no JSON config field** for this feature — `docs/FEATURES.md` explicitly states "The Drop Stack Modifier (feature 7) is a keybind, not a config field." The user-facing control is the vanilla **Controls → nodebuff-utils → Drop Stack Modifier** entry, whose category label resolves from the `Category.label()` translation key `key.category.nodebuffutils.nodebuffutils`. **FACT** The two lang entries in `src/main/resources/assets/nodebuffutils/lang/en_us.json` are `"key.category.nodebuffutils.nodebuffutils": "nodebuff-utils"` (line 8) and `"key.nodebuffutils.drop_stack_modifier": "Drop Stack Modifier"` (line 9). **FACT** The default key is `InputConstants.KEY_LCONTROL` (Left Ctrl) from `NodeBuffKeys.java:10`. **INFERENCE** The custom `Category.register` call is what creates the dedicated "nodebuff-utils" section in Controls, instead of putting the binding under the generic "Misc" category.

## 7. Edge cases, version-specific notes, caveats

- **Right-Ctrl regression** — **FACT** Vanilla `hasControlDown()` accepts both `224` (Left Ctrl) and `228` (Right Ctrl); the mod's default `KEY_LCONTROL` accepts only Left Ctrl. **FACT (docs/FEATURES.md §7)** This is a documented known minor regression.
- **REPLACE vs OR** — **FACT** The handler discards `original`, so Ctrl is fully removed as a modifier after a rebind; combining it with the vanilla check would have preserved Ctrl+Q. **INFERENCE** Players who never rebind see functionally identical behaviour on the left side, only losing Right-Ctrl.
- **Uniqueness of the injection point** — **FACT** `hasControlDown()Z` occurs once in `handleKeybinds` (offset 452); a second occurrence at offset 22 is in another method, so no `ordinal` is needed on the `@At`.
- **Version note (26.3 rename)** — **FACT** The key-module API is `net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper` (verified in `fabric-key-mapping-api-v1`), whereas older MC/Fabric versions used `KeyBindingHelper` under `...keybinding.v1`. Also **FACT** the drop code path in 26.3 lives in `MultiPlayerGameMode.dropItem(LocalPlayer, boolean)`, not the older `LocalPlayer.drop` — but this feature hooks the *caller*, so it is insulated from that move.
- **Duplicate category** — **FACT** `Category.register(Identifier)` throws if the id is already in `SORT_ORDER`; **INFERENCE** registering the same id twice (e.g. from another mod plus a class reload) would fail fast rather than silently coexist.
- **Not verified** — **INFERENCE** Key persistence in `options.txt` and the exact per-tick refresh ordering of `isDown` were not disassembled end-to-end; only the getter and the Fabric registration wrapper were.

## 8. Source references

- `src/main/java/dev/heitorrosa/nodebuffutils/client/NodeBuffKeys.java:8-12` — `KeyMapping` declaration (`DROP_STACK_MODIFIER`), default `InputConstants.KEY_LCONTROL`, category via `Identifier.fromNamespaceAndPath`.
- `src/main/java/dev/heitorrosa/nodebuffutils/client/NodebuffUtilsClient.java:14` — `KeyMappingHelper.registerKeyMapping(...)`.
- `src/main/java/dev/heitorrosa/nodebuffutils/mixin/MinecraftMixin.java:44-50` — `@ModifyExpressionValue` on `Minecraft.handleKeybinds` / `Minecraft.hasControlDown()Z`; handler `nodebuffutils$dropStackModifier`.
- `src/main/resources/assets/nodebuffutils/lang/en_us.json:8-9` — category + keybind translations.
- `docs/FEATURES.md` §7 — feature intent and the documented Right-Ctrl caveat.
- Javap-verified MC classes: `net.minecraft.client.Minecraft` (`handleKeybinds`, `hasControlDown`), `net.minecraft.client.KeyMapping` and `net.minecraft.client.KeyMapping$Category` (`register`, `label`), `net.minecraft.client.multiplayer.MultiPlayerGameMode` (`dropItem`), `net.minecraft.resources.Identifier` (`fromNamespaceAndPath`), `com.mojang.blaze3d.platform.InputConstants` (`KEY_LCONTROL`, `isKeyDown`).
- Javap-verified Fabric class: `net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.registerKeyMapping` (module `fabric-key-mapping-api-v1-2.0.8+3434d6d95d.jar`).
