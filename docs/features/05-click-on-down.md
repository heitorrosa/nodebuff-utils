# Click On Down (+ SDL dedupe NOP patch) — deep dive

> Feature 5 of [../FEATURES.md](../FEATURES.md). **FACT** = verified against repo source at HEAD `f470f87` and/or `javap -p -c` on the real 26.3 client jar (`C:\Users\Administrator\.gradle\caches\fabric-loom\26.3\minecraft-client.jar`, JDK 27 javap). **INFERENCE** = reasoned, not verifiable from source + bytecode (no build or game launch was permitted). Stack: Java 25 / Fabric 0.166.2+26.3 / Mixin + MixinExtras.

## 1. Summary

**FACT** `clickOnDown` (default `true`, `NodebuffUtilsConfig.java:24`) registers left-click attack/break on the button **DOWN rising edge** so an external autoclicker that emits DOWN-only pulses can still attack in 26.3. All game-side logic is one class, `src/main/java/dev/heitorrosa/nodebuffutils/mixin/ClickDownMixin.java`: a `@Redirect` on `Minecraft.handleKeybinds`' `KeyMapping.consumeClick()Z` at `ordinal = 11` (`ClickDownMixin.java:22`), the main attack gate. **FACT** A companion native patch, `src/main/java/dev/heitorrosa/nodebuffutils/client/SdlDedupePatch.java`, strips SDL3's per-source/button DOWN dedupe (`SdlDedupePatch.java:10-14`), invoked once at client init from `NodebuffUtilsClient.java:12`. **INFERENCE** The two are complementary: the patch makes every injected DOWN observable as `isDown == true`; the redirect converts each observed rising edge into an attack even when vanilla's `clickCount` gate saw nothing.

## 2. The problem it solves

**FACT (Java side)** Vanilla's attack decision is a *click-count* gate, not a held-state gate. `KeyMapping.consumeClick()` (`javap`, offsets `0-20`) tests `clickCount` and returns `false` when zero, otherwise decrements it and returns `true`; it never reads `isDown`. `isDown()` (offsets `0-4`) is a separate boolean field. A DOWN that is delivered once therefore buys exactly one attack.

**FACT (documented in `../clickdown-sdl-dedupe-removal-feasibility.md:16-35`)** MC 26.3 uses SDL3 in raw/relative mode. Cauto-style autoclickers inject `SendInput` LEFT **DOWN-only** events tagged `dwExtraInfo = 0x43415554`; the injected events arrive with `hDevice == NULL`, which SDL maps to mouseID `0` (`SDL_GLOBAL_MOUSE_ID`) — a source distinct from the physical mouse. SDL dedupes per `(source, button)` in `SDL_PrivateSendMouseButton`: `if (buttonstate == source->buttonstate) return;` (`src/events/SDL_mouse.c:1004`). The first injected DOWN latches source 0's LEFT bit; every later DOWN-only repeat is dropped until an UP.

**INFERENCE** The vanilla `clickCount` therefore increments once for the whole autoclick burst, so repeated attacks stop. The mod's edge detector reads `isDown` instead, which re-arms on every accepted DOWN once the dedupe is removed.

**FACT** An earlier no-ordinal redirect intercepted *all* 15 `consumeClick()` sites in `handleKeybinds`, including the using-item drain at offset `504` that also passes `keyAttack`. That call overwrote `prevAttackDown`, so by the time the real gate at offset `552` ran, `!prevAttackDown` was `false` and no attack fired (`../clickdown-hitdelayfix-root-cause.md:119-137`). **INFERENCE** With `startAttack()` suppressed, hitdelayfix's post-`startAttack()` `missTime = 0` reset also never ran, producing the reported "no attack / wrong cadence" symptom. The `ordinal = 11` restriction is the fix for that regression.

## 3. Minecraft 26.3 API surface (javap evidence)

All members are **FACT** from `javap -p -c -classpath <jar> <class>` unless labeled otherwise.

- `net.minecraft.client.Minecraft.handleKeybinds()` — `private void`, called once per client tick from `Minecraft.tick()` at offset `174` under profiler section `"Keybindings"`. It contains **15** `KeyMapping.consumeClick()Z` invocations at bytecode offsets `7, 93, 138, 193, 288, 349, 378, 427, 504, 520, 536, 552, 575, 595, 625` — zero-based `ordinal 0..14`. `ordinal = 11` is offset `552` (`Options.keyAttack`, field `#3383`), immediately followed by `invokevirtual startAttack()Z` at offset `560`. Offset `504` is the *using-item drain* of `keyAttack` (ordinal 8), followed by the `keyUse` drain at `520` and `keyPickItem` drain at `536`. Other attack-relevant sites: `keyUse` at `575` → `startUseItem()` at `582`, `keyPickItem` at `595` → `pickBlockOrEntity()` at `602`, `keySpectatorHotbar` at `625`.

