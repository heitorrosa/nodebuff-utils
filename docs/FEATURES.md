# Features in depth

`nodebuff-utils` is a **client-side** Fabric mod for **Minecraft Java 26.3** (Java 25, Fabric Loom 1.17, Fabric API 0.166.2+26.3). It restores older-PvP input behaviour, adds input/lock/DROP helpers and tidies the HUD. It requires **Fabric API** and **Mod Menu** (for the config screen); **Animatium** and **ViaFabricPlus** are recommended alongside it. Licensed GPL-3.0.

Everything below is a **FACT** read from the source at repo HEAD unless a paragraph is explicitly labelled **INFERENCE**.

## Configuration

All toggles live in `config/nodebuff-utils.json` (`NodebuffUtilsConfig.java`, path resolved via `FabricLoader.getConfigDir()`). `load()`/`save()` are null-safe: individual fields are applied only if present with the right type (`hasBoolean`, `isJsonArray`), and file I/O errors are swallowed, so a missing or malformed file simply yields defaults. The in-game screen is **Mod Menu → nodebuff-utils → Config**: five checkboxes plus a Done button (`NodebuffUtilsScreen.java`, exposed by `NodebuffUtilsModMenuApi.java`); `/lock` names are managed by command instead.

| Field | Default | Meaning |
|---|---|---|
| `oldEating` | `true` | Old eating behaviour (feature 2) |
| `itemUsePriority` | `true` | Item use priority (feature 1) |
| `dropCarriedOnClose` | `true` | Drop held item on inventory close (feature 3) |
| `hideStatusEffects` | `true` | Hide status-effect HUD/inventory panel (feature 4) |
| `clickOnDown` | `true` | Click-on-DOWN for autoclickers (feature 5) |
| `lockedNames` | `[]` | JSON array of **exact** custom display names protected by `/lock` (feature 6) |

The Drop Stack Modifier (feature 7) is a keybind, not a config field.

## 1. Item Use Priority

**What:** Right-click starts using the item (e.g. drinking a potion) while you are left-clicking/holding mine, instead of being swallowed by the punch. The vanilla hold-repeat throttle is left intact.

**Why:** On 26.3 the "am I destroying a block?" state gates item use; in PvP you want the potion to win over the swing.

**Config:** `itemUsePriority`, default **ON**; config screen checkbox or JSON.

**Implementation:** `MinecraftMixin.java` — `@ModifyExpressionValue` using MixinExtras `@Expression("this.gameMode.isDestroying()")` on `startUseItem` (ignores `isDestroying()` while the option is on), plus a `@Redirect` on `handleKeybinds`' `startUseItem` at `ordinal = 1` to skip the call while destroying.

## 2. Old Eating

**What:** Drops register in real time while the eat keeps running; the eating slow-down flickers off per drop (small jitters at near-normal speed).

**Why:** 26.3 moved the drop code path from `LocalPlayer.drop` to `MultiPlayerGameMode.dropItem`; the old "drop while eating" feel needs the item-use state cleared just for the drop.

**Config:** `oldEating`, default **ON**.

**Implementation:** `LocalPlayerMixin.java` — `@Inject` at `HEAD` of `MultiPlayerGameMode.dropItem`; when `isUsingItem()` and the use animation is `EAT` and stack `count > 1`, it sets `startedUsingItem = false` through `LocalPlayerAccessor`'s `@Accessor`.

## 3. Drop Held Item On Close

**What:** Clears the cursor (held) item when the inventory closes, so it does not linger as a "ghost" item.

**Why:** Some servers drop the carried item on close; clearing it client-side keeps state consistent. **Disable on vanilla servers**, which return the item to the inventory instead.

**Config:** `dropCarriedOnClose`, default **ON**.

**Implementation:** `InventoryCloseMixin.java` — `@Inject` at `HEAD` of `LocalPlayer.closeContainer`; if the carried stack is non-empty, `menu.setCarried(ItemStack.EMPTY)`.

## 4. Hide Status Effects

**What:** Hides the vanilla status-effect icons (top right) and the active-effects panel in the inventory.

