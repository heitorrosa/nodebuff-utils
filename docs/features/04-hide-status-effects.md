# Hide Status Effects (feature 4) — deep dive

**Summary (FACT).** Two client-only mixins suppress every visual representation of active potion effects: the HUD icon column (top-right of the in-world overlay) and the effects panel drawn beside the inventory/creative GUI. Each mixin places one cancellable `@Inject` at the `HEAD` of a 26.3 `extract…` method and calls `ci.cancel()` while `NodebuffUtilsConfig.hideStatusEffects` is true. No game state, packet, or effect logic is touched — this is a pure rendering filter. See `docs/FEATURES.md` feature 4 (`docs/FEATURES.md:52-60`) and the config row at `docs/FEATURES.md:16`.

Every claim below is labelled **FACT** (read from repo source or from `javap -p -c -classpath <jar> <class>` on the real 26.3 client jar `C:\Users\Administrator\.gradle\caches\fabric-loom\26.3\minecraft-client.jar`) or **INFERENCE** (reasoned from those facts, not directly verifiable in client bytecode). JDK used: `javap 27.0.1.0.3`.

## 2. The problem it solves

- **FACT.** Vanilla renders active effects twice, in two separate subsystems: `Hud` draws compact 18×18 icons in the in-game overlay, and `EffectsInInventory` draws a labelled panel (icon + name + duration + tooltip) on container screens. Both read the same `LocalPlayer.getActiveEffects()` collection.
- **FACT (javap).** `Hud.extractEffects` at offset 27 reads `Minecraft.gui.screen()` and at offset 43 tests `Screen.showsActiveEffects():Z`; if a screen already shows the effect panel it returns at offset 49. The two renderers are deliberately mutually exclusive, not duplicates. **INFERENCE:** hiding *both* therefore needs two hooks — cancelling only one would just shift the icons to the other surface.
- **FACT (objective).** PvP/HG-style play treats the icon stack as HUD clutter (per `docs/FEATURES.md:54-56`). The option is client-side cosmetic decluttering; effects remain fully active on the player.
- **FACT.** Both mixins are client-only (`nodebuffutils.mixins.json:5-14`). No server-side class, packet or `MobEffectInstance` mutation is involved; a server never learns whether a client hides its effect icons.
- **INFERENCE.** That scope is why the feature is safe on vanilla servers: unlike feature 3 (drop-on-close), hiding local draw ops cannot desync inventory state.
- **FACT (javap, negative result).** `javap -classpath <jar> net.minecraft.client.gui.screens.inventory.EffectRenderingInventoryScreen` → `Error: class not found`, and `javap -p net.minecraft.client.gui.Gui` contains no method name matching `renderEffect`/`renderPotion`. The classic `EffectRenderingInventoryScreen` / `Gui.renderEffects` / `renderPotionIcons` mixin targets simply do not exist in 26.3. **INFERENCE:** an old-version port keeping those targets would fail to apply and, with `"required": true` + `defaultRequire: 1` (`nodebuffutils.mixins.json:2`, `:15-17`), hard-crash at startup instead of silently no-op'ing.

## 3. Minecraft 26.3 API surface (javap evidence)

All signatures, offsets and field names below are **FACT** from `javap -p -c -s` on the 26.3 client jar.

