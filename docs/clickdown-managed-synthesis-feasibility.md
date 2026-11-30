# Managed SDL_PushEvent synthesis feasibility (MC 26.3 / SDL3)

Task: `t-mx2kwbxx-70aa`. Read-only research; this file is the only deliverable. No `.java`/`.json` was edited, no build, no commit/push. Companion docs: `docs/clickdown-tagged-packet-feasibility.md`, `docs/clickdown-sdl-dedupe-removal-feasibility.md`.

## Bottom line (FACT + INFERENCE)

- **Synthetic DOWN alone suffices.** MC 26.3 `MouseHandler.onButton` never reads a device held-state bitmask; it acts only on the queued event. No UP is needed (and pushing an UP risks cancelling a real LEFT hold).
- A synthetic `SDL_EVENT_MOUSE_BUTTON_DOWN` (1025, button byte 1) pushed via LWJGL `SDLEvents.SDL_PushEvent` **does reach** the same `handleKeybinds` ordinal-11 `keyAttack.consumeClick()` -> `startAttack()` path as a normal LEFT press, provided `button.windowID` is MC's SDL window ID.
- Smallest reliable tagged-press detector: **JNA `WH_MOUSE_LL` hook** (`MSLLHOOKSTRUCT.dwExtraInfo == 0x43415554`) on a dedicated thread, marshalling to `Minecraft.getInstance().execute()`. Raw input (`RIDEV_INPUTSINK`) is **safer but substantially larger** (JNA 5.17.0 has no ready-made raw-input structs/functions).
- **Ranking:** the native NOP patch is **smaller in code**; managed synthesis is **safer** and more version-independent. Both are Windows-locked.

## Q1 - Does MC read SDL_GetMouseState for held state? (FACT: no)

Evidence: `javap -c -p` on `C:\Users\Administrator\.gradle\caches\fabric-loom\26.3\minecraft-client.jar`.

- `com.mojang.blaze3d.platform.SDLEventHandler.handleMouseButtonEvent(SDL_Event)`: offsets 0-4 `event.button()`; 5-20 `event.type() == 1025` -> `down` int; 21-35 `new MouseButtonInfo(event.button().button() /* byte */, SDLKeyboard.SDL_GetModState() /* short */)`; 37-41 `getWindowHandle(event)`; 43-58 `minecraft.execute(lambda)`. **No `SDL_GetMouseState` call.** `lambda$handleMouseButtonEvent$0(long,MouseButtonInfo,int)` offsets 0-14 -> `minecraft.mouseHandler.onButton(window, info, down)`.
- `net.minecraft.client.MouseHandler.onButton(long,MouseButtonInfo,int)`: offsets 0-25 window filter (`window == 0 || window != minecraft.getWindow().handle()` -> return); 59-70 `down = (arg4 == 1)`; 72-104 `activeButton = info` / `mousePressedTime = Blaze3D.getTime()` (or `activeButton = null` on UP); 529-536 `InputConstants.Type.MOUSE.getOrCreate(info.button())`; 541-545 `KeyMapping.set(key, down)`; 548-555 `if (down) KeyMapping.click(key)`. **No device-state read anywhere in `onButton`.**
- The only state queries in `MouseHandler` are in `resyncMousePosition()`: `SDL_GetGlobalMouseState` (offset 40) and `SDL_GetMouseState` (offset 105); both returned int bitmasks are immediately `pop`ped (offsets 43, 108) and discarded - only the `FloatBuffer` x/y are used for `xpos`/`ypos`.
- **Conclusion:** a synthetic DOWN alone produces a full MC-side press/attack. An UP+DOWN pair is NOT required. Keep the synthetic event DOWN-only; never push an artificial UP (it would clear `activeButton` and could cancel a physical LEFT hold).
- **Window-ID requirement:** `onButton` early-returns unless the `long` from `SDL_GetWindowFromEvent` equals `Minecraft.getWindow().handle()`. Set `button.windowID(SDLVideo.SDL_GetWindowID(mc.getWindow().handle()))` (javap: `org.lwjgl.sdl.SDLVideo.SDL_GetWindowID(long):int`); `button.which` is ignored by MC and can be 0.
- **Flush timing (verified, lower risk than previously noted):** `SDLEventHandler.pumpEvents()` = `flushInputEvents()` + `pollEvents()`; `flushInputEvents()` calls `SDL_PumpEvents()` then `SDL_FlushEvents(768,4871)`. However the active game loop calls `RenderSystem.pollEvents(sdlEventHandler)` at `Minecraft` offset 87, which calls `SDLEventHandler.pollEvents()` directly - **no flush**. `flushInputEvents()` (offset 1496) and `pumpEvents()` (offset 3275) are in MC construction/init; `RenderSystem.pumpEvents()` (offsets 285, 166) is in loading-screen/integrated-server loops. So in normal gameplay a pushed event survives to the next `SDL_PollEvent`. Still validate during loading phases. `RenderSystem.isFrozenAtPollEvents()` watchdogs >200 ms in poll - do not block in event callbacks.

