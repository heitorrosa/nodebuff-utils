# Click-down DOWN-only: SDL3 per-source/button dedupe removal — feasibility (MC 26.3 / Fabric)

READ-ONLY research report. No `.java`/`.json` edited; no build/commit/push. Constraints from the user decision: Cauto stays universal and backwards-compatible with pre-SDL MC; it keeps sending LEFT DOWN-only with `dwExtraInfo = 0x43415554`. Repeat-click handling must be done game-side. A native DLL change is acceptable only with a written risk assessment.

## 0. Bottom line (FACT / INFERENCE)

- **FACT — exact patch bytes were determined** for the DLL that Minecraft 26.3 actually ships: `SDL3.dll` 3.4.14, RVA `0x3d9cc` (file offset `0x3cdcc`), bytes `0f 84 fb 01 00 00` (`je 0x18003dbcd`) replaced by `90 90 90 90 90 90` (6x NOP). This is the dedupe early-return in `SDL_PrivateSendMouseButton`.
- **FACT — a fully managed alternative exists**: `SDLEvents.SDL_PushEvent(SDL_Event)` is a real LWJGL binding over an exported symbol; a synthetic `SDL_EVENT_MOUSE_BUTTON_DOWN` (1025) bypasses the private function and its dedupe entirely, with no memory writes.
- **RECOMMENDATION (INFERENCE)**: prefer the managed `SDL_PushEvent` route (#1) for a personal mod: version-independent, no ASLR/native-write crash risk, no signature drift. Keep the guarded native NOP patch (#2) as the fallback when literal dedupe neutralization is required; it is only valid for the exact 3.4.14 artifact described below. Never patch blindly on another SDL build.
- **Crash/version risk**: #1 low (pure FFI, but SDL-side device state stays latched — see caveats). #2 medium-high (native code write, ASLR, thread race, wrong-byte corruption on version drift). Both are Windows/SDL-only; Cauto remains untouched, so pre-SDL MC is unaffected.

## 1. Which DLL loads in-game, and how to find its base (FACT)

Sources: `https://raw.githubusercontent.com/LWJGL/lwjgl3/master/modules/lwjgl/core/src/main/java/org/lwjgl/system/Library.java`; `.../org/lwjgl/system/SharedLibraryLoader.java`; local Gradle cache jar `C:\Users\Administrator\.gradle\caches\modules-2\files-2.1\org.lwjgl\lwjgl-sdl\3.4.3\b91110fdb7a3c09feaac07ee06e0757a8ac33d03\lwjgl-sdl-3.4.3-natives-windows.jar`; local classes jar `...\c02146735d6ff70d070c73532b435e5c893a346b\lwjgl-sdl-3.4.3.jar`.

1. `Library.loadNative(context, module, name)` maps the name with `Platform.get().mapLibraryName(name)` -> `SDL3.dll` on Windows. It calls `findResource(...)`, which first tries `getBundledPath(module, resource)` = `Platform.mapLibraryPathBundled(module.replace('.','/') + "/" + resource)`, i.e. the jar entry `windows/x64/org/lwjgl/sdl/SDL3.dll`. Only if that classpath resource is absent does it fall back to `java.library.path` / system paths.
2. That jar entry is present (2,983,936 bytes) and carries `.sha1` / `.git` metadata; `SharedLibraryLoader` extracts it under `%TEMP%/lwjgl_<user>/<lwjgl version>/x64/SDL3.dll`, prepends that directory to `org.lwjgl.librarypath`, and `apiCreateLibrary` calls Win32 `LoadLibrary`. The module registered in the process is therefore named **`SDL3.dll`** (not a versioned filename). `checkHash` verifies the classpath `.sha1`.
3. The extracted artifact contains exactly one version string, `SDL-3.4.14-62f10da`, at file offset `2097072` -> **FACT: in-game SDL is 3.4.14** (matching `lwjgl-sdl` 3.4.3's bundled native, not the 3.4.20 that Cauto measured elsewhere). The DLL is PE32+, `ImageBase 0x180000000`, `SizeOfImage 0x2e0000`, `DllCharacteristics 0x0160` = `HIGH_ENTROPY_VA | DYNAMIC_BASE | NX_COMPAT`, so it is ASLR-relocated and .text is non-writable at rest.
4. Runtime base from Java: JNA `Kernel32.INSTANCE.GetModuleHandle("SDL3.dll")` returns the relocated HMODULE (base address). Patch address = `base.share(0x3d9cc)`. INFERENCE: this is reliable because the loader registers the unversioned name; confirm with `EnumProcessModules` if a second SDL3.dll is present (e.g. Cauto's 3.4.20) — patch only the module whose on-disk bytes/hash match the bundled artifact. LWJGL gave no public "base address" accessor; JNA `GetModuleHandle` is the minimal route.

## 2. Exact dedupe branch in the 3.4.14 binary (FACT)

Evidence: `objdump -d` / `-x` / `-p` on the extracted DLL (`C:\Users\Administrator\AppData\Local\Temp\opencode\SDL3-bundled-3.4.14.dll`, scratch copy outside the repo); source `https://raw.githubusercontent.com/libsdl-org/SDL/release-3.4.14/src/events/SDL_mouse.c` and `.../src/events/SDL_mouse_c.h`. RVA = VMA - `0x180000000`; `.text` VMA `0x180001000`, raw offset `0x400`, so **file offset = `0x400 + (RVA - 0x1000)`**.

Function at **RVA `0x3d6e0`** (VMA `0x18003d6e0`, `push %rbx/%rbp/%rdi/%r12/%r13; sub $0x120,%rsp`) is `SDL_PrivateSendMouseButton` — argument registers match the source exactly: `rcx` timestamp, `rdx` window (`%rbp`), `r8` mouseID (`%r13d`), `r9` button (`%dil`), `[rsp+0x170]` down (`%r12b`), `[rsp+0x178]` clicks. It loops over the source array with stride `0x18` (RVA `0x3d750` ff), reads `source->buttonstate` at `0x3d829` (`mov 0x4(%rbx),%esi`), and computes the mask with `lea -0x1(%rdi),%eax` + `bts`/`btr` (`0x3d8e3`–`0x3d8f3`). Event type is derived as `add $0x402,%r15d` with `neg %al; sbb %r15d,%r15d` => `0x401` for DOWN, `0x402` for UP (`0x3d8ff`–`0x3d904`). Then:

| VMA | RVA | bytes | instruction |
|---|---|---|---|
| `0x18003d9c9` | `0x3d9c9` | `3b 73 04` | `cmp 0x4(%rbx),%esi` — `buttonstate == source->buttonstate` |
| `0x18003d9cc` | **`0x3d9cc`** | **`0f 84 fb 01 00 00`** | `je 0x18003dbcd` — skip to epilogue, i.e. source line 1004 `return;` |
| `0x18003d9d2` | `0x3d9d2` | `8b bc 24 78 01 00 00` | load `clicks` |
| `0x18003d9d9` | `0x3d9d9` | `89 73 04` | `mov %esi,0x4(%rbx)` — `source->buttonstate = buttonstate` |
| `0x18003db8e` | `0x3db8e` | `e8 4d a1 ff ff` | `call 0x180037ce0` — real `SDL_PushEvent` (dynapi slot `0x1802b06f0`) |

Dumping the raw file at offset `0x3cdcc` yields exactly `0f 84 fb 01 00 00 8b bc 24 78 01 00 00 89 73 04`, confirming VMA->file mapping. **Patch: write `90 90 90 90 90 90` over the 6 bytes at RVA `0x3d9cc` (file offset `0x3cdcc`).** Do not merely flip `0f 84` to `0f 85`: that would invert the condition and drop *changed* events instead. NOP-ing all 6 bytes makes the early return unreachable while leaving `source->buttonstate = buttonstate`, clickstate bookkeeping and `SDL_PushEvent` intact — repeated DOWN-only packets therefore enqueue one `0x401` event each with `clicks = 1`.

`SDL_MouseInputSource` is `{ SDL_MouseID mouseID; Uint32 buttonstate; int num_clickstates; SDL_MouseClickState *clickstate; }` (`SDL_mouse_c.h`), consistent with offset 4 being `buttonstate`; the compiled build pads the source to 24 bytes.

## 3. JNA in-memory patch sketch (INFERENCE — design, not executed)

```java
interface K32 extends Library {                      // JNA 5.17.0, already in MC 26.3
  K32 I = Native.load("kernel32", K32.class);
  Pointer GetModuleHandleA(String name);
  Pointer GetCurrentProcess();
  boolean VirtualQuery(Pointer p, MEMORY_BASIC_INFORMATION info, Pointer.SIZE len);
  boolean VirtualProtect(Pointer p, Pointer.SIZE size, int prot, IntByReference old);
  boolean FlushInstructionCache(Pointer proc, Pointer p, Pointer.SIZE size);
}
// guard FIRST: SDLVersion.SDL_GetVersion() == packed 3.4.14 (Inference: 3*1_000_000+4*1000+14)
Pointer base = K32.I.GetModuleHandleA("SDL3.dll");
if (base == null) bail();
Pointer at = base.share(0x3d9cc);
byte[] orig = {0x0f,(byte)0x84,(byte)0xfb,0x01,0x00,0x00};
byte[] nops = {(byte)0x90,(byte)0x90,(byte)0x90,(byte)0x90,(byte)0x90,(byte)0x90};
if (!at.equals(expectedBytes(orig))) bail();         // Optional strong guard: hash the DLL file
IntByReference old = new IntByReference();
K32.I.VirtualProtect(at, new Pointer.SIZE(6), 0x40 /*PAGE_EXECUTE_READWRITE*/, old);
at.write(0, nops, 0, 6);
K32.I.FlushInstructionCache(K32.I.GetCurrentProcess(), at, new Pointer.SIZE(6));
K32.I.VirtualProtect(at, new Pointer.SIZE(6), old.getValue(), new IntByReference());
// on mod unload: reverse, writing orig back; FreeLibrary must NOT be called (LWJGL owns it)
```

Notes: the address is 4-byte but not 8-byte aligned, so there is no guaranteed single atomic 8-byte write; patch during a quiet point (mod init before the first input pump, or with the game's input thread paused), never mid-event-storm. Restore the original page protection (normally `PAGE_EXECUTE_READ`, `0x20`) and the original 6 bytes on unload. `FlushInstructionCache` is cheap insurance on Windows. ASLR means the absolute address must always be recomputed from `GetModuleHandle`; do not cache it across restarts. If the version guard/hash fails, refuse to patch — do not scan for a wildcard.

## 4. Lower-risk alternatives (FACT / resolution)

- **`SDL_SendMouseButton` is NOT exported** by this DLL (PE export table: 1271 names; `SDL_GetVersion`, `SDL_PushEvent`, `SDL_GetMouseState`, `SDL_CaptureMouse`, window mouse APIs present; no `SDL_SendMouseButton`, `SDL_SendMouseButtonClicks`, or `SDL_PrivateSendMouseButton`). It cannot be reached by JNA/LWJGL by name. Even if reached by raw RVA, it calls the same private function and hits the same dedupe — no benefit. **Cannot** be used as a lower-risk entry point.
- **`SDL_PushEvent(UP)` cannot reset the dedupe — definitive.** SDL wiki (`https://wiki.libsdl.org/SDL3/SDL_PushEvent`): "Pushing device input events onto the queue doesn't modify the state of the device within SDL." Source confirms: only `SDL_PrivateSendMouseButton` writes `source->buttonstate` (RVA `0x3d9d9`), and `SDL_PushEvent` (real impl RVA `0x37ce0`) does not touch the sources array at `0x1802bda38`. An injected UP via `SDL_PushEvent` would make MC see an UP but the private latch would stay down, so subsequent real DOWN-only packets would *still* be dropped.
- **Managed synthetic event (recommended, #1)**: `org.lwjgl.sdl.SDLEvents.SDL_PushEvent(SDL_Event)` is present in `lwjgl-sdl-3.4.3.jar` (javap), with `SDL_Event.create()`, `SDL_Event.type(int)`, `SDL_Event.button(...)` and `SDLEvents.SDL_EVENT_MOUSE_BUTTON_DOWN = 1025`, `SDL_MouseButtonEvent.set(...)`; `SDLEvents.SDLEventEnabled(1025)` / `SDL_SetEventEnabled` are also available. The mod can construct an event (`type=1025`, `button=1`, `down=true`, `clicks=1`, `which` matching the injected source) and push it. This bypasses `SDL_PrivateSendMouseButton` completely — no native writes, no ASLR, no version-specific RVA. Caveats (INFERENCE, must test in-game): (a) the real first DOWN still enqueues once from raw input, so duplicate DOWNs can occur — track press state and only synthesize on repeats, or push a synthetic UP+DOWN pair per repeat; (b) MC may consult `SDL_GetMouseState` for held state, which the synthetic event does not change; (c) `SDL_PushEvent` respects `SDL_EventEnabled` and event filters/watermark limits.

## 5. Ranked mechanisms

1. **Managed `SDL_PushEvent` synthesis** — lowest risk, version-agnostic, no native memory write. Requires in-game validation of MC's event/state handling. **Recommended first choice.**
2. **Guarded 6-byte NOP patch at RVA `0x3d9cc`** — exactly implements the user's chosen "neutralize dedupe" mechanism; exact bytes known for 3.4.14 only; medium-high crash/version risk. **Fallback / use when literal dedupe removal is required.** Guard on `SDL_GetVersion()` and executable hash; refuse on mismatch.
3. **Call `SDL_SendMouseButton` / `SDL_PushEvent(UP)` to reset** — **impossible** (not exported; PushEvent does not alter device state). Do not pursue.
4. **Change Cauto's packet format (e.g. XBUTTON1 lane)** — excluded by user decision; keep Cauto universal.

## 6. Risks, fallbacks and fallback behaviour

- **Signature drift** (highest for #2): any SDL update/rebuild moves RVA `0x3d9cc` and changes surrounding bytes. The mod must verify `SDL_GetVersion() == 3.4.14` and the 6 original bytes (ideally the DLL SHA-1) before writing; on mismatch, skip the patch and fall back to #1 or to today's behaviour (first DOWN-only per press works; repeats do not). Never wildcard-scan.
- **Crash / corruption**: wrong offset or a torn write can execute garbage or corrupt adjacent instructions; .text is PAGE_EXECUTE_READ at rest and must be temporarily made RWX. Patch only at a quiet point and restore protection and bytes on unload.
- **Thread safety**: the function runs on SDL's event-pump path; patch before the pump starts or under a brief pause. Six 1-byte writes on x86 are individually atomic but the instruction is not; a racing thread could execute a half-written `je`.
- **Version mismatch in the wild**: Cauto measured SDL 3.4.20 in its own environment; the bundled MC DLL is 3.4.14. This doc's bytes are for the latter only; re-derive from objdump for any other artifact.
- **Windows-only / platform scope**: this is a Win32 PE patch and a Windows-only dedupe workaround. Cauto itself is unchanged; pre-SDL Minecraft and non-Windows clients keep current behaviour.
- **Verification checklist before shipping**: confirm `GetModuleHandleA("SDL3.dll")` returns the bundled module; confirm bytes at base+`0x3d9cc`; confirm `SDL_GetVersion()`; confirm two consecutive tagged DOWN-only packets produce two `0x401` events (via an event filter/logging); confirm unload restores bytes and protection.

## 7. Unresolved / not verified

- In-game runtime version was established from the bundled jar artifact + loader logic, not by calling `SDL_GetVersion()` inside a running client; verify at runtime with the guard above.
- MC 26.3's exact `SDLEventHandler` consumption of synthetic vs real events, and whether it reads `SDL_GetMouseState` for held state, was not re-disassembled here — this determines whether #1 needs the UP+DOWN pair and needs a real in-game test.
- No patch was applied and no runtime test was performed (read-only research).