**Why:** Declutter for PvP. 26.3 re-architected effect rendering into `extract…` methods, so the old `EffectRenderingInventoryScreen`/`Gui.renderEffects` mixin targets no longer exist.

**Config:** `hideStatusEffects`, default **ON**.

**Implementation:** `HudEffectsMixin.java` — `@Inject` at `HEAD` of `Hud.extractEffects` (cancellable, `ci.cancel()`); `InventoryEffectsMixin.java` — `@Inject` at `HEAD` of `EffectsInInventory.extractRenderState` (cancellable, `ci.cancel()`).

## 5. Click On Down

**What:** Registers left-click attack/break on the button **DOWN rising edge**, for external autoclickers. Left-click only; hold-to-mine and right-click are untouched.

**Why:** MC 26.3 uses SDL3 in raw/relative mode. Cauto-style autoclickers inject `SendInput` LEFT **DOWN-only** events tagged `dwExtraInfo = 0x43415554` (`'CAUTO'`). SDL dedupes per (mouse source, button), and the injected packets arrive with `hDevice == NULL` → SDL mouseID `0` (`SDL_GLOBAL_MOUSE_ID`), a source separate from the physical mouse. The first injected DOWN latches source 0's LEFT bit; subsequent DOWN-only repeats are discarded until an UP (DOWN+UP pairs repeat fine). `isDown`/`consumeClick` therefore saw one event, so DOWN-only autoclickers could not repeat attacks. See the [SDL dedupe NOP patch](#sdl-dedupe-nop-patch) below.

**Config:** `clickOnDown`, default **ON**.

**Implementation:** `ClickDownMixin.java` — `@Redirect` on `Minecraft.handleKeybinds`' `KeyMapping.consumeClick()Z` at `ordinal = 11` (the main attack gate, offset 552, before `startAttack`). The handler calls vanilla `consumeClick()` unconditionally first (so the using-item drain at offset 504 and cooldowns still work), then, for `keyAttack`, ORs in a synthesized rising edge (`isDown && !prevAttackDown`).

## 6. `/lock`

**What:** A client-side command preventing the drop of items whose **exact** custom display name (`DataComponents.CUSTOM_NAME.getString()`) is in `lockedNames`. Commands: `/lock list`, `/lock add <name>`, `/lock remove <name>` (`greedyString`); add/remove save the config.

**Why:** Protect named valuable items from accidental Q-drop, GUI drag-out or creative trash.

**Config:** `lockedNames` (`[]` by default), edited via the command (not the checkbox screen). Matching is exact — not contains, not case-insensitive.

**Implementation:** `LockCommands.java` registers via `ClientCommandRegistrationCallback` + `ClientCommands.literal`. `LockDropMixin.java` cancels all three 26.3 drop paths at `HEAD`: `MultiPlayerGameMode.dropItem` (world Q), `handleContainerInput` when `input == ContainerInput.THROW` (GUI drag-out) and `handleCreativeModeItemDrop` (creative trash). Cancelling at `HEAD` leaves the client inventory untouched, avoiding a desync.

## 7. Drop Stack Modifier

**What:** Hold the modifier key + **Q** to drop the whole stack instead of one item. Default modifier is **Left Ctrl**, rebindable in **Controls → nodebuff-utils → Drop Stack Modifier**.

**Why:** Fast stack dropping with a configurable key.

**Config:** keybind `nodebuffutils.drop_stack_modifier`, default Left Ctrl (not a JSON field).

**Implementation:** `NodeBuffKeys.java` declares the `KeyMapping` (category via `Identifier`); `NodebuffUtilsClient.java` registers it with `KeyMappingHelper`; `MinecraftMixin.java` `@ModifyExpressionValue` **replaces** the single `hasControlDown()` in `handleKeybinds` with `modifier.isDown()`. It is a REPLACE, not an OR: after rebinding to e.g. `B`, only `B+Q` drops the stack and `Ctrl+Q` no longer does. Known minor regression: Right-Ctrl is not accepted (default is Left Ctrl).

