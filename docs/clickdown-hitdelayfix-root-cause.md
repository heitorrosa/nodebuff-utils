# Click-on-DOWN vs. hitdelayfix: root-cause investigation (26.3, read-only)

Status: investigation only. No `.java`/`.json` changed, no build, no commit, no game launch.
Task: `[t-mx2emn0d-5fa6;wt-t-mx2emn0d-5fa6]`. Repo HEAD `bc96cd5`. Report date 2026-11-29.

Tags: **[FACT]** = directly observed in bytecode/config/jar/board record. **[INFERENCE]** = conclusion drawn from those facts; no runtime confirmation was possible in this harness.

## 0. Verdict (short)

**[INFERENCE — high confidence] One root cause explains BOTH reported symptoms:** `ClickDownMixin` replaces the vanilla **counter-based** `KeyMapping.consumeClick()Z` gate with a **once-per-tick sampled boolean rising edge** of `KeyMapping.isDown()`. Those are not equivalent signals: the counter accumulates every DOWN event between ticks; the boolean edge can be missed entirely (DOWN+UP between two `handleKeybinds` ticks) or collapsed (N queued clicks → 1 attack). Because our handler **returns the edge instead of calling `consumeClick()` at all** when the toggle is ON, the queued clicks are neither used nor drained.

- Symptom 1 (AC with break-blocks: no attack at all) = the synthesized edge is false at the tick sample, so `startAttack()` is never called; vanilla clicks were discarded.
- Symptom 2 (hitdelayfix loads but "attacks wrong") = hitdelayfix only clears `missTime` when `Minecraft.startAttack()` is invoked; our gate suppresses most invocations, so its cooldown reset never runs for those presses.

**[FACT] H1 as stated is FALSE.** The published 26.3 hitdelayfix build has exactly one mixin, `@Inject(method="startAttack", at=@At("RETURN"))`; it never touches `handleKeybinds` or `consumeClick`. Two redirects do not collide at one instruction here. There is only an *indirect* coupling through whether `startAttack()` is called.

**[FACT/INFERENCE] H2 is only partly supported.** `isDown` does get set on DOWN in 26.3 (`MouseHandler.onButton` calls `KeyMapping.set(Key,true)` on press; SDL button-DOWN `1025` maps to action 1), so a sustained hold does produce one edge. The defect is not "isDown is always false" but "a per-tick boolean edge loses short/sub-tick pulses and collapses multiple queued clicks".

## 1. Sources and artifacts (all evidence is local or cited by exact URL)

| # | Source | What it proves |
|---|--------|----------------|
| S1 | `src/main/java/dev/heitorrosa/nodebuffutils/mixin/ClickDownMixin.java` (repo HEAD `bc96cd5`) | our exact redirect/handler |
| S2 | `C:\Users\Administrator\.gradle\caches\fabric-loom\26.3\minecraft-client.jar`, `javap -p -c`, full dump `C:\Users\Administrator\AppData\Local\Temp\opencode\mc26_Minecraft_javap.txt` | all `handleKeybinds` offsets, `startAttack`, `continueAttack` |
| S3 | same jar, `net.minecraft.client.KeyMapping`, dump `C:\Users\Administrator\AppData\Local\Temp\opencode\mc26_KeyMapping_javap.txt` | `isDown()` / `consumeClick()` are independent signals |
| S4 | mod page `https://www.curseforge.com/minecraft/mc-mods/hitdelayfix`; 26.3 file page `https://www.curseforge.com/minecraft/mc-mods/hitdelayfix/files/9399915`; Curse Maven `curse.maven:hitdelayfix-1068525:9399915` | "Hit Delay Fix (NEW)" by lykiaofficial, Fabric, claims to eliminate attack cooldown; 1.18.2→26.3; a 26.3 build EXISTS: `hitdelayfix-26.3-1.2.6.jar`, file ID 9399915, uploaded 2026-11-01 |
| S5 | actual published jar `https://mediafilez.forgecdn.net/files/9399/915/hitdelayfix-26.3-1.2.6.jar` (HTTP 200; 87 267 bytes; SHA256 `38AACEF9AF33757BB31A11D1673404E9041F9314A86D98A5F9FA51F21B1F1442`), saved `C:\Users\Administrator\AppData\Local\Temp\opencode\hitdelayfix-26.3-1.2.6.jar`, extracted `...\Temp\opencode\hdf26`; `javap -v -p -c` | real 26.3 mixin code, version metadata |
| S6 | `https://spongepowered.github.io/Mixin/api/.../At.html` → 404; used `https://javadoc.io/static/net.fabricmc/sponge-mixin/0.15.0+mixin.0.8.7/org/spongepowered/asm/mixin/injection/At.html`, `https://mixins.microcontrollers.dev/general/ordinal/`, `https://raw.githubusercontent.com/SpongePowered/Mixin/master/src/main/java/org/spongepowered/asm/mixin/injection/Redirect.java` | no-ordinal `@Redirect` matches every candidate instruction |
| S7 | board msg-124 (read-only javap of `MouseHandler.onButton(long,MouseButtonInfo,int)` and `SDLEventHandler.handleMouseButtonEvent` in the same 26.3 jar) | input chain: `KeyMapping.set` on DOWN+UP, `KeyMapping.click` only on DOWN; SDL 1025 → action 1 |
| S8 | board msg-143 / msg-144 / `docs/click-on-down-older-mc-diff.md` | shipped feature and two already-known latent toggle-state defects |