| MC member (Class.method) | Signature / field | Bytecode evidence |
|---|---|---|
| `Hud.extractRenderState` | `public void (GuiGraphicsExtractor, DeltaTracker)`, descriptor `(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V` | offset 33 `instanceof LevelLoadingScreen` → `return` at 36; offset 38 `isHidden` guard; offsets 66-69 `invokevirtual #211 extractEffects:(L...GuiGraphicsExtractor;L...DeltaTracker;)V`; offsets 72-75 `extractBossOverlay`. |
| `Hud.extractEffects` | `private void (GuiGraphicsExtractor, DeltaTracker)`, descriptor `(L...GuiGraphicsExtractor;L...DeltaTracker;)V` | offset 7 `LocalPlayer.getActiveEffects():Ljava/util/Collection;`; offset 11 `Collection.isEmpty()` → return at 49; offset 43 `Screen.showsActiveEffects():Z`; offsets 56-63 `Ordering.natural().reverse().sortedCopy(Iterable)`; offset 102 `MobEffectInstance.showIcon():Z`; offset 142 `MobEffect.isBeneficial():Z`; offset 183 `isAmbient():Z`; offset 235 `endsWithin(I)Z`; offsets 326-352 sprite blit via `getMobEffectSprite(Holder)` + `ARGB.white(F)`. |
| `Hud.getMobEffectSprite` | `private static Identifier getMobEffectSprite(Holder<MobEffect>)`, invoked as `invokestatic #890` | shared sprite resolver; also called from `EffectsInInventory` (`invokestatic #140 net/minecraft/client/gui/Hud.getMobEffectSprite`). |
| `EffectsInInventory.extractRenderState` | `public void (GuiGraphicsExtractor, int, int)`, descriptor `(Lnet/minecraft/client/gui/GuiGraphicsExtractor;II)V` | offsets 4-17 compute `x = screen.leftPos + screen.imageWidth + 2`; offsets 19-29 `available = screen.width - x`; offsets 32-38 `Minecraft.player` → `LocalPlayer.getActiveEffects()`; offsets 43-60 return when `isEmpty()` or `available < 32`; offsets 61-78 choose horizontal offset; offsets 80-107 choose spacing (33, or `132/(size-1)` when >5 effects); offsets 110-122 `invokevirtual #55 extractEffects:(L...Extractor;Ljava/util/Collection;IIIII)V`. |
| `EffectsInInventory.extractEffects` | `private void (GuiGraphicsExtractor, Collection<MobEffectInstance>, int, int, int, int, int)`, descriptor `(L...Extractor;Ljava/util/Collection;IIIII)V` | offset 3 `Ordering.natural().sortedCopy`; offset 60 `isAmbient()`; offset 89 `MobEffectUtil.formatDuration(MobEffectInstance,FF)`; offsets 94-135 `extractBackground` + `extractText`; offsets 136-161 `blitSprite(...,Hud.getMobEffectSprite(instance.getEffect()),x+7,y+7,18,18)`. |
| `EffectsInInventory.extractBackground` / `extractText` | `(GuiGraphicsExtractor,Font,Component,Component,int,int,boolean,int)I` / `(GuiGraphicsExtractor,Component,Component,Font,int,int,int,int,int,int)V` | `extractText` offset 175 `GuiGraphicsExtractor.setTooltipForNextFrame(Font,List,Optional,int,int)` — the effect hover tooltip. |
| `EffectsInInventory.canSeeEffects` | `public boolean ()Z` | computes the same `available` width, returns `available >= 32` (`if_icmplt 38`); consumed by screen `showsActiveEffects()`. |
| `EffectsInInventory` fields | `screen:AbstractContainerScreen<?>`, `minecraft:Minecraft`, `EFFECT_BACKGROUND_SPRITE`, `EFFECT_BACKGROUND_AMBIENT_SPRITE` (`Identifier`) | constructor descriptor `(Lnet/minecraft/client/gui/screens/inventory/AbstractContainerScreen;)V`; sprite `<clinit>` loads `container/inventory/effect_background[_ambient]`. |
| `GuiGraphicsExtractor` | **class** `net.minecraft.client.gui.GuiGraphicsExtractor` (not an interface) | public constructor `(Minecraft, GuiRenderState, int, int)`; fields `pose:Matrix3x2fStack`, `scissorStack`, `guiRenderState`, `mouseX`, `mouseY`, `deferredTooltip`; members `guiWidth()I`, `nextStratum()V`, `blitSprite(...)`, `text(...)`, `setTooltipForNextFrame(...)`. It is the immutable-per-frame drawing sink passed into every extract method. |
| `InventoryScreen` / `CreativeModeInventoryScreen` | `private final EffectsInInventory effects;`; `extractRenderState(GuiGraphicsExtractor,int,int,float)`; `showsActiveEffects()` | both constructors `new EffectsInInventory(this)`; both `extractRenderState` offsets 0-7 call `effects.extractRenderState:(L...Extractor;II)V` before their own background/widgets; both `showsActiveEffects()` delegate to `effects.canSeeEffects()`. |

