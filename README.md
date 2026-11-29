# Nodebuff Utils

Client-side Fabric mod for Minecraft 26.3 with four 1.7/1.8 PvP input fixes plus a status-effect display toggle and a `/lock` command, each toggleable from the config screen (Mod Menu → Nodebuff Utils → Config) or by editing `config/nodebuff-utils.json`:

- **Item Use Priority:** right-click starts item use while left-clicking (pot instead of punching), with the vanilla hold-repeat throttle intact.
- **Old Eating:** drops register in real time while the eat keeps running, and the eating slow-down flickers off per drop (little jitters at near-normal speed).
- **Drop Held Item On Close:** clears the held (cursor) item when the inventory closes so it does not linger as a ghost item on servers that drop it on close. On by default; disable it on vanilla servers, which return the item to the inventory instead.
- **Hide Status Effects:** hides the vanilla status-effect icons (top right) and the active-effects panel in the inventory. On by default.
- **Click On Down:** registers left-click attack/break on the DOWN press (rising edge of the button) instead of relying on the click event, for external autoclickers whose DOWN-only presses SDL3 may not deliver as clicks. On by default; left-click only, hold-to-mine and right-click are unchanged.
- **/lock:** client-side command to prevent dropping items whose exact custom display name is in a list. `/lock list` shows the names, `/lock add <name>` and `/lock remove <name>` edit them (saved to `config/nodebuff-utils.json`). Covers world Q drop, GUI drag-out throw and creative trash.
- **Drop Stack Modifier:** hold **Left Ctrl** (rebindable in Controls → Nodebuff Utils → Drop Stack Modifier) with **Q** to drop the whole stack instead of one item. The keybind replaces the vanilla Ctrl modifier for this action, so after rebinding (e.g. to **B**) only **B+Q** drops the stack and **Ctrl+Q** no longer does.

Requires Fabric API and Mod Menu for the config screen and its usage is recommended alongisde **Animatium and ViaFabricPlus**.

Compile with:

```
.\gradlew.bat build --no-daemon
```

#

Licensed under GPL-3.0.
