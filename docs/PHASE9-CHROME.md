# Phase 9: themable window chrome (`chrome.v1`) and the chrome preview

Compositor side of Look Studio's *Window chrome* area (contract: `docs/LOOK-STUDIO-SPEC.md` section 7; design and per-look table: `docs/XFCE-THEMES.md` section 4).
Code: `compositor/src/chrome_theme.rs` (format, parser), `chrome.rs` (drawing, shadow, preview scene), `wm.rs` (button order/side, hit testing), `responsive.rs` (metric overrides), `render.rs`, `inner.rs` (`set_chrome_theme`, `set_chrome_preview`), `jni_api.rs`.

## Entry points

| JNI (`CompositorHost`) | Kotlin | Effect |
|---|---|---|
| `nativeSetChromeTheme(h, kv: String)` | `DesktopHost.setChromeTheme(kv)` (remembered, re-applied in `start()`) | parses `chrome.v1`, applies on the next frame; `""` = built-in look; an unchanged theme is a no-op |
| `nativeChromePreview(h, enabled: Boolean)` | `DesktopHost.setChromePreview(on)` (remembered) | demo scene; **off by default** |

Both are queued as `Cmd`s onto the compositor thread (same pattern as `nativeSetEnvironment`); they are safe before a surface exists.

## Format

One `key=value` per line. Blank lines and lines starting with `#` or `;` are comments; a value may end with ` # comment`. Keys are case-insensitive, unknown keys (and `version`, `csd.*`) are ignored, a **missing key keeps the built-in default**, a **bad value falls back for that key only**, numbers are clamped to the range below. Input over 16 KiB is cut, lines over 256 bytes are skipped. Colours: `#RGB`, `#RRGGBB`, `#RRGGBBAA`. Parsing never panics (unit tests incl. a deterministic fuzz loop).

| Key | Default (= the look before themes) | Range / values | Notes |
|---|---|---|---|
| `scheme` | `dark` | `dark`/`light` | picks the default hover tint and the preview body colour |
| `clear` | `#0E1016` | colour | desktop background behind windows (inner WM only) |
| `title.active` / `title.inactive` | `#292E3D` / `#1C1F29` | colour | |
| `title.border` | `#474F66` | colour | outline of floating windows; also the circle-style snap button |
| `border.width` | `1` | 0..8, **logical px** (about dp) | outline of floating windows |
| `title.height.touch` / `.pointer` | `52` / `30` dp | 32..96 / 20..64 | override per input class; the responsive logic (class, scale) is unchanged |
| `title.height.maximized.pct` | `90` | 50..100 | phone-style maximized bar = pct of the height |
| `grab.touch` / `grab.pointer` | `24` / `6` dp | 24..48 / 3..16 | resize border (touch never below 24 dp) |
| `button.size.touch` / `.pointer` | `44` / `28` dp | 32..72 / 16..48 | never larger than the title bar |
| `button.side` | `right` | `left`/`right` | |
| `button.order` | `close,maximize,minimize,snap` | tokens `close`, `maximize`/`max`, `minimize`/`min`, `snap`, comma or space separated | outermost first; omitted tokens do not exist (no drawing, no hit area); `close` is always kept; duplicates dropped |
| `button.style` | `square` | `square`, `flat`, `outline` (alias `classic`), `circle` | see below |
| `button.glyph` | `#E0E6F2` | colour | glyph colour (also the resize handle unless `resize.handle`) |
| `button.close.bg` / `.fg` | `#C7383D` / glyph | colour | close fill and glyph on it |
| `button.hover` | white 10 % (dark) / black 8 % (light) | colour | pointer input only (no hover on touch) |
| `button.circle.close` / `.min` / `.max` | `#FF5F57` / `#FEBC2E` / `#28C840` | colour | circle style |
| `stripe` | `app` | `app` (hash of app id), `accent`, `none` | left stripe of the bar |
| `stripe.accent` | `#3DDC97` | colour | |
| `radius` | `0` | 0..24 dp | **top corners of the bar only** (stepped strips); the client area below stays square |
| `shadow` | `0` | 0..48 dp | stepped translucent rectangles, floating windows with a bar only |
| `shadow.color` | `#00000066` | colour | alpha is the total darkness next to the window |
| `focus.ring` | transparent (off) | colour | 2 px (`focus.ring.width` 1..6) outline on the active floating window |
| `snap.preview` | `#3DDC9733` | colour | overlay colour of the snap example (see below) |
| `resize.handle` | = `button.glyph` | colour | |
| `switcher.scrim` / `.card` / `.card.active` | `#000000B8` / `#212633` / `#4D8CF2` | colour | task switcher |
| `title.text`, `.inactive`, `.size`, `.weight`, `.align` | `#E0E6F2`, `#99A3B3`, 13, 400, `left` | | **parsed and stored, no effect on real windows**: the compositor has no text rendering yet (title bars show the accent stripe only). The preview scene draws a placeholder bar where the text will go, honouring colour and alignment |

Styles: `square` = filled close button (today); `flat` = no fills, close turns red under the pointer; `outline` = square plus a thin outline on every button; `circle` = coloured discs (12 horizontal bands, no antialiasing), glyph appears under the pointer.