## Q2 - Can a synthetic DOWN reach handleKeybinds ordinal-11? (FACT: yes, statically)

Chain, each step javap-verified in the 26.3 jar / lwjgl-sdl 3.4.3 jar:

1. `SDLEvents.SDL_PushEvent(SDL_Event):boolean` is bound; constants `SDL_EVENT_MOUSE_BUTTON_DOWN = 1025`, `UP = 1026`. `SDL_Event.type(int)`, `SDL_Event.button(Consumer<SDL_MouseButtonEvent>)`; `SDL_MouseButtonEvent.set(int type, long timestamp, int windowID, int which, byte button, boolean down, byte clicks, float x, float y)` (also fluent setters `button(byte)`, `down(boolean)`, `clicks(byte)`, `windowID(int)`).
2. `SDLEventHandler.pollEvents()` loops `SDLEvents.SDL_PollEvent`; `lookupswitch 1025/1026` dispatches to `handleMouseButtonEvent` (offset 159). No check of `which` or `clicks` on the MC side.
3. `onButton` -> `KeyMapping.set(MOUSE 1, true)` + `KeyMapping.click(...)`, incrementing the consume count. `Minecraft.handleKeybinds()` bytecode offsets 552 `Options.keyAttack.consumeClick()` -> 560 `startAttack()` (ordinal-11). One synthetic DOWN = one attack.
4. SDL dedupe is bypassed: `SDL_PushEvent` pushes a ready-made event onto the queue rather than going through `SDL_SendMouseButton`/`SDL_PrivateSendMouseButton` where the `buttonstate == source->buttonstate` check lives (`src/events/SDL_mouse.c:1004`, per companion doc). `https://wiki.libsdl.org/SDL3/SDL_PushEvent`: "Pushing device input events onto the queue doesn't modify the state of the device within SDL." Returns false if filtered/queue full - check the boolean.

Sketch (main thread only):
```
Minecraft mc = Minecraft.getInstance();
try (MemoryStack st = MemoryStack.stackPush()) {
  SDL_Event ev = SDL_Event.calloc(st);
  ev.type(SDLEvents.SDL_EVENT_MOUSE_BUTTON_DOWN); // 1025
  ev.button(b -> b.type(1025).timestamp(0)
      .windowID(SDLVideo.SDL_GetWindowID(mc.getWindow().handle()))
      .which(0).button((byte) 1).down(true).clicks((byte) 1).x(0).y(0));
  if (!SDLEvents.SDL_PushEvent(ev)) { /* log: filtered/queue full */ }
}
```
Confidence: High for the static path; Medium until an in-game run confirms delivery (event filters/watermark were not verified).

## Q3 - Detector: WH_MOUSE_LL vs RIDEV_INPUTSINK raw input

Facts:

- JNA 5.17.0 (`jna-platform-5.17.0.jar`) already exposes everything for `WH_MOUSE_LL`: `WinUser.WH_MOUSE_LL = 14`; `WinUser.LowLevelMouseProc` with `LRESULT callback(int nCode, WPARAM wParam, MSLLHOOKSTRUCT lParam)`; `WinUser.MSLLHOOKSTRUCT` (pt, mouseData, flags, time, `ULONG_PTR dwExtraInfo`; FieldOrder confirmed in JNA source); `User32.SetWindowsHookEx(int, HOOKPROC, HINSTANCE, int)`, `CallNextHookEx`, `UnhookWindowsHookEx`, `GetMessage(MSG,HWND,int,int)`. `ULONG_PTR extends IntegerType` -> `getValue():long`; `WPARAM.longValue()`.
- JNA 5.17.0 has **no** `RAWINPUTDEVICE`, `RAWMOUSE`, `RAWINPUTHEADER`, `RAWINPUT` classes and **no** `RegisterRawInputDevices`/`GetRawInputData` bindings (only `GetRawInputDeviceList`). Raw input therefore needs hand-written `Structure`s + native function declarations + a hidden `HWND_MESSAGE` window and `WndProc` to receive `WM_INPUT`.
- MS docs (`https://learn.microsoft.com/en-us/windows/win32/winmsg/lowlevelmouseproc`): hook runs in the **installing thread's** context, which must have a message loop; exceeding `LowLevelHooksTimeout` (max 1000 ms since Win10 1709) causes **silent removal**; MS explicitly recommends a dedicated thread that hands work off, and prefers raw input for low-level monitoring. `MSLLHOOKSTRUCT` docs: `dwExtraInfo` is `ULONG_PTR`; `LLMHF_INJECTED = 0x1`.
- Raw input: `RIDEV_INPUTSINK = 0x00000100` requires `hwndTarget` and receives input even when not foreground; `RAWMOUSE.ulExtraInformation` is the 32-bit tag (`https://learn.microsoft.com/en-us/windows/win32/api/winuser/ns-winuser-rawmouse`, `ns-winuser-rawinputdevice`).

