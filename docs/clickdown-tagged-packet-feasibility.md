# Tagged-packet repeated-attack feasibility (MC 26.3 / SDL3)

Task: `t-mx2jxav8-a26a`. Read-only research; this file is the deliverable. No `.java`/`.json` was edited and nothing was committed.

## Scope / problem (FACT, from task brief)

- Cauto R17 measured: `SendInput` LEFT **DOWN-only** reaches raw input every time, but SDL 3.4.20 dedupes per `(mouse source, button)` at `src/events/SDL_mouse.c:1004`; injected packets have `hDevice == NULL` -> SDL `mouseID` 0, a source separate from the physical mouse. Only the first DOWN is delivered; DOWN+UP pairs repeat fine. Tagged packets carry `RAWMOUSE.ulExtraInformation == 0x43415554`.
- Shipped Fix A (`src/main/java/dev/heitorrosa/nodebuffutils/mixin/ClickDownMixin.java:22-32`, commit `bd90d49`) reads `isDown()` / `consumeClick()`, which each see only one event, so a held DOWN-only cannot yield repeated attacks.
- Rejected upstream: SendInput re-press flags, `NtUserInjectMouseInput`, virtual HID.

## Evidence chain (FACT)

1. `minecraft-client.jar` -> `com.mojang.blaze3d.platform.SDLEventHandler.handleMouseButtonEvent(SDL_Event)` passes `event.button().button()` (a byte) as first arg of `new MouseButtonInfo(int,int)`; `down = event.type() == 1025` (`SDL_EVENT_MOUSE_BUTTON_DOWN`); `pollEvents()` calls `SDL_PollEvent`.
2. `net.minecraft.client.MouseHandler.onButton(long,MouseButtonInfo,int)` bytecode offsets 532-555: `InputConstants$Type.MOUSE.getOrCreate(MouseButtonInfo.button())`, then `KeyMapping.set(key, down)` and, on down, `KeyMapping.click(key)`. No upper bound on button number. Therefore **SDL button byte N maps directly to MC mouse key code N**.
3. `com.mojang.blaze3d.platform.InputConstants` constants: `MOUSE_BUTTON_LEFT=1`, `RIGHT=3`, `MIDDLE=2`, `MOUSE_BUTTON_4=4`, `MOUSE_BUTTON_5=5`. `InputConstants$Type.MOUSE` registers `key.mouse.4` -> 4. `KeyMapping` has constructor `KeyMapping(String, InputConstants$Type, int, KeyMapping.Category)`.
4. `https://raw.githubusercontent.com/libsdl-org/SDL/main/include/SDL3/SDL_mouse.h`: `SDL_BUTTON_LEFT 1`, `MIDDLE 2`, `RIGHT 3`, `SDL_BUTTON_X1 4`, `SDL_BUTTON_X2 5`; `SDL_BUTTON_MASK(X) = (1u << ((X)-1))`.
5. `https://raw.githubusercontent.com/libsdl-org/SDL/main/src/events/SDL_mouse.c`, `SDL_PrivateSendMouseButton`: `if (down) { type=DOWN; buttonstate |= MASK(button); } else { type=UP; buttonstate &= ~MASK(button); } if (buttonstate == source->buttonstate) { /* Ignore this event, no state change */ return; } source->buttonstate = buttonstate;` - alternating DOWN/UP toggles state, so no dedupe of X1 pairs. Same check exists at `release-3.4.14/src/events/SDL_mouse.c`.
6. `https://raw.githubusercontent.com/libsdl-org/SDL/main/src/video/windows/SDL_windowsevents.c`: mapping table `{ RI_MOUSE_BUTTON_4_DOWN, SDL_BUTTON_X1, true }, { RI_MOUSE_BUTTON_4_UP, SDL_BUTTON_X1, false }`. Windows XBUTTON1 raw input -> SDL button 4.
7. `https://raw.githubusercontent.com/libsdl-org/SDL/main/include/SDL3/SDL_events.h`: `SDL_EVENT_MOUSE_MOTION=0x400`, so `SDL_EVENT_MOUSE_BUTTON_DOWN=0x401=1025`, `UP=0x402=1026`. `SDL_MouseButtonEvent`: `type, reserved, timestamp, windowID, which, button, down, clicks, padding, x, y`.
8. `net.minecraft.client.Minecraft.handleKeybinds()` bytecode: `keyAttack.consumeClick()` at 549-555 followed by `startAttack()` (the site ClickDownMixin's `ordinal=11` redirects); `continueAttack(boolean)` at 724. `startAttack()` is private.
9. Repo patterns: `NodeBuffKeys.java:8-12` declares a static `KeyMapping`; `NodebuffUtilsClient.java:13` registers it with `KeyMappingHelper.registerKeyMapping(...)`.
10. `mojang_minecraft_info.json` for 26.3 lists `net.java.dev.jna:jna:5.17.0`, `net.java.dev.jna:jna-platform:5.17.0`, `org.lwjgl:lwjgl-sdl:3.4.3` + `natives-windows`. JNA platform exposes `User32.SetWindowsHookEx(int, HOOKPROC, HINSTANCE, int)`, `CallNextHookEx`, `UnhookWindowsHookEx`, `GetMessage`; `WinUser.WH_MOUSE_LL = 14`; `WinUser$MSLLHOOKSTRUCT` has `dwExtraInfo`. LWJGL-SDL exposes `org.lwjgl.sdl.SDLEvents.SDL_PushEvent(SDL_Event)`, `SDL_Event.type(int)`, `SDL_Event.button()`, and `SDL_MouseButtonEvent.set(int,long,int,int,byte,boolean,byte,float,float)`.
11. The bundled native jar entry is `windows/x64/org/lwjgl/sdl/SDL3.dll` (2,983,936 bytes); ASCII scan finds exports `SDL_PushEvent`, `SDL_PollEvent`, `SDL_GetMouseState`, `SDL_GetGlobalMouseState`, and version string `SDL-3.4.14-62f10da`.
12. `https://wiki.libsdl.org/SDL3/SDL_PushEvent`: "Pushing device input events onto the queue doesn't modify the state of the device within SDL." Returns false when filtered/queue full.

## Route 1 - Pure-Java XBUTTON1 / mouse-4 lane (recommended)

**Viability: high (FACT for the MC/SDL side; INFERENCE that Cauto can emit X1 pairs).** Bind a second `KeyMapping` with key code **4** (`InputConstants.MOUSE_BUTTON_4`, equivalently `InputConstants.Type.MOUSE.getOrCreate(4)`), register it via the already-used `KeyMappingHelper.registerKeyMapping`, then OR its `consumeClick()` into the existing `ordinal=11` redirect on `keyAttack`. Exact key code is **4**. Each X1 DOWN+UP pair from Cauto reaches MC as a state toggle (evidence 5-6), increments `clickCount` via `KeyMapping.click`, and `consumeClick()` yields one attack per pair. No native code, no dedupe manipulation, no interference with LEFT held for mining.

Mod-side change: ~1 `KeyMapping` + 1 register line + ~2 lines in `ClickDownMixin` + 1 lang entry. Cauto-side change: emit `MOUSEEVENTF_XDOWN/XUP` with `XBUTTON1` instead of LEFT DOWN-only (sender change; cannot be verified from this repo).

**Confidence: High** for binding/routing; **Medium** for end-to-end until Cauto pair emission is confirmed.

## Route 2 - JNA `WH_MOUSE_LL` hook

Set a low-level mouse hook (`WH_MOUSE_LL=14`) from a dedicated thread with a `GetMessage` loop, read `MSLLHOOKSTRUCT.dwExtraInfo == 0x43415554`, call `CallNextHookEx`, marshal the attack to the MC main thread. Feasible with zero new dependencies (evidence 10) but global-hook callback risk, Windows-only, and substantially more code/thread lifecycle handling than Route 1.

**Confidence: Medium** (API surface verified; runtime hook behavior not tested).

## Route 3 - `SDL_PushEvent` via LWJGL-SDL against bundled SDL3.dll

Export `SDL_PushEvent` exists in the bundled DLL and is bound by `org.lwjgl.sdl.SDLEvents`; the DLL is loaded by LWJGL from the existing natives jar (`windows/x64/org/lwjgl/sdl/SDL3.dll`), so no DLL is shipped and no `System.loadLibrary` is needed. Push `SDL_EVENT_MOUSE_BUTTON_UP` (1026), `button=1`, `which=0` after each delivered attack to clear `source->buttonstate`'s LEFT bit so the next injected DOWN is no longer deduped. Caveats: `SDL_PushEvent` does not itself change device state (evidence 12), so timing depends on MC's next `SDL_PollEvent`; an artificial UP can cancel a physical LEFT hold; the bundled DLL self-reports **3.4.14**, not the 3.4.20 Cauto measured (both contain the dedupe check, but behavior must be verified empirically).

**Confidence: Medium** - API/binding verified; dedupe-reset trick inferred, not runtime-tested.

## Ranking (smallest complete change first)

| Route | Mod code | Crash risk | Native DLL | Windows lock-in | Cauto change |
|---|---|---|---|---|---|
| 1. XBUTTON1 lane | ~4-5 lines | Very low | None | No | Yes (emit X1 DOWN+UP) |
| 3. `SDL_PushEvent` UP reset | ~10-15 lines | Medium (native call, queue/state timing) | Bundled SDL3.dll (already present) | Yes (Windows raw input path) | No |
| 2. JNA `WH_MOUSE_LL` hook | ~30-50 lines + thread | High (global hook, callback lifecycle) | JNA native (already present) | Yes | No |

## Recommendation

**Do Route 1 first.** It is the smallest complete change, is pure Java, uses the existing keybinding/register pattern and the already-verified `consumeClick()` redirect, is platform-independent, and completely avoids SDL's dedupe state and LEFT-state interference. Key reason: X1 DOWN+UP pairs are guaranteed to alternate SDL buttonstate, so every Cauto pair becomes a real MC click. If Cauto cannot be changed, fall back to Route 3; do not attempt Route 2 unless tag-filtering at the Windows message layer is required.

## Unresolved

- Whether Cauto's sender can emit XBUTTON1 DOWN+UP pairs (no Cauto source in this worktree). ASK main/Cauto owner before implementation; all other facts above are determined.
- Bundled SDL3.dll is 3.4.14 while Cauto measured 3.4.20; dedupe logic exists in both, but runtime parity is unverified.
- No runtime test was run (read-only, no build), so end-to-end attack repetition is INFERENCE, not measurement.