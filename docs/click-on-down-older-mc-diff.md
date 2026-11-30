# click-on-DOWN vs older Minecraft (1.8 / 1.12) left-click handling — source diff

**Date:** 2026-11-29
**Scope:** READ-ONLY investigation. No `.java`/`.json` edited, no build, no commit. No in-game runtime test was possible in this environment (no Minecraft 26.3 client was launched; the brief forbids building). Claims about *our* code are static reads of the current files plus the 26.3 facts already established by INV-3 in the brief; claims about *old* code are quoted from real fetched sources below.

Tags: **[FACT]** = directly quoted from a cited source or current file; **[INFERENCE]** = reasoned from cited facts, not stated verbatim anywhere.

---

## 1. Sources (all fetched live for this report)

| ID | Version | Exact URL (raw) | Pin / path | What it supplied |
|----|---------|-----------------|-----------|------------------|
| S1 | 1.8.9 | `https://raw.githubusercontent.com/KhoiBruh/OptimizedMCP-1.8.9/main/src/main/java/net/minecraft/client/Minecraft.java` | branch `main`, commit `e6a19326881dac1492d0fcf1591d4a96cd2b3f9c` (2026-02-11); blob: `https://github.com/KhoiBruh/OptimizedMCP-1.8.9/blob/main/src/main/java/net/minecraft/client/Minecraft.java` | `runTick` mouse loop, `clickMouse()`, `sendClickBlockToController()`, `leftClickCounter` |
| S2 | 1.8.9 | `https://raw.githubusercontent.com/KhoiBruh/OptimizedMCP-1.8.9/main/src/main/java/net/minecraft/client/settings/KeyBinding.java` | same commit | `onTick`, `setKeyBindState`, `isPressed`, `isKeyDown`, `pressTime` |
| S3 | 1.12.2 | `https://raw.githubusercontent.com/KealJones/mc-1.12.2-source_files/master/src/minecraft/net/minecraft/client/Minecraft.java` | branch `master`, commit `12ae74ca50912e7f3fe279eeabd3ec02526856e6` (2019-09-16); blob: `https://github.com/KealJones/mc-1.12.2-source_files/blob/master/src/minecraft/net/minecraft/client/Minecraft.java` | same four pieces, renamed for 1.12 (`runTickMouse`, `processKeyBinds`, `player`, `RayTraceResult`) |
| S4 | 1.12.2 | `https://raw.githubusercontent.com/KealJones/mc-1.12.2-source_files/master/src/minecraft/net/minecraft/client/settings/KeyBinding.java` | same commit | `onTick`, `setKeyBindState`, `isPressed`, `isKeyDown`, `pressTime` |
| S5 | 1.12 (cross-check) | `https://raw.githubusercontent.com/Wharaden/MCP-1.12/master/Desktop/MCP%201.12/src/minecraft/net/minecraft/client/Minecraft.java` | branch `master`, commit `d8c8881d71a34f48c63251fe9dfc85c2c821544b` (2018-01-31) | independent MCP dump; same `keyBindAttack.isPressed()`, `clickMouse()`, `sendClickBlockToController()`, `KeyBinding.onTick(...)` |
| S6 | 26.3-era (1.21.11 mapped source, modern input API) | `https://raw.githubusercontent.com/H1lkaaaGD/Minecraft_1.21.11_Source/main/net/minecraft/client/KeyMapping.java` | branch `main` | `clickCount`, `click()`, `consumeClick()`, `release()` |
| S7 | 26.3-era | `https://raw.githubusercontent.com/H1lkaaaGD/Minecraft_1.21.11_Source/main/net/minecraft/client/MouseHandler.java` | branch `main` | `onButton`: `action == 1` → `KeyMapping.set(...)` + `KeyMapping.click(...)` |
| S8 | ours | `src/main/java/dev/heitorrosa/nodebuffutils/mixin/ClickDownMixin.java:22-31`, `NodebuffUtilsConfig.java:24`, brief lines 6-10 (INV-3) | repo HEAD `bc96cd5` | current implementation + 26.3 offset facts |

