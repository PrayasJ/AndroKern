# Look Studio: design board text ("Make it yours")

For the designer. Same design language as the rest of the app (`design/README.md`, tokens in `app/.../ui/Theme.kt`: `Ak.colors`, Inter, JetBrains Mono, 56 dp buttons radius 20, cards radius 18, pills, `AkBar`). Boards to add, dark and light each: `TabletLookStudio`, `PhoneLookStudio`, `TabletLookStates`, `PhoneLookStates`, plus a `SettingsLookCard` row on `TabletSettingsTheme*` / `PhoneSettingsTheme*`.
The preview is **never a mock-up**: it is the real compositor and the real guest XFCE session. Where no session runs, the board shows a still of a real render (`docs/themes/screens/*-panel-desktop.png`, bundled as small WebP in `res/drawable-nodpi/look_still_*.webp`, 182 kB in total).
Engine contract: `docs/LOOK-STUDIO-SPEC.md`. Code: `app/.../setup/look/`.

## 1. Where it appears

1. **Setup, after the desktop add-on finished installing** (the base install and the Desktop offer come first; the offer text does not change). A full screen, not a dialog. Skippable. Shown once; Back also means Skip.
2. **Settings > Appearance** and **Settings > Desktop**: a card *Desktop look* with the button *Open Look Studio*. Hidden until the desktop add-on is installed.

The same screen in both places; in setup the title area carries "Step 5 of 5" (hidden in Settings).

## 2. Layout

### Tablet / landscape (>= 840 dp wide, or >= 600 dp and landscape)

```
+--------------------------------------------------------------------------------------------+
| Make it yours  (Optional)                                         [ Skip, use defaults ]   |
+-----------------------------------------------+--------------------------------------------+
| +-------------------------------------------+ | Start from a look                          |
| | thin device frame, 16:10                  | | [AK Dark][AK Light][Material][Dock]...  >  |
| |  LIVE DESKTOP (real compositor surface)   | |                                            |
| |                                           | | (Appearance*)(Widgets*)(Icons)(Cursor)...  |
| |  [Hold to compare]                        | |                                            |
| +-------------------------------------------+ | Widgets                                    |
| Live desktop. Press and hold it to compare.   | Buttons, menus and controls in apps.       |
|                                               | +---------------+ +---------------+        |
|                                               | | swatch strip  | | swatch strip  |        |
|                                               | | AndroKern [Popular]                      |
|                                               | | Our own palette...                       |
|                                               | | Already installed                        |
|                                               | +---------------+ +---------------+        |
|                                               | [ Next: Icons ]                            |
+-----------------------------------------------+--------------------------------------------+
| Downloads for your choices: +50 MB, 3.1 GB free.                                           |
| [ Reset to defaults ]                       [ Done ]                                       |
+--------------------------------------------------------------------------------------------+
```

Left column 1.25 : right column 1. Preview as large as the column allows, always 16:10, inside a 3 dp frame (`line` colour, radius 18) over `deep`. Right column scrolls on its own; the preview column scrolls only if the window is very short.

### Phone / portrait

```
+------------------------------+
| Make it yours   Skip, use    |
| (Optional)         defaults  |
| +--------------------------+ |
| |  LIVE DESKTOP  (~40 % h) | |   collapsible
| +--------------------------+ |
| caption               Hide preview |
| Start from a look  [..][..]> |
| (Appearance*)(Widgets)(Icons)> |
| options in a 2-column grid   |
| [ Next: ... ]                |
| Downloads ...                |
| [Reset to defaults] [ Done ] |
+------------------------------+
```

Preview height = 40 % of the window (min 160, max 360 dp). *Hide preview* removes it (the session keeps running) and gives the space to the options; *Show preview* brings it back.

## 3. Parts and copy

**Top bar.** Title *Make it yours* (titleLarge). Under it a neutral pill *Optional* and, in setup, "Step 5 of 5". Right: text button **Skip, use defaults** (48 dp target, accent colour). It is on screen in every state. No confirmation. Skipping keeps the AndroKern look (works offline) and the step is not offered again.