### hitdelayfix source: what is and is not publicly available

**[FACT]** There is **no public source repository or git commit** for this mod. `https://lyki.dev/llms.txt` and `https://lyki.dev/minecraft-mod-development` list it as a download but give no GitHub URL; `https://api.github.com/users/lykiaofficial/repos?per_page=100` returns only `lykiaofficial/lykiaofficial` and `lykiaofficial/version`. CurseForge pages and `media.forgecdn.net` return HTTP 403 here; `mediafilez.forgecdn.net` serves the jar (S5). Therefore the authoritative "source" cited here is the **published 26.3 byte code**, decompiled with `javap`, not a git commit. Do not confuse it with `https://www.curseforge.com/minecraft/mc-mods/hit-delay-fix` (Crixe, Forge 1.8.9) or GitHub `ghast/HitDelayFixMod` (commit `7014f79daaacc5fb30766c756ad0e2de4b5daab5`, `MixinMinecraft.java @Inject(method="clickMouse", at=@At("HEAD"))` setting `leftClickCounter=0`) — different mod, different MC version.

**[FACT]** `fabric.mod.json` (S5): id `hitdelayfix`, version `1.2.6`, client-only, `minecraft >=1.14`, `java >=17`, `fabricloader >=0.15.11`, `fabric-api *`. `hitdelayfix.client.mixins.json`: `required:true`, `package:"com.lyki.mixin.client"`, `compatibilityLevel:"JAVA_25"`, `client:["AttackCooldownMixin"]`, `injectors.defaultRequire:1`. The jar contains exactly one mixin class.

**[FACT]** `AttackCooldownMixin.java` (as emitted by `javap -v`; `SourceFile: "AttackCooldownMixin.java"`, `LineNumberTable` lines 6–7 → source lines 16–17):

```java
@Mixin(Minecraft.class)
public class AttackCooldownMixin {
    @Shadow protected int missTime;

    @Inject(method = "startAttack", at = @At("RETURN"))
    private void afterAttack(CallbackInfoReturnable<Boolean> cir) {
        this.missTime = 0;                    // bytecode: 0 aload_0; 1 iconst_0; 2 putfield missTime:I; 5 return
    }
}
```

**[FACT]** No `@Redirect`, no `@ModifyExpressionValue`, no `handleKeybinds`, no `consumeClick`, no `continueAttack` anywhere in the 26.3 jar. It does not even cancel the callback; it only mutates `missTime` *after* `startAttack()` returns (including the early `return false` path).

## 2. Our implementation (S1, verbatim logic)