Supported but not in the engine's list of section 7 (fine to omit; defaults apply): `title.text.weight`, `title.height.maximized.pct`, `focus.ring.width`, `resize.handle`, `switcher.*`. `border.width` is read as logical px (about dp; exactly 1 dp at the usual density/scale pairing).
Note for the engine: `title.text.*` can be emitted freely but nothing draws real title text yet.
Not implemented (ignored): `csd.policy`, `csd.rule.*` (per-app decoration policy), real title text, rounded *content* corners, blurred shadows, drag-to-edge snapping (see below).

## What applies how

* **Colours, style, stripe, radius, shadow, ring, border width**: next frame. The quads keep stable ids, so Smithay's damage tracker repaints only what changed; an identical theme is dropped before anything is marked dirty (idle stays idle).
* **Button side/order**: immediately (hit testing and drawing share `Wm::button_slots`). A floating layout reserves a slot per configured button so nothing shifts when the snap button hides on a maximized window; compact (maximized/tiled) layouts show only `close` and `minimize`, in theme order, adjacent.
* **Metric overrides (`title.*`, `grab.*`, `button.size.*`)**: go through the responsive engine (`Env.chrome_dp`), i.e. a normal layout change: windows get a configure with the new content size. Changing them while apps run is correct but is not free for the apps; the setup preview has no apps.

## Preview scene (`nativeChromePreview`)

When enabled and at most one client window exists, `render.rs` adds, behind real windows and above the bottom/background layers: an **inactive** demo window, an **active** one (title bar, buttons, stripe, outline, handle, shadow, focus ring, placeholder title bar and text-like body lines) and a **snap-preview** overlay on the right half. It calls the same `window_chrome_ctx`/`window_shadow` as real windows (a test asserts the preview chrome is a prefix of the real chrome output), always as floating windows (so a phone still shows the maximize/snap buttons) with the real device metrics and the active theme.

If the nested window manager is selected and no window exists, enabling the preview starts the inner window manager itself (using the last display size) and disabling it puts the nested one back; an explicit `nativeSetWindowManager` call during the preview wins. Intended flow for the setup screen: `nativeStart`, `nativeSetWindowManager(inner = true)`, attach the surface, `nativeSetChromeTheme`, `nativeChromePreview(true)`; turn the preview off before the real session starts (real windows are drawn in front of it anyway if it stays on with one window).

The snap overlay is a **colour preview only**: dragging a window to an edge does not snap today (snap is the title-bar button), so there is no real overlay to theme yet. `chrome::snap_preview_quads` is ready for when drag-to-edge snapping is added.

## Cost notes

* Everything is solid-colour quads over Smithay's `GlesRenderer` (no new shader, no new dependency, no texture). Default theme: the same quad list as before (regression-tested byte for byte against a copy of the previous function).
* Quads per window: default about 25-30 (bar, stripe, close fill, glyphs, handle, border). `circle`: 3-4 discs of at most 12 strips each (about +40). `radius`: up to +6 strips of the bar. `shadow`: 2-5 translucent rectangles of frame size plus blur (alpha blending, overdraw of at most 5 layers around the window; the window itself occludes the inside); they enlarge the damage area, so the cost shows while dragging a window, not at idle. `focus.ring`: +4. `flat`/`outline` +0..+16. Hard cap 448 chrome quads per window.
* Hover: one extra quad; it needs a redraw on pointer motion, which the cursor already causes.
* Preview: two windows' worth of quads (about 150) while enabled, nothing otherwise; a redraw only when the theme or layout changes.
* Premultiplied alpha: `render.rs::solid` now premultiplies rgb by alpha (needed for translucent theme colours; opaque colours and the black scrim are unaffected).

## Tests (`cargo test -p androkern_compositor`, `cargo clippy -p androkern_compositor -- -D warnings`)

* `chrome_theme`: defaults equal the old constants; the documented example; per-key fallback; clamping; unknown keys; button-order sanitising; hostile and oversize input; 3000 random token soups keep the invariants.
* `chrome`: `default_theme_matches_the_legacy_chrome` (6 devices, floating and maximized state), default metrics equal the old `chrome_for` numbers, metric override behaviour per input class, every style x side x device keeps all quads inside the frame, side/order drive hit testing for every button, compact layouts, reserved snap slot, colours reach the quads, hover only on pointer input, rounded bar/disc/snap geometry, shadow, focus ring, preview scene fit on tiny areas and equality with real chrome.
* `inner`: theme apply is idempotent, live, reaches the layout and resets; the preview switches the window manager and restores it.
* The Android-only code (`android/run.rs`, JNI exports) is covered by `scripts/stage-native.sh` (arm64 release build; both `nativeSetChromeTheme` and `nativeChromePreview` are exported).

## Not verified on a device

Pixel appearance on the GPU (premultiplied translucent quads, stepped corners and discs at real densities), frame cost of shadows during drags, the preview inside the setup screen's surface (surface size/insets there), starting the inner window manager late from the preview, and whether disabling the preview returns cleanly to a nested labwc session.
