# Design gaps: backup, migrate, update, keep-running flows

Boards compared with the app: `PhoneBackupFlow`, `TabletBackupFlow`, `TabletBackups`, `PhoneMigrate{Light,More,Receive,Send,States}`, `TabletMigrate{Light,Receive,Send,States}`, `PhoneUpdate`, `TabletUpdate`, `TabletUpdateStates`, `PhoneKeepRunning(Light)`, `TabletKeepRunning(Light)`.

The app shows each flow as a card on Home/Settings (and the migrate flow as a full-screen sheet), not as separate pages with a tablet sidebar. Phone and tablet boards use the same composables (content is width-limited to 560 dp and centred); the two-pane tablet chrome belongs to the shell and is not part of this area. Light and dark come from the theme tokens (`Ak.colors`), so every light board is the same screen on the other palette. Decision key: **fixed** = done in this pass, **skip** = not done, with the reason.

## Backup and restore (`setup/BackupCard.kt`, `BackupController.kt`, new `BackupText.kt`)

| Board / screen | Gap | Decision |
|---|---|---|
| 01 Backing up | Title, `/home -> file` line, bar, "53 of 84 MB, checksum on the fly", Cancel. App had an indeterminate bar and no Cancel. | **fixed**: byte counter (`CountingOut`), file name, Cancel (stops tar via the stream, deletes the half-written file). Backup total is unknown (compressed on the fly), so the bar stays indeterminate and the line reads "N MB so far"; restore uses the document size for a real bar. |
| 02 Saved | "Backup saved", `name . size`, `sha256 a1b2c3..9f3e`, Open folder, Done. | **fixed**: name, size, short and full checksum, "Done". **skip** Open folder: the target is a SAF document, no reliable folder intent. |
| 03 Restore preview (user, files, made by, checksum OK) | App goes straight from the picker to restoring. | **skip**: needs a metadata file inside the archive and a two-step restore API in `HomeBackup` (installer module, outside this area). Result screen now shows name, size, "Checksum verified". |
| Restore confirm (TabletBackups) | Title and "safety copy first" wording. | **fixed**: wording now states the safety copy (kept aside as `home.before-restore`). Checkbox "make a safety copy" **skip**: the copy is always made, which is safer. |
| 04 Before a migration ("Back up before updating?") | Needs the release manifest to say the data format changes. | **skip**: `ReleaseManifest` has no schema field. Hook: manifest `dataSchema` plus a dialog in `UpdatesCard` that calls `onBackup`. |
| Tablet 04 Backup failed | "Backup failed", "Nothing was changed on this device", Choose another folder, Try again. | **fixed** (also a restore variant: "Restore failed", Choose another backup). |
| TabletBackups idle: "Last backup 13 days ago" | App had no last-backup line. | **fixed**: persisted timestamp, relative text (`BackupText.lastBackup`). "84 MB of your files" **skip** (walking home is slow; needs a cached size). |
| TabletBackups list of previous backups, detail pane, Delete this backup | Backups are files the user picked; the app keeps no index. | **skip** (no backup library in the product; would need an app-owned backup folder). |

## Move to another device (`migrate/*`)

| Board / screen | Gap | Decision |
|---|---|---|
| Settings entry row | Row text "Send or receive your setup over Wi-Fi" lives in the Settings list. | **skip**: Settings is another agent's. Card button reads "Send or receive a setup". |
| Choose a role | Titles "Send my setup" / "Receive a setup", device description, prerequisites note. | **fixed** (copy). Version number "0.2 or newer" replaced by "a compatible version" (the app cannot promise a number). |
| Pair (old device) | Device chips (this device / other), instruction, QR, 6 digit boxes, countdown, "Waiting for the other device...", Cancel. | **fixed**: chips, instruction, waiting line. Address note kept (needed when discovery fails). |
| Receive: scan or type | Camera hint, 6 digit boxes, "Find the other device". | **fixed** copy and button. Digit boxes **skip** (single field works with IME and paste). Live camera preview **skip**: `QrScanner` is the `NoScanner` default until a scanner dependency is chosen (documented in `PHASE7C-MIGRATE.md`). |
| Receive: finding the device | Stage list: same Wi-Fi network, Found X, Secure connection, Compare words. | **fixed**: `Connecting` shows the stage list. Wi-Fi name and IP **skip** (needs location/Wi-Fi permission). |
| Check the words | "Check the other device / Do the words match?", chips with Sending/Receiving, the words, "Nothing is sent until both confirm", "Confirm: they match", "These don't match". | **fixed** (word count follows 3 or 4 words). |
| Choose what to send | Rows with sizes, sensitive switch with pill, TOTAL and TIME, "new device has 38 GB free", Start sending. | **fixed**: Total/Time card, folder picker section, sensitive pill. **skip** free space of the new device (only known after the plan is sent; the refusal screen covers it). |
| Pick folders sheet / Private keys warning | Separate sheet; warning dialog. | Warning **fixed** (dialog when switching a sensitive item on). Folder sheet **skip** (folders are inline; same data). |
| Sending / Receiving | Chips, big percent, speed, `1.7 of 4.0 GB . about 3 min left`, per-item rows, keep-screen note. | **fixed** except per-item rows: **skip**, the engine reports one total, not per item. |
| Paused | `41% paused`, `resume when ready`, Resume. | **fixed**. |
| Cancel confirmation | Dialog "Cancel the transfer?". | **fixed** (was cancelling at once). |
| Transfer complete / Your setup arrived | `4.0 GB in 5 min 41 s . checksum verified`, per-item list, kept-as note, Open terminal, Delete the previous data. | **fixed**: duration (stamped by `MigrateUi.stamped`), kept-as note, delete with confirm (`deleteKept`), Open terminal via hook. Per-item list **skip** (see above). |
| States: connection lost | Title, `dropped at 41% (1.7 of 4.0 GB)`, `Retrying... attempt 3`. Buttons Try to reconnect now, Keep waiting. | **fixed** text. Reconnect-now **skip**: the engine retries on a 3 s timer, no manual trigger. |
| States: wrong code / expired | "That code is not right ... N tries left", "The code expired ... 2 minutes", Get a new code, Back. | **fixed** copy and buttons. "Scan the QR code instead" **skip** (no scanner). |
| States: not enough space | NEEDED and FREE HERE boxes, "needs 2.1 GB more", Choose what to send again, Open Storage settings, Cancel. | **fixed**; Storage settings through `MigrateHooks.openStorage`. |
| States: update the new device first | Check for updates, Send only files, Back. | **fixed** copy; Check for updates via `MigrateHooks.checkUpdates`. "Send only files" is a note (needs engine support to restart with a preselected scope). |
| States: router blocks | Wi-Fi Direct / hotspot buttons. | **skip**: the engine cannot tell client isolation from a timeout; the error text for a failed connect already mentions hotspots. |

