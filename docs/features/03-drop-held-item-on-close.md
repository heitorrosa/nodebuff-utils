# Drop Held Item On Close (feature 3) — deep dive

**Summary (FACT).** `InventoryCloseMixin.java` clears the cursor ("carried") item the instant the client starts closing a container, so a stack held on the mouse cursor cannot linger as a phantom "ghost" item after the GUI disappears. It is a client-only, cosmetic/state-consistency fix: one `@Inject` at `HEAD` of `LocalPlayer.closeContainer()` that calls `menu.setCarried(ItemStack.EMPTY)` when `dropCarriedOnClose` is true. It never changes what the server does and never synthesizes a packet of its own. See `docs/FEATURES.md` feature 3 (`docs/FEATURES.md:42-50`) and the config table row at `docs/FEATURES.md:15`.

Every claim below is labelled **FACT** (read from repo source or from `javap -p -c` on the real 26.3 client jar `C:\Users\Administrator\.gradle\caches\fabric-loom\26.3\minecraft-client.jar`) or **INFERENCE** (reasoned from those facts; not directly verifiable from client bytecode).

## 2. The problem it solves

- **FACT.** A container menu owns a single "carried" stack — the item stuck to the cursor while a GUI is open (`AbstractContainerMenu.carried`, field #40; verified below). When the GUI closes, vanilla has to decide what happens to that stack.
- **FACT (javap).** On the **server**, `AbstractContainerMenu.removed(Player)` reads `getCarried()` (offset 9), and if it is non-empty calls `dropOrPlaceInInventory(Player, ItemStack)` (offset 22) then `setCarried(ItemStack.EMPTY)` (offset 29). `dropOrPlaceInInventory` is guarded by `player instanceof ServerPlayer` (offset 1) — so the server-side close policy (drop vs. place back into inventory) lives entirely on the server and is not predicted by the client.
- **INFERENCE.** On practice/HG-style servers that are configured to **force-drop** the carried item on close, the server resolves the stack its own way without a client prediction step. The client's own `carried` field is never told to clear, so the stack can remain visually "held" on the cursor after the screen is gone — the ghost item. Clearing the field locally at close time makes client state match the server's outcome and removes the ghost.
- **INFERENCE (reported in the brief, not re-derivable from client bytecode).** An earlier approach that called `setCarried` on *all* closes was rejected because it discarded items on servers whose close policy is "return to inventory", i.e. real data loss. That is why this feature is gated by a config flag and documented as "disable on vanilla servers".

## 3. Minecraft 26.3 API surface (javap evidence)

All signatures/offsets below are **FACT**, from `javap -p -c -classpath <26.3 client jar> <class>`.

| MC member (Class.method) | Signature / field | Bytecode evidence |
|---|---|---|
| `LocalPlayer.closeContainer()` | `public void closeContainer()` | offset 1 `getfield #84 connection:ClientPacketListener`; offset 4 `new ServerboundContainerClosePacket`; offsets 9/12 read `containerMenu.containerId`; offset 15 `<init>:(I)V`; offset 18 `ClientPacketListener.send(Packet)V`; offset 22 `invokevirtual clientSideCloseContainer:()V`; offset 25 `return`. |
| `LocalPlayer.clientSideCloseContainer()` | `public void clientSideCloseContainer()` | offset 1 `invokespecial AbstractClientPlayer.closeContainer:()V`; offset 8 `getfield minecraft:Minecraft`; offset 12 `Gui.setScreen(Screen)V` with `aconst_null` at offset 11. |
| `Player.closeContainer()` | `protected void closeContainer()` | offset 0 `aload_0`; offset 2 `getfield #131 inventoryMenu:InventoryMenu`; offset 5 `putfield #135 containerMenu:AbstractContainerMenu`. i.e. it resets the active menu to the player's own inventory menu. (Inherited unchanged by `AbstractClientPlayer`.) |
| `ClientPacketListener.handleContainerClose(ClientboundContainerClosePacket)` | `public void ...` | offsets 0-9 `PacketUtils.ensureRunningOnSameThread`; offset 16 `getfield Minecraft.player:LocalPlayer`; offset 19 `invokevirtual LocalPlayer.clientSideCloseContainer:()V`; offset 22 `return`. It does **not** call `LocalPlayer.closeContainer()`. |
| `AbstractContainerMenu.carried` | field `#40 : Lnet/minecraft/world/item/ItemStack;` | confirmed by both accessors below. |
| `AbstractContainerMenu.getCarried()` | `public ItemStack getCarried()` | offset 1 `getfield #40 carried`; offset 4 `areturn`. |
| `AbstractContainerMenu.setCarried(ItemStack)` | `public void setCarried(ItemStack)` | offset 2 `putfield #40 carried`; offset 5 `return`. A plain field write — no packet, no validation, no inventory mutation. |
| `AbstractContainerMenu(MenuType<?>, int)` | `protected ...` constructor | offset 26 `getstatic ItemStack.EMPTY`; offset 29 `putfield #40 carried`. Confirms `EMPTY` is the canonical "nothing held" value the mixin restores. |
| `AbstractContainerMenu.removed(Player)` | `public void removed(Player)` | offsets 9-29 `getCarried` → `ItemStack.isEmpty()` → `dropOrPlaceInInventory` → `setCarried(ItemStack.EMPTY)` (server-side policy; see §2). |
| `AbstractContainerMenu.synchronizeCarriedToRemote()` | `private void ...` | offset 1 `suppressRemoteUpdates` guard; offset 9 `getCarried`; offset 18 `RemoteSlot.matches(ItemStack)`; offset 31 `RemoteSlot.force(ItemStack)`; offset 52 `ContainerSynchronizer.sendCarriedChange(AbstractContainerMenu, ItemStack)`. |
| `ItemStack.EMPTY` / `ItemStack.isEmpty()` | `public static final ItemStack EMPTY`; `public boolean isEmpty()` | present in `javap -p net.minecraft.world.item.ItemStack`. |

- **FACT.** `LocalPlayer.closeContainer()` is the **client-initiated** path (press E / click X): it first sends `ServerboundContainerClosePacket(containerId)`, then calls `clientSideCloseContainer()`.
- **FACT.** `LocalPlayer.clientSideCloseContainer()` is the **shared tail**: it resets `containerMenu` to `inventoryMenu` (via `Player.closeContainer()`) and nulls the screen via `Gui.setScreen(null)`.
- **FACT.** A **server-forced** close arrives as `ClientboundContainerClosePacket` and is handled by `ClientPacketListener.handleContainerClose`, which calls `clientSideCloseContainer()` **directly**, bypassing `LocalPlayer.closeContainer()` entirely.
- **FACT.** `LocalPlayer.closeContainer()` is declared `public` while `Player.closeContainer()` is `protected`; `LocalPlayer` widens visibility and layers the packet-send + `clientSideCloseContainer()` tail on top of the inherited field reset.
- **FACT.** The two paths converge only *after* the hook point: both end in `clientSideCloseContainer()` → `Player.closeContainer()` → `Gui.setScreen(null)`. The mixin deliberately sits on the path that has a client-side side effect (sending the close packet) and not on the shared tail.
- **INFERENCE.** Hooking `HEAD` (before offset 0) rather than `RETURN` matters because by the time the tail runs, `containerMenu` has already been replaced with `inventoryMenu` — the container holding the carried stack would be gone. At `HEAD` the original menu is still live, which is exactly what `:22` reads.

## 4. How the mod hooks it

- **FACT.** `InventoryCloseMixin.java:13` — `@Mixin(LocalPlayer.class)`. It is a class-level mixin into the client player.
- **FACT.** `src/main/resources/nodebuffutils.mixins.json:5-14` registers `InventoryCloseMixin` in the **`client`** array (not `common`/`server`), so it is applied only on the client. The config has `"required": true` (`:2`) and `injectors.defaultRequire: 1` (`:15-17`), so a failed injection is a hard error rather than a silent no-op. `compatibilityLevel` is `JAVA_25` (`:4`).
- **FACT.** `InventoryCloseMixin.java:16` — `@Inject(method = "closeContainer", at = @At("HEAD"))`. Plain Mixin `@Inject`, no MixinExtras, no `ordinal`, no `cancellable` (`CallbackInfo`, not `CallbackInfoReturnable`), no `@At` shift or `slice`. `HEAD` means the handler runs before the first real instruction of `LocalPlayer.closeContainer()` — i.e. before the close packet is sent and before `containerMenu` is reset.
- **FACT.** `InventoryCloseMixin.java:17` — handler signature `private void nodebuffutils$clearCarriedOnClose(final CallbackInfo ci)`.
- **FACT, line-by-line behavior:**
  1. `:18-20` — if `!NodebuffUtilsConfig.dropCarriedOnClose`, return immediately (feature OFF is a true no-op).
  2. `:21` — `LocalPlayer self = (LocalPlayer) (Object) this;` — standard mixin `this` cast to the mixin target.
  3. `:22` — `AbstractContainerMenu menu = self.containerMenu;` — grabs the *currently open* menu; this field is the one reset to `inventoryMenu` later by `Player.closeContainer()`, so at `HEAD` it is still the container being closed.
  4. `:23` — guard `menu != null && !menu.getCarried().isEmpty()` — skips the write when no menu is open or the cursor is already empty (`ItemStack.isEmpty()`).
  5. `:24` — `menu.setCarried(ItemStack.EMPTY)` — overwrites field #40 with the singleton empty stack. No `ci.cancel()`: vanilla close proceeds unchanged.

## 5. Injection / execution flow

**Client-initiated close (the only path this mixin sees) — FACT from javap + source:**

1. Player presses E / clicks the close button; vanilla calls `LocalPlayer.closeContainer()`.
2. Mixin `HEAD` hook fires first: config check → `self.containerMenu` → non-empty guard → `setCarried(ItemStack.EMPTY)`. **FACT.** The carried field is now empty while the menu is still the one being closed.
3. Vanilla resumes at offset 0: builds `ServerboundContainerClosePacket(this.containerMenu.containerId)` and sends it via `ClientPacketListener.send`. **FACT.** (The mod does not alter this packet.)
4. Vanilla calls `clientSideCloseContainer()` (offset 22): `Player.closeContainer()` resets `containerMenu = inventoryMenu`, then `Gui.setScreen(null)`. **FACT.**
5. Later the server's own `AbstractContainerMenu.removed(Player)` decides drop-vs-return for the *server's* carried stack; the client has nothing left on its cursor to render. **INFERENCE** for the observable "no ghost" outcome; the server branch is FACT (§2).

**Config OFF — FACT:** the same client-initiated close occurs, but step 2 returns at `InventoryCloseMixin.java:18-20`. Steps 3-5 are byte-for-byte vanilla; the client keeps its carried stack until the server's own close handling reconciles it.

**Server-forced close — FACT:** `ClientboundContainerClosePacket` → `ClientPacketListener.handleContainerClose` → at offset 19 calls `LocalPlayer.clientSideCloseContainer()` directly. `LocalPlayer.closeContainer()` is never invoked, so the `HEAD` hook never runs and the carried field is left for the server/other packets to reconcile. **INFERENCE:** this is intentional — a forced close should not trigger the client's local "treat carried as dropped" policy; the server is authoritative about the outcome.

**Ordering — FACT.** Because the injection is at `HEAD` and the handler does not call `ci.cancel()`, the `ServerboundContainerClosePacket` is still sent with the original `containerId`; the mod only mutates local menu state before vanilla continues. **INFERENCE.** The server therefore sees a normal close and applies its own `removed(Player)` policy regardless of this feature — the client-side clear cannot influence the server's decision.

## 6. Config / default / user-facing controls

- **FACT.** `NodebuffUtilsConfig.java:22` — `public static boolean dropCarriedOnClose = true;` (default **ON**).
- **FACT.** `NodebuffUtilsConfig.java:18` — config path `FabricLoader.getInstance().getConfigDir().resolve("nodebuff-utils.json")`, i.e. `config/nodebuff-utils.json`.
- **FACT.** `NodebuffUtilsConfig.java:40-42` — `load()` applies the JSON key `dropCarriedOnClose` only when present and primitive (`hasBoolean`, `:65-67`); `:77` — `save()` writes it back. I/O exceptions are swallowed (`:61`, `:89`), so a missing/malformed file yields the default `true`.
- **FACT.** `NodebuffUtilsScreen.java:37-44` — a `Checkbox` built from `screen.nodebuffutils.drop_carried_on_close`, `.selected(NodebuffUtilsConfig.dropCarriedOnClose)`, whose `onValueChange` writes the field and calls `save()`. Reachable via Mod Menu → nodebuff-utils → Config (see `docs/FEATURES.md:9`).
- **FACT.** The checkbox label is the translation key `screen.nodebuffutils.drop_carried_on_close`, rendered as **"Drop Held Item On Close"** (`src/main/resources/assets/nodebuffutils/lang/en_us.json:5`).
- **FACT.** There is no keybind or command for this feature; the only controls are the JSON key and the checkbox.

## 7. Edge cases, version notes, caveats

- **No menu open:** `menu == null` is guarded (`:23`) — closing while only the inventory/overlay is up cannot NPE.
- **Already-empty cursor:** short-circuited by `isEmpty()` (`:23`), so no needless field write.
- **Option OFF:** the whole handler is a single early return (`:18-20`); vanilla close is completely untouched — important on vanilla servers where close returns the item to the inventory and clearing locally would make the client lose track of it. **INFERENCE** (the server-side return policy is FACT; the "client would lose track" consequence is reasoned).
- **Server-forced closes skip the hook:** see §5 — by design, not a gap.
- **Not a drop and not a packet:** `setCarried(ItemStack.EMPTY)` is a plain field write (javap: `putfield #40`). No `Player.drop`, no `ServerboundContainerClosePacket` change, no inventory slot is modified. The item is **not** destroyed by the client — the server decides its fate. **FACT** (field write + packet bytecode) / **INFERENCE** (the "not destroyed" interpretation).
- **No carried-sync packet from the mod:** `setCarried` does not call `AbstractContainerMenu.synchronizeCarriedToRemote()` (that separate private method is what would invoke `ContainerSynchronizer.sendCarriedChange`, javap offset 52). **FACT** (bytecode of `setCarried` vs. `synchronizeCarriedToRemote`) / **INFERENCE:** the client-side clear stays purely local and will not be re-propagated to the server.
- **Data-loss history:** the gated design exists because an ungated `setCarried` on every close was rejected as data loss (reported in the brief; **INFERENCE** — no commit history was consulted here).
- **Scope boundary — FACT.** The mod has no mixin targeting `AbstractContainerMenu` at all (`nodebuffutils.mixins.json:5-14` lists eight mixins, none for menus), and this mixin does not touch `Player.drop`, `removed`, or `ContainerSynchronizer`. The entire feature is the one `HEAD` handler described above.
- **26.3-specific surface:** the hook relies on `LocalPlayer.closeContainer()` existing and being the client-initiated entry point, and on `ClientPacketListener.handleContainerClose` bypassing it. Both are verified against the 26.3 jar (§3). **INFERENCE:** older MC versions may name/split these methods differently, so a backport must re-verify with `javap` rather than assume the same target. No in-game testing was performed (build/launch was out of scope); this is a static + bytecode analysis only.

## 8. Source references

- Mod source: `src/main/java/dev/heitorrosa/nodebuffutils/mixin/InventoryCloseMixin.java:13-26` (mixin, inject, handler).
- Config: `src/main/java/dev/heitorrosa/nodebuffutils/NodebuffUtilsConfig.java:18`, `:22`, `:40-42`, `:65-67`, `:77`.
- Screen: `src/main/java/dev/heitorrosa/nodebuffutils/client/NodebuffUtilsScreen.java:37-44`.
- Overview: `docs/FEATURES.md:9`, `:15`, `:42-50`.
- Javap'd MC classes (26.3 client jar): `net.minecraft.client.player.LocalPlayer` (`closeContainer`, `clientSideCloseContainer`), `net.minecraft.world.entity.player.Player` (`closeContainer`), `net.minecraft.client.multiplayer.ClientPacketListener` (`handleContainerClose`), `net.minecraft.world.inventory.AbstractContainerMenu` (`carried` #40, `getCarried`, `setCarried`, `removed`, `synchronizeCarriedToRemote`), `net.minecraft.world.item.ItemStack` (`EMPTY`, `isEmpty`).