**Presets row** (label *Start from a look*): horizontal tiles, 132 dp wide, the real render as picture (16:10, radius 10), name (labelMedium) and one-line tag. Ten tiles: AndroKern Dark (Our palette, dark), AndroKern Light, Material (Orchis, light), Dock (Top bar and dock), Taskbar (Start button and tray), Nord (Cool developer blues), Mocha (Catppuccin Mocha), Classic (Greybird and Tango), High contrast (Black, white, yellow), Tablet XL (Big touch targets). Selected tile: accent border 2 dp + `accTint`. A preset sets every area (one change for Compare), starts the missing downloads together, and the user then tweaks any area. The selected tile stays marked only while every area still matches it.

**Area chips** (tabs, 48 dp, pill shaped): Appearance, Widgets, Icons, Cursor, Fonts, Panel, Windows, Wallpaper, Terminal, Apps. A chip carries a small accent **dot** when its area differs from the defaults ("customised"). Selected chip: accent border + `accTint`.

**Area header.** Area name (titleMedium) and its one line: Appearance "Dark, light or automatic, and the accent colour." / Widgets "Buttons, menus and controls in apps." / Icons "Icons of apps, files and folders." / Cursor "The mouse pointer." / Fonts "Text in apps and windows." / Panel "The bar or dock, and how big it is to touch." / Windows "Title bars, buttons, corners and shadows." / Wallpaper "The picture behind your windows." / Terminal "Colours of the terminal window." / Apps "Browser and code editor."

**Option card** (equal-width, 2 columns; radius 16, `surf2`, 1 dp `line`; selected = 2 dp accent + `accTint`; waiting for download = 2 dp blue):
1. swatch strip (28 dp tall, 2 to 5 colours, from the real palette);
2. name (titleSmall) and, on the top options of the area, a green **Popular** pill;
3. the one-line character (bodySmall, muted, up to 3 lines);
4. Windows only: the chrome detail line, e.g. "Buttons left · corners 10 · soft shadow";
5. the size line: **Already installed** (green) or **+12 MB** (installed size, as the add-on card counts);
6. **Applies after restart** (muted) on options of areas that reach only newly started apps (Cursor, Fonts, Terminal).

Per area:
* **Appearance**: Dark, Light, Automatic ("Follows the app and the time of day."), then *Accent colour*: six round swatches (Green, Blue, Purple, Amber, Pink, Teal), 48 dp targets, selected = thick ring. Greyed with the line "Accent colours work with the AndroKern widgets. The other themes bring their own." when the widget theme has a fixed palette.
* **Widgets**: AndroKern (Popular), Orchis, Arc, Greybird, Nord (Popular), Catppuccin (Popular), Dracula, Gruvbox, Adwaita, High contrast.
* **Icons**: Adwaita (Popular), Adwaita + colour, elementary (Popular, +35 MB), Tango, Papirus (+187 MB, "Beautiful and complete, but large.").
* **Cursor**: Adwaita (Popular), Adwaita large, DMZ white, DMZ black.
* **Fonts**: Inter + JetBrains Mono (Popular), Noto Sans, Roboto, Open Sans, DejaVu, Inter large.
* **Panel**: Bar, Dock, Taskbar (all Popular), Classic top; then a segmented control **Touch size** `S · 48` `M · 56` `L · 64` (each segment 48 dp tall).
* **Windows**: Rounded (Popular), Mac-like (Popular), Windows-like, Flat, Classic, Bold outline.
* **Wallpaper**: AndroKern (Popular), Aurora (Popular), Dusk, Material blue, Wave, Xfce blue, Plain dark, Plain light.
* **Terminal**: AndroKern (Popular), Nord (Popular), Catppuccin Mocha (Popular), Catppuccin Latte, Dracula, Gruvbox, Solarized dark, Solarized light.
* **Apps**: the existing browser and code editor pickers of the desktop card, plus a button *Apply app changes* (installing is not instant; a note "Changing apps… this keeps running if you leave." while it runs).