The complete site map (**FACT**, offsets from the javap dump), with `ordinal` = row index:

| ordinal | offset | `KeyMapping` | role |
|---|---|---|---|
| 0 | 7 | `keyTogglePerspective` | camera cycle |
| 1 | 93 | `keySmoothCamera` | toggle `smoothCamera` |
| 2 | 138 | `keyToggleSpectatorShaderEffects` | post-effect toggle |
| 3 | 193 | `keyHotbarSlots[i]` | hotbar select (the one loop site) |
| 4 | 288 | `keyInventory` | open inventory |
| 5 | 349 | `keyQuickActions` | quick-actions dialog |
| 6 | 378 | `keySwapOffhand` | offhand swap packet |
| 7 | 427 | `keyDrop` | `dropItem` |
| 8 | 504 | `keyAttack` | **using-item DRAIN** |
| 9 | 520 | `keyUse` | using-item DRAIN |
| 10 | 536 | `keyPickItem` | using-item DRAIN |
| **11** | **552** | `keyAttack` | **main attack gate → `startAttack()`** |
| 12 | 575 | `keyUse` | `startUseItem()` |
| 13 | 595 | `keyPickItem` | `pickBlockOrEntity()` |
| 14 | 625 | `keySpectatorHotbar` | spectator hotbar |

The patched gate in context (**FACT**, `Minecraft.handleKeybinds`, offsets `545-565`):

```
545: getfield  options
549: getfield  Options.keyAttack
552: invokevirtual KeyMapping.consumeClick:()Z   <-- @Redirect ordinal = 11
555: ifeq      568
558: iload_1
559: aload_0
560: invokevirtual startAttack:()Z
563: ior
564: istore_1
```

- `net.minecraft.client.Minecraft.handleKeybinds()` hold path — offsets `700-724`: `keyAttack.isDown()` (`703`), `mouseHandler.isMouseGrabbed()` (`713`), then `continueAttack(boolean)` (`724`). Right-click hold uses `keyUse.isDown()` (`654`) and `rightClickDelay` (`#3053`, read at `661`). **FACT** These paths never call `consumeClick()`, so the redirect does not touch hold-to-mine or right-click.
- `net.minecraft.client.KeyMapping` — fields `private boolean isDown` (`#151`) and `private int clickCount` (`#155`). `isDown()Z` returns `#151`. `consumeClick()Z` returns `false` if `#155 == 0`, else `--clickCount; return true`. `setDown(Z)` writes `#151`; `release()` zeroes both. Static `click(InputConstants$Key)` → `forAllKeyMappings(...)` → `lambda$click$0` (offsets `0-10`: `clickCount++`); static `set(Key, boolean)` → `lambda$set$0` → `setDown`.

`KeyMapping.consumeClick()Z` in full (**FACT**):

```
0: aload_0
1: getfield  clickCount:I
4: ifne     9
7: iconst_0
8: ireturn
9: aload_0
10: dup
11: getfield  clickCount:I
14: iconst_1
15: isub
16: putfield clickCount:I
19: iconst_1
20: ireturn
```

- `net.minecraft.client.MouseHandler.onButton(long, MouseButtonInfo, int)` — offsets `545` `KeyMapping.set(key, pressed)` on every event; offset `555` `KeyMapping.click(key)` only when `action == 1` (DOWN, computed at offsets `59-70`). **FACT** A physical DOWN sets both signals; an SDL-deduped DOWN sets neither.
- `com.mojang.blaze3d.platform.SDLEventHandler.handleMouseButtonEvent(SDL_Event)` — offsets `0-20` map SDL event type `1025` (`SDL_EVENT_MOUSE_BUTTON_DOWN`) to action `1`, build a `MouseButtonInfo`, then `Minecraft.execute(...)`; `lambda$handleMouseButtonEvent$0` (offsets `0-14`) calls `MouseHandler.onButton(...)`. This is the Java-side entry point of the event the patch influences.
- `net.minecraft.client.Minecraft.startAttack()` — `private boolean`, opens with `missTime` gate (offsets `0-8`: `if (missTime > 0) return false`). `continueAttack(boolean)` (offsets `0-9`) resets `missTime` to `0` when passed `false`. These are the consumers fed by the redirected gate.
- `net.minecraft.client.Options.keyAttack` (`#3383`) and `keyUse` (`#3377`) are `KeyMapping` fields read via the shadowed `Minecraft.options` field (`#405`, `Field options:Lnet/minecraft/client/Options;`).

