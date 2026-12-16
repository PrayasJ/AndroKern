# Phase 7: Shizuku "Fix it for me" for the background process limit

Written and host-tested without a device. Section "Needs a device check" lists what only a phone can confirm.

## Verified from Shizuku's own docs (fetched 2026-12-16)

Sources: github.com/RikkaApps/Shizuku-API (README, `Shizuku.java`, demo manifest), github.com/RikkaApps/Shizuku (README), shizuku.rikka.app/guide/setup, Maven Central metadata.

| Item | Fact |
|---|---|
| Library coordinates | `dev.rikka.shizuku:api:13.1.5` and `dev.rikka.shizuku:provider:13.1.5` (Maven Central; both list 13.1.5 as latest/release). Used here as plain strings in `app/build.gradle.kts`. |
| Manifest | `rikka.shizuku.ShizukuProvider`, authority `${applicationId}.shizuku`, `exported=true`, `multiprocess=false`, `permission=android.permission.INTERACT_ACROSS_USERS_FULL` (keeps ordinary apps out). Added. Shizuku's own permission is `moe.shizuku.manager.permission.API_V23`; it is requested at runtime through `Shizuku.requestPermission`, and the library's manifest declares it (see "merged-manifest check). |
| Package visibility | Android 11+ hides other apps; a `<queries><package android:name="moe.shizuku.privileged.api"/>` entry is needed to detect the install. Added. |
| Running | `Shizuku.pingBinder()`; calling other `Shizuku` methods without a live binder throws `IllegalStateException`, so every call is wrapped. Listeners: `addBinderReceivedListener`, `addBinderDeadListener`. |
| Version | `Shizuku.isPreV11()` true means unsupported (shown as "too old"). |
| Permission | `Shizuku.checkSelfPermission() == PERMISSION_GRANTED`; else `shouldShowRequestPermissionRationale()` true means the user picked "deny and don't ask again"; else `requestPermission(code)` and listen with `addRequestPermissionResultListener`. |
| Shell commands | `Shizuku.newProcess` is `private` in `Shizuku.java` 13.x and its README says apps "have to use `UserService` instead". Used: `Shizuku.bindUserService(UserServiceArgs, ServiceConnection)` with an AIDL service class in our APK that runs in a separate process as shell (uid 2000) when Shizuku was started with adb, root (0) when started with root. `UserServiceArgs` needs `tag` and `version` (R8-safe identity). Unbinding does not kill the process: the service implements transaction `16777114` (`destroy()` in AIDL) and exits. Done in `ShizukuFixService`; the bridge unbinds with `remove=true` after every run. |
| Start (computer) | `adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh` (documented for Shizuku 11.2.0+). Must be repeated after every reboot. |
| Start (on device) | Android 11+: enable Developer options, turn on Wireless debugging, pair once (Shizuku's notification takes the pairing code), tap Start in Shizuku; if it does not start, toggle Wireless debugging off and on. Repeat after every reboot. Root devices can start it directly. |
| Licence | The API and provider libraries (Shizuku-API repo, `LICENSE`) are **MIT**. The Shizuku app (separate repo) is Apache-2.0 with extra conditions (no reuse of its icon, name or `moe.shizuku.manager.permission.*` names) that do not affect us: we only depend on the MIT libraries and never redistribute the app. Both are GPL-compatible. The earlier assumption "Apache-2.0 for the library" was wrong; use MIT in the notices. |

Third-party notice to add (THIRD_PARTY_NOTICES.md does not exist on this branch; whoever creates it should add this entry): `Shizuku API and provider 13.1.5, Copyright (c) 2021 RikkaW, MIT License, https://github.com/RikkaApps/Shizuku-API`.

## The commands and their read-back

```
device_config put activity_manager max_phantom_processes 2147483647
settings put global settings_enable_monitor_phantom_procs false
read back:  device_config get activity_manager max_phantom_processes    -> 2147483647
            settings get global settings_enable_monitor_phantom_procs    -> false
unset keys print "null".
```

Status of each claim:

- Verified from the repo's earlier spike and widely documented practice (not re-verified here against AOSP source; there was no network path to cs.android.com in this session): these two commands are the community-standard way to lift the Android 12+ phantom process limit (default 32), and the shell user may write both (`WRITE_DEVICE_CONFIG`, `WRITE_SECURE_SETTINGS` are granted to shell).
- Unverified, must be checked on the devices: on Android 14+ the "Disable child process restrictions" developer toggle is understood to write `settings_enable_monitor_phantom_procs` (so the card's second command and the toggle are the same switch; the card tells the user about both). Whether `max_phantom_processes` is still honoured on Android 15 to 17, or whether the settings flag alone governs, is unknown here. The read-back only proves the values were stored, not that the system kills fewer processes.
- Unverified: `device_config` values can be overwritten by server-side flag syncs. The existing adb command in the card also runs `device_config set_sync_disabled_for_tests persistent` for that reason. The Shizuku path deliberately runs only the two commands the plan lists; the read-back and the explicit "Check again" button reveal a reset. If devices show resets, add `device_config set_sync_disabled_for_tests persistent` (and its undo `none`) to the allow list as a third command.
- Unverified: persistence across reboot. The card says it may need repeating after a restart.

## Design of the implementation

Package `dev.androkern.app.keeprunning`, all new files; shared files touched minimally (`AndroidManifest.xml`, `app/build.gradle.kts`, `KeepRunningCard.kt`).

| File | Role | Tested on host |
|---|---|---|
| `PhantomFix.kt` | Command builders, exact-match allow list, `Reading` parsing ("null" is unset, empty or error is unreadable), `Snapshot` encode/decode, `ShellResult` | yes |
| `FixRunner.kt` | Apply (read, write, read back, roll back on any failure), restore, verify, against a `Shell` interface | yes, with a fake device |
| `FixModel.kt` | States Unavailable(NotInstalled, Stopped, NeedsPermission, TooOld), Ready, Working, Applied, Failed; reducer returning an optional effect | yes |
| `ShizukuFixService.kt` + `IShizukuShell.aidl` | User service in the shell process; re-checks the allow list and refuses anything else | allow list yes; process no |
| `ShizukuFixBridge.kt` | The only file calling the Shizuku API; all calls guarded | no (device) |
| `ShizukuFixController.kt`, `ShizukuFixSection.kt` | Compose state and the card section | no (device) |

Rules enforced:

- Nothing runs without a tap: only `ApplyTapped`, `UndoTapped` and `RecheckTapped` produce an effect (tested); passive refresh only reads Shizuku's own status (`pingBinder`, permission), never runs a shell command. Even reads of the two settings happen only inside an Apply, Undo or Check again action.
- Allow list: gets, deletes, `put` of `max_phantom_processes` with 1 to 10 digits at most 2147483647, and `put` of the monitor key with `true` or `false`. Enforced in `FixRunner` and again inside the shell-side service. Arguments are passed as an argv array, never through `sh -c`.
- Idempotence: applying when already at the target writes nothing and keeps the saved snapshot; if the values were already set (for example by adb) the snapshot is marked not undoable and the Undo button is hidden.
- Undo: the values read before applying are saved (SharedPreferences `keeprunning`) and put back; an unset value is restored by `delete`; a previous value that is not representable by the allow list falls back to `delete` (Android's default).
- Failure handling: a failed or ignored write rolls back and reports it; a dead Shizuku mid-run gives `Failed` with the exception text, and Try again is offered together with the adb command.
- Card with Shizuku absent: dependency is bundled, so no ClassNotFound; any `Throwable` from a Shizuku call maps to "Stopped" or a failed outcome.

The UI follows boards `PhoneKeepRunning*`/`TabletKeepRunning*` states 02 to 07 inside the existing card, with the copyable adb command and the Developer options text kept below as the other two options.

## Needs a device check (Brave Ark on Android 16, OnePlus 13)

1. All card states: Shizuku not installed, installed and stopped, running without permission (system prompt, and "deny and don't ask again" path), granted, applied, failed (stop Shizuku mid-run).
2. That the user service binds (process name `<package>:phantom`), runs as uid 2000, and that `device_config` and `settings` writes succeed from it (SELinux and `device_config` permission on Android 16).
3. The read-back values; whether they survive a reboot and a flag sync; whether the Android 14+ developer toggle reflects the setting.
4. Actual behaviour: with the fix, a process tree above 32 is no longer killed (`dumpsys activity settings`, logcat "Process ... is excessive").
5. Merged manifest contains `moe.shizuku.manager.permission.API_V23` (check with `aapt dump permissions`), the card on both form factors, Undo restoring the original values.

## Risks

- The same Shizuku start-after-reboot friction applies; not an AndroKern bug, stated on the card.
- Shizuku could change the UserService API in a future major version; the library is pinned to 13.1.5.
- Both extra provider and the AIDL service add attack surface: the provider is permission-gated, the service only executes allow-listed argv.
