# Soft keyboard test checklist (needs a person with Gboard)

Host tests cover the call sequences (`ImeCompositionTest`, `ImeTest`); none of this has run against the real keyboard. Use a debug build, Gboard as the default IME, touch only (no hardware keyboard), `adb -s <serial>` for logs.

Two paths exist:

- **Text-input path** (a Wayland client connected straight to our compositor has a text field focused): full `InputConnection`, composition goes through `zwp_text_input_v3`.
- **Key path** (everything inside the nested labwc, XFCE apps in inner mode without text-input, terminals): `TYPE_NULL`-style connection; text is typed as US-layout key presses (`TextKeys`). Characters with no key (accents, emoji, other scripts) are dropped.

Note which path each app uses; a failure may be the path, not the keyboard.

## Key path (xfce4-terminal, a GTK text field, Firefox URL bar)

1. Tap the app, open the menu handle (right edge) > Keyboard. Gboard appears.
2. Type `hello world` slowly. Expect exactly `hello world`, no doubled or missing letters.
3. Type `Hello, World! 123 +=_-/\"'` (Shift, digits, symbols). Expect it verbatim (US layout in the guest).
4. Swipe-type three words. Expect each word plus a space, once each. **(Fixed path, verify first.)**
5. Pick a suggestion from the strip. Expect the word once.
6. Backspace: single tap, hold (repeat), over a selection. Expect characters deleted one by one.
7. Enter: new line in a multi-line field; runs the command in the terminal.
8. Tab and arrow keys on Gboard's number/symbol pages.
9. Type an emoji or `é`: nothing typed (known limit); no crash, no stuck Shift afterwards.
10. Dictation (mic key): result appears or nothing; no duplicate text.

## Text-input path (needs a client on our compositor with text-input, e.g. a Qt/GTK app launched outside labwc)

1. Tap a text field: keyboard shows within ~0.3 s. Tap outside: hides after ~0.25 s, no flicker when moving between two fields.
2. Type `helo` then accept the autocorrect on space. Expect `hello `; the underlined word is replaced, not appended.
3. Type a word, backspace twice into it, keep typing. Expect one word, no duplicated prefix. **(setComposingRegion; verify.)**
4. Type `teh `, tap the autocorrected word and pick another suggestion. Expect replacement.
5. Swipe-type into a non-empty field after other text; into the middle of a line.
6. Select text, type over it. Expect replacement.
7. Drag the space bar to move the cursor. Expect the cursor to move (becomes arrow keys).
8. Password field: keyboard has no suggestions/learning; text arrives.
9. Number / phone / URL / email fields show the matching keyboard layout.
10. Dismiss the keyboard with the keyboard's own down arrow, then tap another field: the keyboard comes back. **(Fixed: dismiss was never reported; verify.)**
11. Rotate while composing: no stuck underline, word is committed.
12. Switch away (home) while composing, come back: no duplicated word.

## Floating bar on the left edge

Findings (Brave Ark `0a5de4d3`, Android 16): the device has two `TYPE_APPLICATION_OVERLAY` windows that are not ours: `com.ocm.stylus` (100x100, `TOP|START`, i.e. left edge, y=600) and `com.brave.sidebar` (70x250, right edge). Gboard's `InputMethod` window was hidden (`mInputShown=false`) after a tap. Our own overlay (menu handle) is on the right edge. So the left-edge bar is very likely the OEM stylus floating tool, not Gboard and not us.

To confirm with a person:

1. Tap the desktop with a finger; note whether the bar appears. Repeat with the stylus away/off.
2. While it is shown run `adb -s <serial> shell dumpsys window windows | grep -B2 -A6 -E 'ocm.stylus|brave.sidebar|InputMethod'` and see which window is new or visible.
3. Settings > Stylus (Brave): turn the floating tool/shortcut off; see if the bar goes.
4. Switch the default keyboard to another IME (AOSP / Samsung) and tap again; if the bar stays it is not an IME feature.
5. Gboard > Settings: turn off "Show keyboard toolbar" / stylus handwriting; retest.

If it is the OEM overlay nothing in the app can hide it.

## What the app already sets (suppresses IME-side bars)

`IME_FLAG_NO_EXTRACT_UI | NO_FULLSCREEN | NO_ACCESSORY_ACTION | NO_ENTER_ACTION`, `setStylusHandwritingEnabled(false)`, `setAutoHandwritingEnabled(false)`, `importantForAutofill=noExcludeDescendants`, `importantForContentCapture=noExcludeDescendants`, `NO_PERSONALIZED_LEARNING` on password/sensitive fields. No `privateImeOptions` (Gboard's are undocumented and unverified).