**Next button** at the end of each area: *Next: Icons* when the area was changed, *Skip widgets, next: Icons* when not. This is the per-step skip; the last area has none (use Done).

**Quiet notes** (info strip `surf2`, 12 dp radius), shown under the header: the rules' side effects ("Nord is dark only, so Appearance is now Dark." / "Nord is dark only, so Widgets are now AndroKern.") and soft advice ("The dock looks best with elementary icons.", "Large Inter text suits high contrast."). Greyed option reason: "Choosing this switches Widgets to AndroKern." Nothing is ever refused by the screen.

**Restart strip** (amber info strip + tonal button *Restart apps*): "Applies after restart: cursor, fonts. Open apps keep the old look until they are restarted."

**Bottom bar.** Line (muted, red if it does not fit): "Downloads for your choices: +50 MB, 3100 MB free." ("Installing… " in front while a download runs). Buttons: tonal **Reset to defaults** (instant, no download, cancels waiting downloads), primary **Done** (**Done, skip pending** while downloads wait: they are cancelled and the earlier choice stays). Done commits.

## 4. The preview and its states

Frame: 16:10, 3 dp `line` border, radius 18, `deep` behind. Corner badge: neutral pill **Hold to compare** (when there is something to compare), amber pill **Before** while held.

| State | What is shown | Copy |
|---|---|---|
| Not started | still of the nearest look, dimmed 55 % | "Live preview" / "Start the desktop to see every change on it." / button **Start preview** |
| Starting | same, with the hex loader (static hex mark when animations are off) | "Starting the desktop…" / "A few seconds the first time." |
| Live | the real desktop; no keyboard, no touch is forwarded | caption: "Live desktop. Every choice shows here at once." / "… Press and hold it to compare." / "Showing before. Let go to see your choice." |
| Unavailable (session failed, or no compositor in this build) | the compositor's chrome preview scene when the host provides it, else the still; dark strip at the bottom | "A picture, not the live desktop. <reason>" / button **Try again** |

The still is chosen from the real renders: the preset that matches the current choices best (widgets and panel break ties). Caption: "The picture is a real render of the nearest look."

**Compare (hold to peek).** Press and hold the preview for 0.35 s: the previous state (before the last change; a preset is one change) is applied to the live desktop and the badge reads *Before*. Release: the choice returns. A tap does nothing. Nothing to compare until the first change.

## 5. Option states (per card)

| State | Look |
|---|---|
| Ready | size line green "Already installed", or "+N MB" before choosing |
| Installing | blue border, progress bar (`AkBar`, indeterminate until the engine reports), "Installing…" or "Installing 40%", text button **Cancel** (48 dp). The old choice stays active until it is done |
| Failed | red line "Download failed. <plain message>", text button **Retry** |
| Not enough space | red line "Not enough space: needs 250 MB, 150 MB free.", button **Check again** (after freeing space) |
| Selected | accent border and tint |
| Disabled by a rule | amber reason line; tapping it still works and applies the rule |

## 6. Accessibility

* Every card is one radio button with a spoken description: "Orchis, popular. Material Design: rounded and airy. +15 MB." Chips are tabs and say "changed" when marked. Accent swatches say "Accent Purple". Preview: "Live desktop preview" / "Preview. Press and hold to compare with before."
* All targets 48 dp or more (chips, swatches, segments, text buttons).
* Reduced motion: no animations of our own; the loader is replaced by the static hex mark when Android's animation scale is 0.
* Not colour alone: selection is a border and tint plus the radio state; failure and no-space carry text.
* Hold-to-compare has no alternative gesture yet: a screen reader user can still change and look; add a "Compare" toggle button if testing shows it is needed.

## 7. Settings card

Title *Desktop look*; text "Pick widgets, icons, fonts, panel, windows and more, and see each change on your real desktop."; tonal button **Open Look Studio**. Shown in Settings > Appearance and Settings > Desktop once the desktop add-on is installed and the engine is present.