Note on S6/S7: 26.3 itself was not fetched (no public mapped source was located and the brief forbids fabricating bytecode). S6/S7 are the immediately preceding Mojang-mapped implementation of the *same* `clickCount`/`consumeClick`/`onButton` mechanism that INV-3 measured in 26.3 (brief lines 10); they are used only to characterise the mechanism, not to claim 26.3 line numbers.

---

## 2. Old behavior, extracted (1.8.9 + 1.12.2)

### 2.1 The input primitives — an event counter **and** a held-state flag, separate

**[FACT] 1.8.9 (S2, `KeyBinding.java`):**
```java
public static void onTick(int keyCode) {
    if (keyCode != 0) {
        KeyBinding keybinding = hash.lookup(keyCode);
        if (keybinding != null) ++keybinding.pressTime;
    }
}
public static void setKeyBindState(int keyCode, boolean pressed) {
    if (keyCode != 0) {
        KeyBinding keybinding = hash.lookup(keyCode);
        if (keybinding != null) keybinding.pressed = pressed;
    }
}
public boolean isKeyDown() { return pressed; }
public boolean isPressed() {
    if (pressTime == 0) return false;
    else { --pressTime; return true; }
}
```

**[FACT] 1.12.2 (S4, `KeyBinding.java`)** is structurally identical (`KEYBIND_ARRAY`/`HASH`, `pressed`, `pressTime`), with explicit Javadoc:
> `isKeyDown()` — "Returns true if the key is pressed (used for continuous querying). Should be used in tickers."
> `isPressed()` — "Returns true on the initial key press. For continuous querying use isKeyDown(). Should be used in key events."

**[FACT] raw mouse events (1.8.9 S1 `runTick`; 1.12.2 S3 `runTickMouse`):**
```java
while (Mouse.next()) {
    int i = Mouse.getEventButton();
    KeyBinding.setKeyBindState(i - 100, Mouse.getEventButtonState());   // held state
    if (Mouse.getEventButtonState()) {                                  // DOWN only
        ... KeyBinding.onTick(i - 100);                                // press-edge counter
    }
}
```
LWJGL `Mouse.getEventButtonState()` is true on press, false on release. Release **only** clears `pressed`; it never calls `onTick`. **[INFERENCE]** so the old client had no release-triggered attack.

### 2.2 Where the attack and the mining were dispatched

**[FACT] 1.12.2 (S3, `processKeyBinds()`, confirmed present in 1.8.9 S1):**
```java
if (this.player.isUsingItem()) {
    if (!this.gameSettings.keyBindUseItem.isKeyDown()) this.playerController.onStoppedUsingItem(this.player);
    while (true) { if (!this.gameSettings.keyBindAttack.isPressed()) { /* drain use / pickblock presses */ ... break; } this.clickMouse(); }
} else {
    while (this.gameSettings.keyBindAttack.isPressed()) { this.clickMouse(); }   // ONE attack per queued press
    while (this.gameSettings.keyBindUseItem.isPressed()) { this.rightClickMouse(); }
    while (this.gameSettings.keyBindPickBlock.isPressed()) { this.middleClickMouse(); }
}
this.sendClickBlockToController(this.currentScreen == null
        && this.gameSettings.keyBindAttack.isKeyDown() && this.inGameHasFocus);  // held -> mining
```
1.8.9 S1 has the same shape with `thePlayer.isUsingItem()` and `isKeyDown()`.