- **FACT.** The 26.3 pipeline is *extract-then-render*: screens and `Hud` populate a `GuiGraphicsExtractor` with draw ops during `extractRenderState`, instead of calling `render*` immediately. All effect visuals are emitted inside the two extract methods above.
- **INFERENCE.** Because the extractor is only a deferred command sink, cancelling before any op is recorded leaves nothing for the later render pass to draw — hence no visual artifact, no "empty sprite" placeholder.
- **FACT.** Ordering inside `Hud.extractRenderState` (offsets 47-75): `extractCameraOverlays` → `extractCrosshair` → `GuiGraphicsExtractor.nextStratum()` (offset 56) → `extractHotbarAndDecorations` → `extractEffects` → `extractBossOverlay`. The icons are one segment of that sequence; cancelling `extractEffects` neither shifts nor removes neighbouring segments.
- **FACT.** `EffectsInInventory.extractEffects` reads `ClientLevel.tickRateManager().tickrate()` (offsets 80-89) while formatting durations. Cancelling the outer `extractRenderState` skips that read as well.
- **FACT.** `Hud.extractEffects` is `private`; javap shows a single method of that name in `Hud`, so the short `method = "extractEffects"` string is unambiguous. Its `DeltaTracker` parameter is never dereferenced in the method body (no `aload_2`); the icon flash uses `MobEffectInstance.getDuration()` at offset 243 instead.

## 4. How the mod hooks it

- **FACT.** `HudEffectsMixin.java:13` — `@Mixin(Hud.class)`; `InventoryEffectsMixin.java:12` — `@Mixin(EffectsInInventory.class)`. Both are registered in the **`client`** array (`nodebuffutils.mixins.json:5-14`, entries at `:10-11`); config is `"required": true` (`:2`), `JAVA_25` (`:4`), `injectors.defaultRequire: 1` (`:15-17`).
- **FACT.** `HudEffectsMixin.java:16` — `@Inject(method = "extractEffects", at = @At("HEAD"), cancellable = true)`. Plain Mixin `@Inject`; no MixinExtras, no `ordinal`, no slice, no `@At` shift. It targets `Hud.extractEffects(GuiGraphicsExtractor, DeltaTracker)` — the *private* 26.3 method, not the old render hook.
- **FACT.** Neither file uses `@Accessor`, `@Redirect`, `@ModifyExpressionValue`, any MixinExtras annotation, `ordinal` or `slice`. Each handler is the same three-line `if (flag) ci.cancel();` shape. Both target methods are `void`, so the handlers take `CallbackInfo` (not `CallbackInfoReturnable`), matching `cancellable = true`.
- **FACT.** `HudEffectsMixin.java:17` — handler `private void nodebuffutils$hideHudEffects(final GuiGraphicsExtractor extractor, final DeltaTracker tracker, final CallbackInfo ci)`; parameters match the target descriptor plus trailing `CallbackInfo`.
- **FACT, line-by-line.** `:18` reads the static `NodebuffUtilsConfig.hideStatusEffects`; `:19` `ci.cancel()` when ON; `:20` closes the `if`. OFF is a true no-op (handler returns, vanilla continues), and neither argument is read or mutated.
- **FACT.** `InventoryEffectsMixin.java:15` — `@Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)` on `EffectsInInventory.extractRenderState(GuiGraphicsExtractor,int,int)`; `:16` — handler `private void nodebuffutils$hideInventoryEffects(final GuiGraphicsExtractor extractor, final int x, final int y, final CallbackInfo ci)`; `:17-19` — identical config check + `ci.cancel()`.
- **INFERENCE (Mixin contract).** Cancelling a `void` injector at `HEAD` returns from that method before its first real instruction. The *callers* are unaffected: `Hud.extractRenderState` resumes at offset 72 (boss overlay) and `InventoryScreen.extractRenderState` resumes at offset 10 (its own background). Only the cancelled subtree's draw ops are lost.

