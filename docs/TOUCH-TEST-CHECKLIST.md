# Touch input: manual test checklist

The pure logic (`GestureRecognizer`, `TouchRouter`, `TouchMap`, `PointerMap`) is covered by host unit tests
(`InputTest.kt`, `TouchSequenceTest.kt`). Real multi-finger input cannot be injected with `adb shell input`, so these
need a person with a real touchscreen. Use a scrollable page (Firefox) and a terminal with a long scrollback.
Scroll rate: one wheel notch = 60 px of finger travel at scale 1 (15 logical px at the desktop scale).

## Setup
- [ ] Desktop running, touch mode `Full` (default), no hardware mouse attached.

## One finger
- [ ] Tap a link/button: one left click at the finger, no double click.
- [ ] Tap a text field: caret appears, keyboard shows.
- [ ] Press and hold ~0.45 s: haptic tick; lift without moving: context menu (right click) at the press point.
- [ ] Press, hold for the tick, then move: left-button drag from the press point (select text, drag an icon); lift ends the drag.
- [ ] Touch and slide before the tick: pointer follows, no click, no drag (hover only).
- [ ] Slight finger wobble (< 9 dp) during a tap still clicks.
- [ ] Title bar / resize grip: press-and-drag moves/resizes at once; no long-press wait.
- [ ] Edge swipes (left/right/bottom, 12 dp strip) report the swipe, an edge *tap* does nothing.

## Two fingers
- [ ] Both fingers up the screen: page scrolls **down** (natural), smooth, stops when fingers stop; no momentum.
- [ ] Both fingers down: page scrolls up. Fingers left/right: horizontal scroll follows the fingers.
- [ ] Scroll speed feels 1:1 with the content (a page moves about as far as the fingers).
- [ ] Lift the two fingers in either order, and one at a time slowly: scroll stops, no stray click, remaining finger does nothing.
- [ ] Pinch apart in a browser/image viewer: zooms in. Pinch together: zooms out. Afterwards, type a letter: it is **not** Ctrl+letter (Ctrl released).
- [ ] Pinch, then drop a third finger mid-pinch: zoom stops, Ctrl released.
- [ ] Two-finger tap (quick, no movement): middle click (paste in terminal, open link in new tab). Exactly one click; slow (> 0.3 s) tap does nothing.
- [ ] Two fingers resting, then starting to scroll with slight spread: still scroll, not pinch (and vice versa).

## Interruptions (no stuck state)
- [ ] Start a drag, pull down the notification shade / press Home mid-gesture; return: no button held (hover over items; no drag in progress).
- [ ] Start a pinch, press Home; return: type a key, no Ctrl-modified behaviour.
- [ ] Rotate/resize while a finger is down: no stuck button.
- [ ] Switch touch mode (`Hover`/`None`/`Full`) with a finger down: no finger stays "down" in the app.

## Palm, stylus, mouse
- [ ] Rest the side of the palm on the screen while tapping with one finger: tap still clicks, no scrolling or middle click.
- [ ] Stylus tip: left click/drag. Barrel button + tip: right click (not left+right). Eraser end: middle click.
- [ ] Hover the stylus with the barrel button held and move out of range: no right button left held (see Known gaps).
- [ ] USB/Bluetooth mouse: buttons, wheel (forward = up), horizontal wheel; touch afterwards still works.
- [ ] Mouse press while a finger is down, or finger while mouse is held: no stuck buttons.

## Known gaps (need DesktopInput.kt changes, outside the touch files)
- `DesktopInput.onTouch` should pass `tools` (per-pointer `getToolType`) and `canceled` (`e.flags and FLAG_CANCELED != 0`) to
  `TouchMap.ops` so palm touches are dropped and system-cancelled lifts do not click.
- `DesktopInput.releaseAll` should call `router.cancel()` instead of `router.recognizer.cancel()` so raw `wl_touch` points
  (None/Hover modes) are cancelled too.
- `onGenericMotion` ignores `ACTION_HOVER_EXIT`: a stylus leaving range with the barrel held keeps the right button down. Call
  `apply(pointer.releaseAll())` on `ACTION_HOVER_EXIT`.
- Edge taps (12 dp strip) are swallowed by design; that includes scrollbars on the right edge of a maximised window.