**[FACT] 1.8.9 S1 / 1.12.2 S3 `clickMouse()`:**
```java
if (leftClickCounter <= 0) {
    ... switch (objectMouseOver.typeOfHit) {
        case ENTITY: playerController.attackEntity(player, objectMouseOver.entityHit); break;
        case MISS:   if (playerController.isNotCreative()) leftClickCounter = 10; break;
        /* BLOCK case -> clickBlock / damage start */
    }
}
```
**[FACT] 1.8.9 S1 / 1.12.2 S3 `sendClickBlockToController(boolean leftClick)`:**
```java
if (!leftClick) leftClickCounter = 0;
if (leftClickCounter <= 0 && !player.isUsingItem()) {
    if (leftClick && objectMouseOver != null && typeOfHit == BLOCK) {
        ... playerController.clickBlock(blockpos, sideHit);   // hold-to-mine
    }
}
```
**[FACT]** `if (leftClickCounter > 0) --leftClickCounter;` runs every tick (1.8.9 S1; 1.12.2 S3 `runTick()` right after `this.runTickMouse()`). `leftClickCounter = 10000` on focus gain and while a GUI screen is open (both versions).

### 2.3 The four answers the brief asks for

1. **Press edge or held?** **[FACT]** Attack = `while (isPressed())` = consuming press-edge counter (§2.1-2.2). Held state `isKeyDown()` drives *only* `sendClickBlockToController` (mining), never `clickMouse`. Release does nothing.
2. **Attack on release?** **[FACT]** No. `onTick` is called only when `Mouse.getEventButtonState()` is true; `isPressed()` is never fed by release.
3. **Does one DOWN both attack and begin mining?** **[INFERENCE]** Yes: the same DOWN sets `pressTime++` (→ one `clickMouse()` in that tick) and `pressed=true` (→ `sendClickBlockToController(true)` mining on that and subsequent ticks). `leftClickCounter` only throttles the *mining* start / MISS timing; it does not gate the entity attack itself.
4. **Queued clicks?** **[FACT]** Yes — `pressTime` accumulates one per physical DOWN event (including several DOWNs inside one frame) and is drained by the `while (isPressed())` loop within the same tick. **[FACT]** 26.3-era equivalent is `clickCount`: `MouseHandler.onButton` does `KeyMapping.set(key, pressed)` and, only when `pressed` (`action == 1`), `KeyMapping.click(key)` → `++clickCount` (S7/S6); vanilla `consumeClick()` decrements by one per call (S6).

---

## 3. Our implementation (for the side-by-side)

**[FACT] S8, `ClickDownMixin.java:22-31`:**
```java
@Redirect(method = "handleKeybinds", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/KeyMapping;consumeClick()Z"))
private boolean nodebuffutils$clickOnDown(KeyMapping instance) {
    boolean down = instance.isDown();
    if (NodebuffUtilsConfig.clickOnDown && instance == this.options.keyAttack) {
        boolean edge = down && !this.nodebuffutils$prevAttackDown;
        this.nodebuffutils$prevAttackDown = down;
        return edge;
    }
    return instance.consumeClick();
}
```
**[FACT] S8:** `clickOnDown = true` by default (`NodebuffUtilsConfig.java:24`). The hold-to-mine path (`handleKeybinds` offset 703, `keyAttack.isDown()` → `continueAttack`) is untouched; the attack call site replaced is offset 552 (`keyAttack.consumeClick()` → `startAttack`) per INV-3 (brief line 10). Right-click consume at offset 568 is also untouched. The redirect has no `ordinal`, so it intercepts *all* `consumeClick()` invocations in `handleKeybinds`, but non-attack mappings immediately delegate (line 30).

---

## 4. Side-by-side diff