## 4. How the mod hooks it

**FACT** `ClickDownMixin.java:14` declares `@Mixin(Minecraft.class)`; `:17-18` shadows `private Options options`; `:20` adds `private boolean nodebuffutils$prevAttackDown` (a per-client latch). The single injector at `:22`:

```java
@Redirect(method = "handleKeybinds",
    at = @At(value = "INVOKE",
             target = "Lnet/minecraft/client/KeyMapping;consumeClick()Z", ordinal = 11))
```

Handler (`ClickDownMixin.java:23-32`), line by line:

1. `:24` `boolean vanilla = instance.consumeClick();` — **unconditional**: vanilla click-count is always drained first. **INFERENCE** This prevents a queued click from firing later when the toggle is turned OFF (the queued-click discussion in `../click-on-down-older-mc-diff.md:190-220`).
2. `:25` identity check `instance == this.options.keyAttack` — only the main-attack gate gets the edge treatment; non-attack mappings fall through at `:31` returning `vanilla`.
3. `:26` `down = instance.isDown()` samples the independent boolean.
4. `:27` `edge = NodebuffUtilsConfig.clickOnDown && down && !this.nodebuffutils$prevAttackDown` — the rising edge; feature OFF reduces the result to plain `vanilla`.
5. `:28` `prevAttackDown = down` latches for the next tick, inside the `keyAttack` branch only.
6. `:29` returns `vanilla || edge`; a synthesized edge is ORed into vanilla's click count, so `startAttack()` at offset `560` runs when either signal is true.

**FACT** Critically, `instance.consumeClick()` is *replaced*, not called twice: Mixin's `@Redirect` makes this handler the sole invocation at that site, and the handler calls the original once. There is therefore exactly one decrement of `clickCount` at offset `552`, independent of the returned value.

## 5. Injection / execution flow

Per client tick (`Minecraft.tick()` → `handleKeybinds()`), step by step:

1. **Input event (async to tick)** — SDL delivers a LEFT DOWN; `SDLEventHandler.handleMouseButtonEvent` maps it to action `1` and queue-runs `MouseHandler.onButton`; that calls `KeyMapping.set(key, true)` and `KeyMapping.click(key)` (`clickCount++`). With the native patch active, every Cauto DOWN-only packet survives SDL dedupe and repeats these two calls. **FACT** for the Java chain; **INFERENCE** for the DLL-level survival of each packet.
2. **Synthesized attack** — the handler at `ClickDownMixin.java:23` runs at offset `552`. It drains the vanilla count, then returns `vanilla || edge`. On a fresh DOWN, `edge = true`, so the `ifeq 568` at offset `555` is not taken and the loop calls `startAttack()` (offset `560`), subject to the vanilla `missTime` gate.
3. **Hold-to-mine** — later in the same method, offsets `700-724` re-read `keyAttack.isDown()` and call `continueAttack(true)` while the button is held and the mouse is grabbed. Untouched by the redirect: the edge only adds discrete attacks; continuous breaking remains vanilla.
4. **Right-click** — `keyUse.consumeClick()` at offset `575` and the hold-use path at `654-678` are *different* invocation sites (ordinals 12 and a non-`consumeClick` path), so they are unaffected.
5. **Next tick** — `prevAttackDown` is `true` until an UP sets `isDown = false` via `KeyMapping.set`, so a held button produces one edge, not one per tick.

## 6. Config and user-facing controls

**FACT** `NodebuffUtilsConfig.java:24` declares `public static boolean clickOnDown = true`. JSON key `"clickOnDown"` is read in `load()` (`:46-47`, guarded by `hasBoolean`) and written in `save()` (`:79`) to the config-dir file `nodebuff-utils.json` (`:18`). **FACT** The config screen exposes a checkbox labelled by translation key `screen.nodebuffutils.click_on_down` (`NodebuffUtilsScreen.java:53`), seeded from the field (`:55`) and saving on change (`:56-59`, added at `:65`). **FACT** There is no dedicated keybind or command for this feature. The SDL patch itself has no config flag — it is unconditional at `NodebuffUtilsClient.java:12` and is only a no-op when its guards fail.