```java
@Mixin(Minecraft.class)
public class ClickDownMixin {
    @Shadow private Options options;
    private boolean nodebuffutils$prevAttackDown;

    @Redirect(method = "handleKeybinds",
              at = @At(value = "INVOKE",
                       target = "Lnet/minecraft/client/KeyMapping;consumeClick()Z"))  // NO ordinal
    private boolean nodebuffutils$clickOnDown(KeyMapping instance) {
        boolean down = instance.isDown();
        if (NodebuffUtilsConfig.clickOnDown && instance == this.options.keyAttack) {
            boolean edge = down && !this.nodebuffutils$prevAttackDown;
            this.nodebuffutils$prevAttackDown = down;
            return edge;                       // replaces consumeClick(); never drains clickCount
        }
        return instance.consumeClick();        // other keys / toggle OFF delegate
    }
}
```

**[FACT]** Mixin `Redirect.allow()` javadoc (S6): *"Injection points are in general expected to match every candidate instruction in the target method or slice, except in cases where options such as `At#ordinal` are specified…"* → this handler is woven into **all 15** `consumeClick()Z` calls in `handleKeybinds`. Redirects apply in a later pass (default order 10000 vs. 1000 for other injectors).

## 3. Vanilla 26.3 attack gate — every consumeClick in `handleKeybinds` (S2)

| Bytecode offset | Feeding binding | Role |
|---:|---|---|
| 7 | `keyTogglePerspective` | toggle |
| 93 | `keySmoothCamera` | toggle |
| 138 | `keyToggleSpectatorShaderEffects` | toggle |
| 193 | `keyHotbarSlots[i]` | hotbar (loop, 9×) |
| 288 | `keyInventory` | GUI |
| 349 | `keyQuickActions` | GUI |
| 378 | `keySwapOffhand` | swap |
| 427 | `keyDrop` | drop |
| 504 | `keyAttack` | **using-item drain loop** (dump lines 4937–4942); discard clicks to cancel use; no `startAttack` |
| 520 | `keyUse` | using-item drain |
| 536 | `keyPickItem` | using-item drain |
| 552 | `keyAttack` | **main attack gate** (dump lines 4955–4965) |
| 575 | `keyUse` | `startUseItem()` |
| 595 | `keyPickItem` | `pickBlockOrEntity()` |
| 625 | `keySpectatorHotbar` | spectator |

Main attack loop (S2, `mc26_Minecraft_javap.txt:4955-4965`):

```
545: Options.keyAttack
552: invokevirtual KeyMapping.consumeClick:()Z
555: ifeq 568                       // no click -> skip attack
558: iload_1; 559: aload_0; 560: invokevirtual startAttack:()Z; 563: ior; 564: istore_1
565: goto 545                       // LOOP: drains every queued click, one startAttack() each
```

Tail (S2, lines 5011–5030): `692: iload_1` (attack-this-tick flag) → `703: keyAttack.isDown()` → `713: mouseHandler.isMouseGrabbed()` → `724: continueAttack(boolean)`. If `flag_1` is false and the button is not sampled down, `continueAttack(false)` is called; that method resets `missTime=0` and stops block destruction (S2 lines 3949–3963).

`startAttack()Z` (S2 lines 4027–4048): `1: getfield missTime; 4: ifle 9; 7: iconst_0; 8: ireturn` — **returns false immediately while `missTime > 0`** (no attack at all). A miss sets `missTime = 10` (offsets 37–40; second site ~offset 360–363 via dump). `continueAttack(boolean)` reads `missTime` and returns early when > 0 (offsets 10–26). Only `continueAttack(false)` zeroes it. hitdelayfix's RETURN inject zeroes it on **every** `startAttack()` call.

## 4. Signal semantics (S3, S7)

**[FACT]** `KeyMapping` (`mc26_KeyMapping_javap.txt`): `private boolean isDown;` (line 15), `private int clickCount;` (line 17); `isDown()` = `getfield isDown`; `consumeClick()` (line 250) only tests/decrements `clickCount` and **never reads `isDown`**. `release()` zeroes both. The two signals are independent.

