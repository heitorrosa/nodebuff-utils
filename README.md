# Nodebuff Utils

Client-side Fabric mod for Minecraft 26.3 with seven features, each toggleable from the config screen (Mod Menu → Nodebuff Utils → Config) or by editing `config/nodebuff-utils.json`:

- **Item Use Priority:** right-click starts item use while left-clicking (pot instead of punching), with the vanilla hold-repeat throttle intact.
- **Old Eating:** drops register in real time while the eat keeps running, and the eating slow-down flickers off per drop.
- **Drop Held Item On Close:** clears the held (cursor) item when the inventory closes, so it does not linger as a ghost item on servers that drop it on close. Disable on vanilla servers, which return the item to the inventory.
- **Hide Status Effects:** hides the vanilla status-effect icons (top right) and the inventory effects panel.
- **Click On Down:** registers left-click attack/break on the button DOWN press (rising edge), for external autoclickers whose DOWN-only presses SDL3 may not deliver as clicks. Left-click only; hold-to-mine and right-click are unchanged. A guarded native patch removes SDL3's dedupe so repeated DOWNs register — see [docs/FEATURES.md](docs/FEATURES.md).
- **/lock:** client-side command to prevent dropping items whose exact custom display name is in a list. `/lock list`, `/lock add <name>`, `/lock remove <name>` (saved to `config/nodebuff-utils.json`). Covers world Q drop, GUI drag-out and creative trash.
- **Drop Stack Modifier:** hold **Left Ctrl** (rebindable in Controls → Nodebuff Utils → Drop Stack Modifier) with **Q** to drop the whole stack. The keybind replaces the vanilla Ctrl modifier for this action, so after rebinding (e.g. to **B**) only **B+Q** drops the stack and **Ctrl+Q** no longer does.

For mechanism, config defaults, the SDL dedupe NOP patch and research links, see **[docs/FEATURES.md](docs/FEATURES.md)**.

Requires Fabric API and Mod Menu; recommended alongside **Animatium** and **ViaFabricPlus**.

Compile with:

```
.\gradlew.bat build --no-daemon
```

Licensed under GPL-3.0.
