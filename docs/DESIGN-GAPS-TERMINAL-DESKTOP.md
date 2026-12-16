# Design gaps: terminal and desktop screens

Boards compared with the app on 2026-12-16 (design/canvas/*.dc.html). "Guest" means drawn by XFCE/labwc/Firefox inside the
Debian rootfs, so the app cannot restyle it. "Fixed" = changed in this pass.

| Design screen | Implemented as | Gap | Decision |
|---|---|---|---|
| PhoneTerminalUI 01 Selection (Copy / Paste / Select all popup) | Termux `TerminalView` long-press (`AkViewClient`) | The popup is not our styled pill; uses the library's behaviour | Skip: needs a custom ActionMode/selection overlay on the vendored view; own task |
| PhoneTerminalUI/TabletTerminalUI 02 Search (bar, `3 / 12`, highlights) | none | In-terminal search does not exist (the emulator has no match API) | Deferred: feature, needs a screen-text scan and highlight layer |
| 03 Appearance (font, size, colours, cursor, bell, keep screen on) | none (Settings screen belongs to another agent) | Not implemented; font and palette are fixed | Deferred to the Settings work |
| 04 Extra-keys editor (reorder, add, reset) | `ExtraKeys.default` fixed list | No editor, no persistence | Deferred (needs Settings + prefs). Default list already contains every key the editor offers apart from F1-F6 and `{ } [ ] $ &` |
| Extra-keys row (ESC TAB CTRL ALT arrows, 48 dp keys, latched/locked modifiers) | `ExtraKeysRow` | Matches (we additionally have the keyboard toggle and a scrolling extra set). Design shows 2 rows on phone; ours scrolls one row | Skip: one scrolling row is the better fit for 48 dp targets |
| Tab strip (active tab takes terminal colour, rounded top, x, +) | `TabBar` | Matches (48 dp vs 44 dp design: kept for touch targets) | Skip |
| TabletTerminal: "Hardware keyboard connected" note at the strip's right end | none | Missing | **Fixed**: `TabBar` shows it when width >= 600 dp and a hardware keyboard is attached (`hardwareKeyboardAttached`, unit-tested) |
| TabletTerminalLight / light theme | `AkLight` (`term` white, `termDeep`), terminal fg/bg follow `Ak.colors` | Colours match the tokens (#FFFFFF term, #E9EDF1 strip, #EEF2F5 keys) | Skip (already equal) |
| PhoneLandscape 01/02 terminal (rail instead of top bar, keyboard keeps last lines) | `TerminalScreen` (status bar + IME + nav padding, PTY resized by IME) | Last-lines behaviour is the same mechanism; no slim rail (rail is the Home/Settings navigation, another agent's area) | Skip |
| PhoneLandscape 03 desktop: two tiled windows | inner WM `wm.rs` tiling (medium/expanded, two panes, hinge aware) | Phones in landscape: size class is by width dp (844x390 is 400+ dp tall-less but wide); tiling follows `responsive::decide` | Skip: implemented, needs device check |
| PhoneLandscape2 (Sessions rail, Update, switcher, confirmation) | Sessions/Update are other agents' screens; switcher is compositor chrome | Switcher: solid quads, no thumbnails/labels (no text renderer in compositor) | Skip/defer (see Window switcher) |
| PhoneDesktopUI 01 Window switcher (cards with titles, "+ New window", "Close all") | `chrome.rs` switcher grid of solid-colour cards (accent from app id) | No title text, no thumbnails, no "New window"/"Close all" | Deferred: needs text rendering in the compositor (PHASE5 notes the same) |
| PhoneDesktopUI 02 Long-press menu (Open terminal here, Change wallpaper...) | Guest (xfdesktop); long-press = right-click is implemented in `GestureRecognizer` | Menu is the guest's | Skip (guest) |
| PhoneDesktopUI 03/TabletDesktopUI 02 Input mode panel (Touch/Trackpad/Mouse, two-finger scroll, tap to click) | `InputMode` auto-detect + touch mode `Full/Hover/None` (input logic, off-limits) | No UI to choose | Deferred: needs a Settings entry plus persisted override into `InputModeDetector.override` |
| PhoneDesktopUI 04/TabletDesktopUI 03 Display panel (scale, refresh rate, match screen size, external display) | `DesktopScale` at install/setup; refresh rate follows the display | No in-session display panel | Deferred (Settings; needs compositor restart for scale) |
| TabletDesktop / Tiled / PortraitDesktop (panel, two windows, title bars `- [] x`) | Guest panel + dock via layer-shell; inner WM title bar with close/maximize/minimize/snap glyphs | Title text is missing (no text renderer); panel strings are the guest's. Tiled and portrait layouts exist in `wm.rs` | Skip/defer title text |
| TabletDesktopKeyboard (window rises above the keyboard) | IME inset replaces the bottom inset in `responsive` (output not resized) | Behaviour exists; unverified on device | Skip |
| TabletDesktopUI 04 Resize handles ("drag a corner to resize, title bar to move") | `resize.rs`/`handles.rs`: 24 dp touch grab bands, bottom-right handle drawn | Matches | Skip |
| PhoneGestures 02/03 Chrome sizes: compact 30 px (pointer), touch-sized 52 px | `responsive::chrome_for` was 28 / 40 dp | Title bars shorter than designed | **Fixed**: pointer 30 dp, touch 52 dp (button 44 dp; maximized touch bar stays 90% = 46 dp); tests updated |
| PhoneGestures 01 Gesture help (Tap, Press and hold, Two-finger drag, Pinch, edge swipe, three-finger swipe, "Practice gestures") | none | Missing | **Fixed (part)**: desktop menu sheet has "Gestures" with the touch gestures that actually exist (`GestureHelp`). Edge-swipe / three-finger rows left out because they are not wired (PHASE4 notes); no practice mode |
| PhoneGestures 04 Move/snap/resize ("Release to snap to the top half") | Snap button (left half, right half, back), double-tap maximize | Drag-to-edge snapping with preview not implemented (PHASE5: no snapping drag) | Deferred (compositor feature, not small) |
| PhoneGestures 05 First-use tip ("Swipe in from the left") | none | The gesture is not wired to the switcher | Deferred until the edge swipe works |
| TabletWindowing 01/02 split-screen; 03 Android desktop mode | `DesktopEnvironment` window mode + `responsive` (layout follows window size, split-screen never floats) | Same behaviour by design | Skip |
| Desktop menu (handle/sheet) | `DesktopMenu` | Not in the boards (own design); now also scrolls on short screens | **Fixed (part)** |
| Notifications | `StatsSummary` | Not in my boards | Skip |

## Fixes in this pass

- `compositor/src/responsive.rs`: chrome metrics follow the boards (pointer title 30 dp, touch 52 dp). `cargo test -p androkern_compositor` passes (139 lib tests + integration; the doctest step cannot run here because the disk quota is full), clippy `-D warnings` clean.
- `terminal/TabBar.kt`: "Hardware keyboard connected" note on tablets; the tab strip scrolls inside a weighted row so the note stays at the right.
- `desktop/GestureHelp.kt` + `DesktopScreen.kt` menu: "Gestures" help panel; menu sheet scrolls on short screens. `KeyTextConnection`, hidden pointer icon and IME flags untouched.
- `app/src/test/.../terminal/TabBarTest.kt`: tests for both.

## Deferred, in rough priority

1. Window switcher text and actions (needs compositor text rendering), then the left-edge swipe and first-use tip.
2. Terminal selection popup, search, appearance and extra-keys editor (need Settings integration).
3. Input-mode and display panels.
4. Drag-to-edge snap preview.