| Behavior | 1.8 / 1.12 (S1–S5) | 26.3 vanilla (S6/S7 + INV-3) | Ours (S8, toggle ON) | Match? |
|---|---|---|---|---|
| Trigger source | event counter `pressTime`, fed by `onTick` on DOWN | event counter `clickCount`, fed by `click()` on `action==1` | held-state `isDown()` sampled once per frame, rising edge | **[INFERENCE] core intent matches, source differs** |
| Edge computed | `isPressed()` consumes `pressTime` | `consumeClick()` consumes `clickCount` | `down && !prevAttackDown` | **[FACT]** equivalent for one DOWN spanning ≥1 frame |
| Attack on held | no (`isDown`/`isKeyDown` never calls `clickMouse`) | no (`isDown()` → `continueAttack` only) | no (edge false while held) | **[FACT] match** |
| Attack on release | no | no | no | **[FACT] match** |
| One DOWN → attack **and** mining | yes (`isPressed` + `isKeyDown` same tick) | yes (consume edge + `isDown` hold path) | yes (redirect edge + untouched hold path) | **[FACT] match** |
| Counter drained per press event | all queued presses in the same tick (`while`) | one per frame at the attack call site | **never** while toggle ON | **[FACT] DIVERGENCE (quirk a)** |
| Sub-frame DOWN+UP pair | counted and attacked same tick | counted; attacked on a later frame | missed if `isDown` false at sample | **[INFERENCE] DIVERGENCE (limit)** |
| Edge-state bookkeeping | `pressTime`/`pressed` always updated by every event | `clickCount`/`isDown` always updated | `prevAttackDown` updated **only** in toggle-ON branch | **[FACT] DIVERGENCE (quirk b)** |
| Focus/GUI reset | `leftClickCounter = 10000`, `unPressAllKeys` | `KeyMapping.release()` zeroes `clickCount`, clears `isDown` | no explicit reset of `prevAttackDown` | **[INFERENCE] low impact (see §5)** |

---

## 5. The two known quirks, assessed against old behavior

### Quirk (a) — toggle-ON branch never drains `consumeClick`

**[FACT]** `ClickDownMixin.java:25-29` returns the synthesized edge without ever calling `instance.consumeClick()`, while `MouseHandler.onButton` increments `clickCount` on every DOWN (S7). Every press made while the toggle is ON therefore leaves an unconsumed count. Old MC's `pressTime` was drained by `while (isPressed())` in the same tick (§2.3); 26.3 vanilla drains one per frame at the same call site we replaced.

**[INFERENCE] Real in-game difference:** turn the toggle OFF after N presses were accumulated and each subsequent frame's now-delegating `consumeClick()` returns true once → up to N consecutive attacks ("burst on toggle-off"). Also, an autoclicker that produces several DOWN events inside one frame leaves a residual count that is never attacked while ON. Mitigating facts: `KeyMapping.release()` zeroes `clickCount` on focus loss (S6), and a normal human click is one DOWN per frame, so the residue is usually 1. Old MC has no toggle, hence no analogous state — this is a divergence introduced by our toggle, not by old semantics.

### Quirk (b) — `prevAttackDown` not updated while toggle OFF

**[FACT]** `this.nodebuffutils$prevAttackDown = down;` sits inside the `if (clickOnDown && instance == keyAttack)` block (`ClickDownMixin.java:25-28`); the toggle-OFF path (line 30) does not touch it.

**[INFERENCE] Real in-game difference, two directions:**
- Press and release the key while toggle is OFF, then toggle ON and press again: `prevAttackDown` was left `true` from the last ON frame, so the new DOWN computes `true && !true == false` → **first attack missed**.
- Hold the key across toggling ON (it was DOWN while OFF): stale `prevAttackDown == false` → an immediate **spurious attack** on toggle-on.

Old MC has no toggle, so no analogue; but a client-side config toggle is a normal user action and the state bug is fully avoidable.

### Not quirks / no fix warranted

- **No release attack, no held attack** — already faithful to old MC (§4); do not "fix".
- **Hold-to-mine coexistence** — the untouched `isDown()` path already gives old behavior; do not touch.
- **Exactly N attacks for N sub-frame DOWNs** — old MC's `while (isPressed())` could attack N times in one tick, but a `@Redirect` returns a single boolean and can fire at most one `startAttack` per call site. Matching N would require replacing the call site with a loop / event hook — a structural change, not warranted for this mod's goal. Document as a known limit instead.

---

## 6. Verdict