## Updates (`app/src/github/.../home/UpdatesCard.kt`, `update/*`, new `update/UpdateText.kt`; `fdroid` flavor shows nothing, by design)

| Board / screen | Gap | Decision |
|---|---|---|
| Available | Channel pill, "AndroKern 0.2.0", "You have 0.1.0 . 28 MB", WHAT IS NEW bullets, "updates replace only the app" note, Download 28 MB, Later. | **fixed**. The note drops "this update does not change your data format" (the manifest cannot say so). |
| Verifying | Stage list: Download, Checksum, Signature, Ready to install. | **fixed** (`UpdateText.stages`; checksum and signature are one engine step, so the signature row stays pending until Ready). |
| Bad checksum | Title, text, `expected 9c1f..e07a . got 41b8..2d5c`, Try again, Report a problem. | **fixed** (report opens the repo's issue page). |
| Wrong key | Title, text, Delete the file, Learn why. | **fixed** except Learn why (**skip**, no docs page yet). |
| Offline / interrupted (tablet 04) | "Waiting for network", Try now, Cancel. | **fixed** (shown for OFFLINE and DOWNLOAD_INTERRUPTED; the "63%" is only shown if the caller knows it). |
| Rolled back after failed health check | Needs an APK-level rollback. | **skip**: no such mechanism exists (only the runtime layers roll back, `RuntimeLayers`). Hook: a persisted "rolled back from X" flag plus a `FailReason`. |
| Tablet "Install when ready" | Install button in Ready. | **fixed** (Install X and Later). |
| Settings rows (installed, source, last checked, mode, channel, metered, privacy text) | Not in the boards. | kept. |

## Keep Linux running (`home/KeepRunningCard.kt`, `keeprunning/*`)

| Board / screen | Gap | Decision |
|---|---|---|
| Overview, three ways | Notification and battery rows with pills, the three options (Shizuku marked Easiest, Developer options, adb), Fix it for me, Copy the adb command. | **fixed**: three option rows, "Easiest" pill, developer-options shortcut (Android 14+), "Copy the adb command". The Shizuku state panel is inline under the options instead of a separate screen. |
| Shizuku not installed | Title, explanation, two start methods, Get Shizuku, Use adb instead. | **fixed** (copy, section label). "Use the adb command instead" **skip**: the adb command is already on the same card. |
| Installed, not running | Numbered steps, restart note, Open Shizuku, Check again. | **fixed**. |
| Running, needs permission | Shizuku prompt mock, "What AndroKern will run", note, Allow, Not now. | **fixed** except the prompt mock and Not now (**skip**: nothing to dismiss inline). |
| Applying | Commands, stages raise / stop / read back, "you can leave". | **fixed**: real step reporting from `FixRunner.onStep`, `FixModel.stages`. |
| Applied and verified | Reading cards, restart warning, Done, Undo. | **fixed** (read-back rows, warning note, Check again, Undo). |
| Failed | "That did not work", reason, run it yourself, Try again, Copy. | **fixed**. |
| Light boards | Same screens on the light palette. | Covered by theme tokens. |

## Hooks needed from other areas

- `MigrateCard(layout, sessionsOpen, hooks = MigrateHooks(openStorage, checkUpdates, openTerminal))`: Settings/Home (`SettingsTab`, `HomeShell`) should pass navigation callbacks for the buttons to appear. Defaults keep today's call sites compiling.
- `ui/FlowParts.kt` adds `FlowNotice`, `StatusHead`, `MonoBox`, `KeyValueRow`, `SectionLabel` for reuse. `AddonCard.InfoNote` is no longer used by this area.
- A "back up before updating" prompt needs `dataSchema` in the release manifest (installer/update).
- A restore preview needs a metadata entry in the backup archive (installer `HomeBackup`).