## SDL dedupe NOP patch

**Centerpiece for autoclickers.** Source: `src/main/java/dev/heitorrosa/nodebuffutils/client/SdlDedupePatch.java` (71 lines), called from `NodebuffUtilsClient.onInitializeClient()` at line 12, immediately after config load. It removes the SDL3 dedupe described in [feature 5](#5-click-on-down), so every DOWN-only packet from Cauto becomes a real attack and feature 5 can repeat.

**Mechanism (26.3 bundled SDL3.dll, self-reporting `SDL-3.4.14-62f10da`):**

1. `GetModuleHandleA("SDL3.dll")`; compute `target = base + RVA 0x3d9cc` (base recomputed each launch for ASLR).
2. Read 6 bytes and require the exact sequence `0f 84 fb 01 00 00` — a `je` with a 4-byte displacement — at `src/events/SDL_mouse.c:1004` in `SDL_PrivateSendMouseButton` (`if (buttonstate == source->buttonstate) return;`).
3. `VirtualProtect(target, 6, PAGE_EXECUTE_READWRITE, &old)`, write six `0x90` NOPs, `FlushInstructionCache(GetCurrentProcess(), target, 6)`, then restore the original protection.

**Guards:** null module, byte mismatch, `VirtualProtect` failure, and a `catch (Throwable)` around everything — a native failure can **never** crash client init. Every skip/failure logs to stdout prefixed `[nodebuff-utils]`.

**Version pin (FACT + INFERENCE):** The RVA and bytes are specific to the bundled SDL3 build `3.4.14-62f10da`. If Minecraft ships a different SDL build, the byte guard fails and the patch skips — falling back to first-DOWN-only behaviour. **Not version-universal**: the RVA is one compiled build's address, the 4-byte jump displacement is sensitive to nearby code size, and the internal function has no exported symbol to resolve by name.

**Scope caveat (FACT, also a `shortcut:` comment in the source):** The NOP is **global, not tag-aware**. `RAWMOUSE.ulExtraInformation` is not visible at `SDL_PrivateSendMouseButton`, so *all* redundant DOWNs pass, not just tagged Cauto ones. Benign because hardware never re-sends DOWN while held; upgrade only if a tag-visible patch site is found.

**Platform/dependencies:** **Windows-only** — it uses `kernel32` via JNA; on non-Windows `GetModuleHandleA` fails and the patch skips harmlessly. No new dependency: JNA 5.17.0 was already on the Fabric Loom classpath. The Cauto autoclicker itself is unchanged.

**Testing caveat (FACT):** The patch has **not** been run in-game in the dev environment (no build/game launch was permitted). Relaunch MC 26.3 and hold LEFT with Cauto + breakBlocks to confirm repeated attacks, hitdelayfix cooldown removal, hold-to-mine and right-click still behave.

**Alternative researched, not implemented:** managed `SDL_PushEvent` synthesis plus a `WH_MOUSE_LL` detector is safer and version-independent but larger (~60–100 lines) and needs first-press suppression — see [clickdown-managed-synthesis-feasibility.md](clickdown-managed-synthesis-feasibility.md).

## Research reports

- [click-on-down-older-mc-diff.md](click-on-down-older-mc-diff.md) — click-on-DOWN vs older Minecraft (1.8/1.12) left-click handling, source diff.
- [clickdown-hitdelayfix-root-cause.md](clickdown-hitdelayfix-root-cause.md) — root-cause investigation of click-on-DOWN vs hitdelayfix on 26.3.
- [clickdown-sdl-dedupe-removal-feasibility.md](clickdown-sdl-dedupe-removal-feasibility.md) — feasibility of removing SDL3's per-source/button dedupe (the route this patch takes).
- [clickdown-tagged-packet-feasibility.md](clickdown-tagged-packet-feasibility.md) — tagged-packet repeated-attack routes.
- [clickdown-managed-synthesis-feasibility.md](clickdown-managed-synthesis-feasibility.md) — synthetic SDL event + low-level mouse hook alternative (not implemented).