**[FACT]** Input chain (S7): `MouseHandler.onButton` calls `KeyMapping.set(Key, pressed)` on both DOWN and UP, and `KeyMapping.click(Key)` (→ `++clickCount`) **only on `action==1` (DOWN)**; `SDLEventHandler.handleMouseButtonEvent` maps SDL `1025` (button-DOWN) to action 1. So a physical DOWN normally produces both signals, but they are delivered/stored differently; the counter survives between ticks, the boolean does not.

## 5. Symptom 1 — autoclicker with break-blocks: NO attack

Chain of facts → inference:

1. **[FACT]** Autoclicker input is SendInput (user report, m00001), i.e. OS-injected button events, not in-process key calls.
2. **[FACT]** With `clickOnDown=true` (default, `NodebuffUtilsConfig.java:24`) the attack-site call at offset 552 returns `isDown() && !prevDown`, and does **not** call `consumeClick()`.
3. **[FACT]** `handleKeybinds` runs once per tick; `isDown` is a single boolean sampled at offset 552 (and again at 703).
4. **[INFERENCE]** A short DOWN pulse that starts and ends between two ticks is invisible at both samples: no edge at 552 → `startAttack()` not called; `flag_1` false and `isDown` false at 703 → `continueAttack(false)` → `stopDestroyBlock()`. The vanilla `clickCount` increment from that DOWN is left queued but never consumed (our ON branch discards it), so there is no delayed attack either — only a burst later if the toggle is turned OFF (known defect S8(a)).
5. **[INFERENCE]** Successive fast DOWN pulses while the button appears continuously held after the first sample produce only one edge ever (`prevDown` stays true), so after the first press there are no further `startAttack()` calls; with no repeated startAttack, block breaking relies solely on `continueAttack`, which returns early while `missTime > 0`. Net observable result: "no attack at all" from the user's perspective.

**[INFERENCE]** Alternative contributor, not distinguishable without in-game logs: if SDL3 genuinely drops `clickCount` for posted WM DOWNs (earlier INV hypothesis, S7), then relying on `isDown` was necessary — but a once-per-tick sample still cannot recover sub-tick pulses; it must be captured at event time.

## 6. Symptom 2 — hitdelayfix "attacks wrong"

1. **[FACT]** hitdelayfix removes cooldown *only* by setting `missTime = 0` after `startAttack()` returns (§1). It never touches `handleKeybinds`, `consumeClick`, or `continueAttack`.
2. **[FACT]** Vanilla's loop at 545–565 calls `startAttack()` **once per queued click**, so N autoclicker clicks in a tick give N `startAttack()` calls and N hitdelayfix resets.
3. **[FACT]** Our rising edge returns true at most once per press and false for every subsequent `consumeClick()` call in that press (and false for all sampled-missed pulses), so N clicks collapse to 0–1 `startAttack()` call.
4. **[INFERENCE]** Fewer `startAttack()` calls → fewer `missTime=0` resets → the 10-tick `missTime` imposed on a miss survives → attack rate and block-break cadence look "wrong" relative to hitdelayfix alone. This is **not** a loader/instruction conflict (H1 false); it is a behavioral dependency: hitdelayfix's effect is gated on a call our redirect suppresses.
5. **[INFERENCE]** Second-order effect: when the edge does fire on a tick where `startAttack()` returns `false` due to `missTime > 0`, hitdelayfix immediately zeroes `missTime` and the following tick's `continueAttack(true)` (hold-to-mine) attacks at a different cadence than before — another way the user perceives "wrong attacks".

## 7. Hypothesis verdicts

- **H1 (two redirects collide at the attack gate): REJECTED for 26.3 hitdelayfix 1.2.6.** Evidence: S5 jar has exactly one mixin class, `@Inject` at `startAttack` RETURN; no `consumeClick` handler. Load order is irrelevant. **[INFERENCE]** If the user actually runs a *different* hitdelayfix (older Forge 1.8.9 build), that is a different mod and cannot coexist with a 26.3 Fabric build anyway.
- **H2 (isDown not reflecting held DOWN): NOT CONFIRMED as stated.** Evidence: `KeyMapping.set` on DOWN (S7) and `isDown()` returning the field (S3) mean a sustained DOWN should be visible. **[INFERENCE]** The real failure is loss of the *counter* and of sub-tick events; the edge is a lossy adapter, not a reliable click source.

