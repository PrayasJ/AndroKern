# Vendored: Termux terminal libraries

`terminal-emulator` (VT100/xterm emulator, PTY helper) and `terminal-view` (Android `View` that renders it
and handles selection and gestures), copied from
[termux/termux-app](https://github.com/termux/termux-app) tag `v0.118.3` (commit `5b657c6`).

- Licence: Apache-2.0 (see `LICENSE-APACHE-2.0.txt`). These libraries descend from Jack Palevich's
  [Terminal Emulator for Android](https://github.com/jackpal/Android-Terminal-Emulator), also Apache-2.0.
  Apache-2.0 is compatible with this project's GPL-3.0.
- Changes from upstream: the Gradle build files are rewritten (Kotlin DSL, AGP 9, minSdk 33) and the
  `package=` attribute is removed from the manifests (the namespace is set in Gradle). The upstream unit tests are untouched, and the Java sources are untouched except for one
  addition in `TerminalView`: `setReportsTextEditor(boolean)` (marked `AndroKern change`), used to hide Android's floating
  keyboard toggle while a hardware keyboard is attached.
- The PTY helper `terminal-emulator/src/main/jni/termux.c` is compiled by `scripts/stage-native.sh` into
  `libtermux.so` (the Java class `com.termux.terminal.JNI` loads it).