> **PARTIAL.** The *core* trigger is faithful to 1.8/1.12: attack on the DOWN edge, none on release, none while held, one per press, and the same DOWN also starts mining. But two concrete behavioral mismatches remain around the config toggle — an undrained `clickCount` queue (delayed/burst attacks after toggling off, missed autoclicker presses) and a stale `prevAttackDown` (missed first edge or spurious attack when toggling on) — plus the unavoidable state-sampling limit for multiple DOWN events inside one frame. Not DIVERGENT (the mainline semantics match); not FAITHFUL (real mismatches exist and are fixable).

---

## 7. Fix proposals (exact code, only where a real mismatch exists)

Both changes stay inside `ClickDownMixin.java` and touch no other file. Line numbers refer to the current file (S8).

### Fix 1 — quirk (b): keep `prevAttackDown` current for the attack key in all toggle states

Replace lines 23-31 with:
```java
    private boolean nodebuffutils$clickOnDown(KeyMapping instance) {
        boolean down = instance.isDown();
        if (instance == this.options.keyAttack) {
            boolean edge = down && !this.nodebuffutils$prevAttackDown;
            this.nodebuffutils$prevAttackDown = down;          // always, not only when ON
            if (NodebuffUtilsConfig.clickOnDown) {
                return edge;
            }
        }
        return instance.consumeClick();
    }
```
Why: `prevAttackDown` now tracks the attack key while the feature is OFF, so toggling ON cannot inherit a stale edge. Guarding on `instance == keyAttack` prevents other mappings' `isDown()` from clobbering it (the redirect intercepts every `consumeClick` call site).

### Fix 2 — quirk (a): drain the queued clicks while ON

Inside the `if (NodebuffUtilsConfig.clickOnDown)` block above, drain before returning. Recommended variant (preserves an attack for a queued press whose DOWN+UP both happened inside one frame, matching old MC's event-counter intent):
```java
            if (NodebuffUtilsConfig.clickOnDown) {
                boolean queued = false;
                while (instance.consumeClick()) {
                    queued = true;                            // drain; no deferred burst on toggle-off
                }
                return edge || queued;
            }
```
Minimal variant if changing attack timing is undesirable — just drain, keep pure rising-edge semantics:
```java
            if (NodebuffUtilsConfig.clickOnDown) {
                boolean edge = down && !this.nodebuffutils$prevAttackDown;
                this.nodebuffutils$prevAttackDown = down;
                while (instance.consumeClick()) { }            // discard queue, avoid toggle-off burst
                return edge;
            }
```
Both eliminate unbounded accumulation and the toggle-off burst. `consumeClick()` here is a direct call from our handler, so it is not re-redirected (the mixin only intercepts the call site in `handleKeybinds`). No other file/config change is needed.

### Explicitly NOT proposed
No change to `MinecraftMixin.java`, `NodebuffUtilsConfig.java`, the hold-to-mine path, right-click, or any event-handling rewrite. No fix for exact N-attacks-per-frame parity (structural limit, §5).

---

## 8. Verification status / limitations

- **[FACT]** Old-version behavior was verified by fetching real mapped sources (S1–S5) and by `must_contain` probes confirming each quoted statement exists verbatim in the cited files: `while (gameSettings.keyBindAttack.isPressed()) clickMouse()`, `sendClickBlockToController(... keyBindAttack.isKeyDown() ...)`, `KeyBinding.onTick(i - 100)`, `leftClickCounter = 10000`, `leftClickCounter = 10`, `--leftClickCounter`, `playerController.clickBlock(`, plus `KeyBinding.onTick`/`setKeyBindState`/`isPressed`/`isKeyDown` bodies.
- **[FACT]** No build, no runtime/in-game test: the brief forbids building and no runtime harness exists here. The 26.3 offset facts come from the prior INV-3 investigation recorded in the brief (lines 6-10), not from a new decompile in this lane.
- **[INFERENCE]** All statements about *what a user would feel* (burst, missed first edge) are reasoned from the quoted code paths, not observed in game.
- This file is the only change; it is left **UNCOMMITTED** for main to review.
