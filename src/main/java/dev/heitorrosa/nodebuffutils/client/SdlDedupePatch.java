package dev.heitorrosa.nodebuffutils.client;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;

import java.util.Arrays;

/**
 * Removes SDL3's per-source/button dedupe so every tagged Cauto LEFT DOWN packet
 * becomes a real MC attack. Guarded 6-byte je -> NOP in SDL_PrivateSendMouseButton
 * at RVA 0x3d9cc of the bundled SDL3.dll 3.4.14. Cauto is left untouched.
 */
public final class SdlDedupePatch {

    private static final String SDL_MODULE = "SDL3.dll";
    private static final long DEDUPE_RVA = 0x3d9ccL;
    private static final byte[] EXPECTED = { 0x0f, (byte) 0x84, (byte) 0xfb, 0x01, 0x00, 0x00 };
    private static final byte[] NOP6 = { (byte) 0x90, (byte) 0x90, (byte) 0x90, (byte) 0x90, (byte) 0x90, (byte) 0x90 };
    private static final int PAGE_EXECUTE_READWRITE = 0x40;

    private interface Kernel32 extends StdCallLibrary {
        Kernel32 INSTANCE = Native.load("kernel32", Kernel32.class);

        Pointer GetModuleHandleA(String name);
        Pointer GetCurrentProcess();
        boolean VirtualProtect(Pointer address, long size, int protect, IntByReference oldProtect);
        boolean FlushInstructionCache(Pointer process, Pointer address, long size);
    }

    private SdlDedupePatch() {}

    public static void apply() {
        try {
            Pointer base = Kernel32.INSTANCE.GetModuleHandleA(SDL_MODULE);
            if (base == null) {
                log(SDL_MODULE + " not loaded; skipping dedupe patch");
                return;
            }
            // Recompute the base every launch (ASLR); byte guard is authoritative.
            Pointer target = base.share(DEDUPE_RVA);
            byte[] current = target.getByteArray(0, EXPECTED.length);
            if (!Arrays.equals(current, EXPECTED)) {
                log("byte guard mismatch at " + SDL_MODULE + "+0x" + Long.toHexString(DEDUPE_RVA)
                        + "; skipping dedupe patch");
                return;
            }

            IntByReference oldProtect = new IntByReference();
            if (!Kernel32.INSTANCE.VirtualProtect(target, EXPECTED.length, PAGE_EXECUTE_READWRITE, oldProtect)) {
                log("VirtualProtect(RWX) failed; skipping dedupe patch");
                return;
            }
            // shortcut: global (not tag-aware) - RAWMOUSE.ulExtraInformation is not visible at this site; benign since hardware never re-sends DOWN while held, upgrade only if a tag-visible patch site is found.
            target.write(0, NOP6, 0, NOP6.length);
            Kernel32.INSTANCE.FlushInstructionCache(
                    Kernel32.INSTANCE.GetCurrentProcess(), target, NOP6.length);
            IntByReference ignored = new IntByReference();
            Kernel32.INSTANCE.VirtualProtect(target, EXPECTED.length, oldProtect.getValue(), ignored);
            log("patched SDL3 dedupe: " + SDL_MODULE + "+0x" + Long.toHexString(DEDUPE_RVA) + " je -> 6x NOP");
        } catch (Throwable t) {
            // Never let a native patch failure crash client init.
            log("dedupe patch failed: " + t);
        }
    }

    private static void log(String message) {
        System.out.println("[nodebuff-utils] " + message);
    }
}