**Recommendation: `WH_MOUSE_LL`** - smallest complete detector using only already-shipped JNA classes; run the hook on a dedicated daemon thread with `GetMessage`, and do **no LWJGL/native-SDL work inside the callback** (only enqueue a token). Use raw input only if hook timeout/silent-removal is unacceptable. Both are Windows-only; no-op the whole lane on other OSes.

JNA sketch:
```
interface U32 extends User32 { U32 I = Native.load("user32", U32.class); }
ConcurrentLinkedQueue<Long> tags = new ConcurrentLinkedQueue<>();
WinUser.LowLevelMouseProc proc = (nCode, wParam, lParam) -> {
  if (nCode >= 0 && wParam.longValue() == 0x0201 /* WM_LBUTTONDOWN */) {
    WinUser.MSLLHOOKSTRUCT s = new WinUser.MSLLHOOKSTRUCT();
    s.useMemory(lParam.getPointer()); s.read();
    if (s.dwExtraInfo.getValue() == 0x43415554L) tags.add(System.nanoTime());
  }
  return U32.I.CallNextHookEx(hook, nCode, wParam, lParam);
};
hook = U32.I.SetWindowsHookEx(WinUser.WH_MOUSE_LL, proc, null, 0); // hMod=null, tid=0 = global LL
// dedicated thread: WinUser.MSG m = new WinUser.MSG();
// while (U32.I.GetMessage(m, null, 0, 0) > 0) { }
// shutdown: U32.I.UnhookWindowsHookEx(hook); U32.I.PostQuitMessage(0);
```
Marshal: `Minecraft.getInstance().execute(() -> { Long t; while ((t = tags.poll()) != null) maybePushSyntheticDown(t); });` - SDL_PushEvent then runs on the MC main thread with LWJGL TLS valid, one frame latency.

## Q4 - Avoid double-attacks on the first (real) press (INFERENCE, logic verified)

- The **first** tagged DOWN actually changes SDL mouse-source buttonstate (0 -> MASK(1)) and is delivered normally, i.e. already one attack via ordinal-11. The hook also sees that same packet. Synthesizing for it too yields **two attacks**.
- Fix: track a burst boundary. Suppress synthesis for a tagged DOWN when `now - lastTagNanos > IDLE_NS` (start ~250 ms) - that is the real first DOWN; synthesize for every subsequent tagged DOWN in the burst. Reset the "armed" flag on tag-idle, on tagged LEFT UP (`wParam == 0x0202`), and on window focus loss. Update `lastTagNanos` on **every** tagged event.
- Do not synthesize an UP: Cauto sends DOWN-only repeats, so no tag UP normally arrives; and an artificial UP would cancel a physical hold.
- Confidence: Medium - the double-attack cause and suppression logic are sound; the idle threshold needs runtime tuning.

## Q5 - Ranking: managed synthesis vs guarded native NOP patch

| Criterion | Managed SDL_PushEvent synthesis | Guarded native NOP patch (RVA 0x3d9cc) |
|---|---|---|
| Code size | ~60-100 Java lines (hook thread + queue + push + first-press suppression); no native code | **Smaller:** ~30-60 Java lines (GetModuleHandleA + VirtualProtect + 6-byte NOP + signature guard + restore) |
| Crash risk | **Safer:** no native memory patching; risks are hook timeout/silent removal, queue-full, main-thread marshalling | Medium-high: in-process code patch, wrong RVA/bytes => AV/undefined behavior; RWX transitions; need exact SDL build |
| Version independence | High: stable LWJGL SDL event constants + stable `Minecraft.execute`/window APIs; no offsets; ClickDownMixin ordinal-11 unchanged | Low: RVA tied to `SDL-3.4.14-62f10da`; any SDL relink/update breaks it; requires guard + fallback |
| Windows lock-in | Yes (WH_MOUSE_LL / raw input); no-op elsewhere | Yes (PE module base, `VirtualProtect`, `GetModuleHandleA`) |
| Validation burden | Medium: hook delivery, push timing, first-press suppression, no interference with physical hold | High: module base, RVA->offset, byte signature, patch/unpatch, stability, revalidate per SDL/MC update |

**Which is smaller:** the native NOP patch. **Which is safer:** managed synthesis. If safety and version independence dominate, choose managed synthesis; if minimal code dominates and the guarded patch's build checks are acceptable, choose the patch. Cauto stays unchanged in both.

## Unresolved

- No runtime test (read-only): hook delivery in `javaw.exe`, `SDL_PushEvent` timing, and absence of double attacks are INFERENCE, not measurement.
- SDL event filters / queue watermark / `SDL_EventEnabled(1025)` state not verified.
- Burst idle threshold needs empirical tuning; Cauto's exact inter-click cadence is not in this worktree.
- Bundled SDL3.dll self-reports 3.4.14 while Cauto measured 3.4.20; dedupe logic exists in both, parity unverified.