## 8. Fix direction (NOT implemented) — options and trade-offs

**A. Drain vanilla first; synthesize only as fallback (smallest, recommended first step).**
At the attack site only (target by ordinal or by the preceding `GETFIELD Options.keyAttack` at offset 549), make the handler call `instance.consumeClick()` first, remember the result, and return the rising edge **only when the vanilla result is false**. Always update `prevAttackDown` for `keyAttack` regardless of the config toggle.
- Pros: every real click still reaches `startAttack()` → hitdelayfix works; queued clicks no longer accumulate; fixes the toggle-state staleness (S8(a)/(b)); one localized change.
- Cons: if SDL3 truly drops `clickCount` entirely, a short pulse is still missed; N clicks arriving while `isDown` stays true can still collapse to one synthesized attack.
- Must NOT call `startAttack()` from the handler (would double-fire and bypass the `flag_1`/`continueAttack` guard) and must NOT `@Inject` at HEAD.

**B. Capture DOWN at the input event, not at tick sample (robust, larger).**
Inject into `MouseHandler.onButton` (and the SDL3 bridge `SDLEventHandler.handleMouseButtonEvent`) at the DOWN path: when a left-button DOWN is seen and the vanilla counter did not increase, record a pending attack (e.g. increment a small counter or perform the same `KeyMapping.click` the vanilla press path does), then let a narrowed redirect at offset 552 drain one pending attack per tick. Leave `handleKeybinds` otherwise vanilla.
- Pros: preserves every physical DOWN including sub-tick pulses; keeps hitdelayfix's one-call-per-click semantics; no boolean collapse.
- Cons: touches input internals; risk of double-click if SDL3 also increments `clickCount` (guard by observing the counter delta or by deduplicating event IDs); must cover both GLFW and SDL3 event paths and remapped keys; server-side attack validation (cooldown/packet order) still applies. Highest confidence fix for symptom 1, highest regression risk.

**C. Counter instead of boolean (middle ground).**
On each rising edge increment `pendingDownAttacks`; in the redirect return true while the counter > 0 and decrement. Do not rely on `prevDown` alone.
- Pros: multiple press intervals yield multiple `startAttack()` calls; cheap.
- Cons: still tick-sampled — pulses ending between ticks are lost; does not restore vanilla clickCount; hitdelayfix still misses those.

**D. Make the toggle OFF by default / scope it to a per-user config.**
- Pros: eliminates the hitdelayfix interaction for users who do not opt in; zero new mechanics.
- Cons: does not fix the feature for the autoclicker user; merely avoids the conflict.

**Narrowing the redirect (applies to A–C):** drop the ordinal-less `@Redirect` in favour of targeting only the attack call at offset 549/552 (or use the preceding `GETFIELD Options.keyAttack` as anchor). Today the 14 non-attack delegates are behavior-preserving, but a global weave into all 15 sites is unnecessary blast radius and is where the using-item drain at offset 504 can consume the same synthetic edge before the attack gate sees it.

**Verification needed after any fix (not possible here):** in-game with SendInput autoclicker + break-blocks and hitdelayfix installed, confirm (i) attack/block-break occurs on each DOWN, (ii) `missTime`-based cooldown is actually removed while attacking, (iii) hold-to-mine and right-click unchanged, (iv) toggling the option off/on does not burst or drop the first edge.

## 9. Known limits of this report

- **[FACT]** No game launch, no runtime log, no in-game reproduction: every causal step after §4 is tagged INFERENCE.
- **[FACT]** hitdelayfix has no public source commit; the decompiled published jar (SHA256 above) is the best available authority.
- **[FACT]** No `.java`/`.json` edited; no build/commit/push; the report itself is the only filesystem mutation, left UNCOMMITTED.