## 5. Injection / execution flow

**World HUD — FACT from javap + source:**

1. Each frame, `Hud.extractRenderState(extractor, tracker)` runs; after `isHidden`/level-loading guards it calls `extractEffects` at offsets 66-69.
2. The `HEAD` hook fires *before* offset 0 of `Hud.extractEffects`: if the flag is ON, `ci.cancel()` returns immediately — no `getActiveEffects()`, no `showIcon()`, no background/icons/flash-alpha blits (offsets 7-352 never execute).
3. Vanilla `extractRenderState` continues at offset 72 with `extractBossOverlay`; crosshair, hotbar, chat, scoreboard, etc. are untouched.
4. Flag OFF: step 2 returns without cancelling and vanilla draws the icon column as usual.

**Inventory / creative GUI — FACT from javap + source:**

1. `InventoryScreen.extractRenderState` (and `CreativeModeInventoryScreen`'s) calls `effects.extractRenderState(extractor, mouseX, mouseY)` at offsets 0-7.
2. The `HEAD` hook cancels before offset 0: no width computation, no `getActiveEffects()` at offset 38, no call to the private `extractEffects`, and therefore no `extractText` → no `setTooltipForNextFrame` (offset 175) — the panel, its text, its icon and its hover tooltip are all absent.
3. The screen then draws its own background/widgets normally (offset 10 onward). Flag OFF: vanilla computes `x`/spacing and emits the panel.
4. **FACT.** `Screen.showsActiveEffects()` still returns `effects.canSeeEffects()` (width ≥ 32) and `Hud.extractEffects`' own guard at offset 43 still consults it. **INFERENCE:** these remain true with the feature ON, but since neither extract method emits anything, the stale "yes" has no visual consequence.
5. **INFERENCE.** The extractor for that frame therefore never receives the effect draw ops; the later render pass draws only what remains, so no blank placeholder rectangle is left where the panel used to be.

## 6. Config / default / user-facing controls

- **FACT.** `NodebuffUtilsConfig.java:23` — `public static boolean hideStatusEffects = true;` (default **ON**).
- **FACT.** `:18` — config path `config/nodebuff-utils.json`; `:43-44` — `load()` applies key `hideStatusEffects` only when present and primitive (`hasBoolean`, `:65-67`); `:78` — `save()` writes it. I/O exceptions swallowed (`:61`, `:89`), so missing/malformed JSON yields `true`.
- **FACT.** `NodebuffUtilsScreen.java:45-52` — `Checkbox` from `screen.nodebuffutils.hide_status_effects`, `.selected(NodebuffUtilsConfig.hideStatusEffects)`, whose `onValueChange` writes the field and calls `save()`; added at `:64`. Label resolves to **"Hide Status Effects"** (`src/main/resources/assets/nodebuffutils/lang/en_us.json:6`). Reach: Mod Menu → nodebuff-utils → Config (`docs/FEATURES.md:9`).
- **FACT.** `save()` rewrites the whole JSON object (`NodebuffUtilsConfig.java:73-90`), so toggling this checkbox rewrites all fields rather than a delta.
- **FACT.** No keybind and no command control this feature.
- **INFERENCE.** Because each handler re-reads the static field on every extract call, toggling the checkbox takes effect on the next frame without a reload or config restart.

## 7. Edge cases, version-specific notes, caveats

- **No gameplay effect — FACT + INFERENCE.** Neither hook calls `getActiveEffects()` when ON and neither sends/cancels packets; effects keep ticking and applying on the server. Only client draw ops are suppressed.
- **Complementary hooks — FACT.** `Hud.extractEffects` returns early when `Screen.showsActiveEffects()` is true (offset 43-49), so with only the HUD hook the panel would still show, and vice versa. Both mixins are needed.
- **HUD hidden / level loading — FACT.** `Hud.extractRenderState` skips `extractEffects` entirely when `isHidden` (offset 38) or on `LevelLoadingScreen` (offset 33-36); the hook simply does not run there.
- **`showIcon()` effects — FACT.** `Hud.extractEffects` already skips effects with `showIcon() == false` (offset 102-107); cancelling at `HEAD` also removes those (no visible difference).
- **Panel tooltip — INFERENCE.** Cancelling `extractRenderState` before `extractText` means no hover tooltip is registered for the effect area; hovering the empty region yields nothing.
- **26.3-specific surface — FACT.** Verified present: `Hud.extractEffects`, `EffectsInInventory.extractRenderState` + private `extractEffects`. Verified absent: `EffectRenderingInventoryScreen`, any `Gui.renderEffects`/`renderPotionIcons`. **INFERENCE:** backports to older MC must re-run `javap` and re-pick targets; these names are not stable across versions.
- **Single global toggle — FACT.** One boolean covers both surfaces; there is no per-effect or HUD-vs-inventory granularity.
- **Unused parameters — FACT.** Both handlers accept the target's parameters (`extractor`, `tracker` / `x`, `y`) but never dereference them; only the config field and `CallbackInfo` are used.
- **Sprite constants untouched — FACT.** `EFFECT_BACKGROUND_SPRITE`, `EFFECT_BACKGROUND_AMBIENT_SPRITE` and `Hud.getMobEffectSprite` are unmodified by the mod; no texture atlas or pipeline state is patched.
- **No in-game verification — FACT.** This is static source + bytecode analysis only; no build or game launch was performed (out of scope). Rendering observations in §5 are reasoned from the extractor pipeline, not observed in a client.

## 8. Source references

- Mod source: `src/main/java/dev/heitorrosa/nodebuffutils/mixin/HudEffectsMixin.java:13-22`; `src/main/java/dev/heitorrosa/nodebuffutils/mixin/InventoryEffectsMixin.java:12-21`.
- Config: `src/main/java/dev/heitorrosa/nodebuffutils/NodebuffUtilsConfig.java:18`, `:23`, `:43-44`, `:65-67`, `:78`.
- Screen: `src/main/java/dev/heitorrosa/nodebuffutils/client/NodebuffUtilsScreen.java:45-52`, `:64`; label `src/main/resources/assets/nodebuffutils/lang/en_us.json:6`.
- Registration: `src/main/resources/nodebuffutils.mixins.json:2`, `:4-14`, `:15-17`.
- Overview: `docs/FEATURES.md:9`, `:16`, `:52-60`.
- Javap'd MC classes (26.3 client jar): `net.minecraft.client.gui.Hud` (`extractRenderState`, `extractEffects`, `getMobEffectSprite`), `net.minecraft.client.gui.screens.inventory.EffectsInInventory` (`extractRenderState`, `extractEffects`, `extractBackground`, `extractText`, `canSeeEffects`, sprite fields), `net.minecraft.client.gui.GuiGraphicsExtractor` (drawing sink API), `net.minecraft.client.gui.screens.inventory.InventoryScreen` and `CreativeModeInventoryScreen` (callers).
- Negative javap checks: `net.minecraft.client.gui.screens.inventory.EffectRenderingInventoryScreen` (class not found), `net.minecraft.client.gui.Gui` (no `renderEffect*`/`renderPotion*` methods).
- Read-only verification commands used: `javap -p -c -s -classpath <jar> net.minecraft.client.gui.Hud`, `javap -p -c -s -classpath <jar> net.minecraft.client.gui.screens.inventory.EffectsInInventory`, `javap -p -classpath <jar> net.minecraft.client.gui.GuiGraphicsExtractor`, plus `javap -p -c` on `InventoryScreen` / `CreativeModeInventoryScreen` and `javap -p` on `Gui` for the negative check.
- API classes referenced but not modified: `net.minecraft.client.DeltaTracker`, `net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED` (`RenderPipeline`), `net.minecraft.world.effect.MobEffectInstance`, `net.minecraft.resources.Identifier`.