## 7. Edge cases, version notes, caveats

- **Ordinal fragility (INFERENCE).** `ordinal = 11` is a position within 15 bytecode call sites, not a semantic anchor. A future MC that adds/reorders a `consumeClick()` in `handleKeybinds` could silently retarget the redirect; re-verify with javap on any version bump. Pinning to HEAD `f470f87` / 26.3 is mandatory.
- **Sub-tick pulses (INFERENCE, `../clickdown-hitdelayfix-root-cause.md:126-129`).** `isDown` is sampled once per tick at offsets `552` and `703`; a DOWN+UP wholly between two ticks is invisible to the edge, and the drained `clickCount` is discarded by `:24`. Capture at event time would be required to fix that.
- **Toggle-off burst (INFERENCE).** Because `:24` always drains the vanilla click, turning the feature OFF cannot release a backlog — this is the intended mitigation of the older S8(a) defect.
- **SDL patch guards (FACT).** `SdlDedupePatch.apply()` (`:34-66`) resolves `GetModuleHandleA("SDL3.dll")` (`:36`), computes `base.share(RVA 0x3d9cc)` (`:18`, `:42`), requires exact bytes `0f 84 fb 01 00 00` (`:19`, `:43-48`), flips page protection to `PAGE_EXECUTE_READWRITE` (`0x40`, `:21`, `:51`), writes six `0x90` NOPs (`:20`, `:56`), flushes the instruction cache (`:57-58`) and restores protection (`:60`). Null module, byte mismatch, `VirtualProtect` failure and any `Throwable` (`:62-65`) all skip harmlessly and log to stdout with the `[nodebuff-utils]` prefix (`:68-70`).
- **Version pin (FACT + INFERENCE).** The RVA/bytes target the bundled SDL build self-reporting `SDL-3.4.14-62f10da` (`../clickdown-sdl-dedupe-removal-feasibility.md:18`). On a different SDL build the byte guard should fail and the patch skips — first-DOWN-only behaviour returns. No exported symbol exists for the private function, so there is no name-based fallback.
- **Global, not tag-aware (FACT, source `shortcut:` comment at `SdlDedupePatch.java:55`).** The NOP is not conditional on `RAWMOUSE.ulExtraInformation`; *all* redundant DOWNs pass, not only tagged Cauto ones. Benign because hardware does not repeat DOWN while held; upgrade only if a tag-visible patch site is found.
- **Platform / dependencies (FACT).** Windows-only via JNA `kernel32`; JNA 5.17.0 was already on the Fabric Loom classpath (no new dependency). Cauto itself is unchanged. **FACT** The patch has **not** been run in-game in this environment; verify by relaunching 26.3 with Cauto held and confirming repeated attacks, intact hold-to-mine and intact right-click.

## 8. Source references

Mod (absolute paths under `src/main/java/dev/heitorrosa/nodebuffutils/`): `mixin/ClickDownMixin.java:14-32`; `client/SdlDedupePatch.java:10-70`; `client/NodebuffUtilsClient.java:10-15`; `NodebuffUtilsConfig.java:18,24,46-47,79`; `client/NodebuffUtilsScreen.java:53-65`.

Javap'd MC classes: `net.minecraft.client.Minecraft` (`handleKeybinds`, `startAttack`, `continueAttack`, `tick`), `net.minecraft.client.KeyMapping` (`isDown`, `consumeClick`, `click`, `set`, `setDown`, `release`, `lambda$click$0`, `lambda$set$0`), `net.minecraft.client.MouseHandler` (`onButton`), `net.minecraft.client.Options` (`keyAttack`, `keyUse`), `com.mojang.blaze3d.platform.SDLEventHandler` (`handleMouseButtonEvent`, `lambda$handleMouseButtonEvent$0`).

Research: [older-MC diff](../click-on-down-older-mc-diff.md), [hitdelayfix root cause](../clickdown-hitdelayfix-root-cause.md), [SDL dedupe removal feasibility](../clickdown-sdl-dedupe-removal-feasibility.md), [tagged-packet feasibility](../clickdown-tagged-packet-feasibility.md), [managed synthesis feasibility](../clickdown-managed-synthesis-feasibility.md).
