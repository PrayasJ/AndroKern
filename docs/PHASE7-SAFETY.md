# Phase 7: update safety and crash recovery

Host-only work (no device, nothing pushed or released). Everything below is proven by JVM unit tests unless it is listed under
"Needs a device".

## What is tested

All in `installer/src/test/kotlin/dev/androkern/installer/safety/` unless noted. About 75 new installer tests and 6 app tests.

**Upgrade matrix** (`UpgradeMatrixTest`, fixtures in `Fixtures.kt`, history in `docs/migrations/HISTORY.md`)
- 27 generated data directories: Phase 1 empty and after one unhealthy start, schema 0 with keys, base install (zsh/bash), a killed
  install, add-on versions 1 to 9 (without and with the package record), the GPU component.
- Each runs through the real startup path (`StartupCore`: downgrade guard, layout, crash counter, journal recovery, migrations,
  doctor) and the add-on refresh path (`syncFiles` + `repair`). Asserted: home content hash, rootfs hash, completion marker, every
  state key and its value (including unknown keys with odd characters), doctor has no FAIL, schema is current.
- Idempotence: a second start changes nothing (state and tree). The add-on's second repair runs no package manager.
- A synthetic schema 2-4 migration chain runs from every fixture, so the harness works for the first real migration.

**Kill-at-every-step** (`KillInjectionTest`)
- A process death is simulated by freezing a copy of the data directory at each point where a real death leaves a distinct state
  (migration begin / before / after-run-before-save / after-save / end; install: every stage start and finish, before, in the middle
  of and after each guest command and download; add-on install, repair, removal). Every frozen copy is resumed with fresh objects and
  must end identical to an uninterrupted run (state, file list, home hash). 60+ resumes for migrations, 25+ for the base install.
- Killing the resume itself at every point (depth 2) converges too; three deaths in a row correctly trip safe mode, and leaving it
  finishes the migration.

**Refusals** (`RefusalTest`)
- Newer state schema: startup stops with no write at all (tree hash and file listing unchanged), offers state backups and a home
  export; installer, add-on install/repair/remove refuse before any command; a corrupt state file is refused untouched.
- Low storage: base install, add-on install and repair refuse before downloading or running anything, with the sizes in the message,
  leaving no state, no rootfs, a closed journal. Repair that adds Firefox asks for room for it.
- Downloads: damaged partial file, wrong checksum (never appears under its final name), connection cut off repeatedly, a bad download
  fails the DOWNLOAD stage and the next run resumes, disk-full recognised and not retried.

**Runtime layer and crash loop** (`RuntimeAndCrashLoopTest`)
- `runtime/<ver>` staging + one rename, atomic `current` link, previous version kept, rollback, rolled-back version never offered again,
  prune keeps current + previous (never while pending), stale temp link and staging directory cleanup, dangling link reported.
- Three unhealthy starts in a row enter safe mode (no migrations, sticky across restarts, explicit leave); healthy marks reset the
  counter; a failing migration cannot keep the app down; entering safe mode rolls back a runtime that was activated but never
  confirmed healthy, and never one that was confirmed.

**Crash recovery** (`CrashRecoveryTest`, `app/.../DesktopRecoveryTest`)
- Orphan sweep (fake process table): orphan guest tree found and killed with SIGTERM then SIGKILL, live sessions of the current process
  untouched, other installations, other apps, recycled pids, pid 1, the app and its ancestors never signalled. /proc parsing with
  odd `comm` names. The pid-file wrapper really runs on the host.
- Stale files: real unix socket, FIFO, lock files, X11 sockets removed; unrelated files kept; a planted symlink removed as a link and
  never followed; a planted directory skipped.
- Restart policy: backoff 1, 2, 4 s (cap 15 s), give up after 3 crashes in 2 minutes, a minute of uptime resets; the runner restarts,
  cancels a pending restart on stop, runs recovery before the compositor socket exists and after every stop, treats exit code 0 as
  a logout; the UI state after giving up is `Failed(crashed = true)` ("The desktop stopped ... Restart it?", button "Restart the desktop").
- Terminal snapshot: round trip, damaged lines skipped, path validation (`..`, control characters), fallback to the home directory,
  host-to-guest path mapping, the shell's directory found under the tab's proot process, quoting of the restore command.

**Doctor** (`DoctorTuneTest`): stale files, orphans, storage FAIL tier, layer health (broken versus unfinished), runtime layer; `tune`:
apt lists missing or older than 14 days, Debian outside 12-13 or not Debian, missing package database, interrupted dpkg.

## Bugs found by the tests, and fixed

1. **State backup retention deleted the newest backups.** Names were sorted as text, so `schema9` outranked `schema10`. Now sorted by
   the timestamp in the name. (Failing test confirmed against the old code.)
2. **A damaged partial download failed the install.** A `.part` with the right size but wrong content (unsynced blocks after a power
   loss) failed the checksum and the user had to retry by hand; now a mismatch on a resumed file discards it and downloads once more
   from the start.
3. **`install.shell` was written twice with different values.** The SHELL stage stores `done` and finalize overwrote it with `set`, so
   every later `run()` saw the stage as unfinished and redid the shell setup, and a kill after finalize resumed into it. Finalize no
   longer writes it; `set` (what existing installs hold) still counts as done.
4. **Add-on removal could not be resumed.** The guest script deletes its pre-install snapshot as its last act; a kill before the state
   update left the add-on recorded as installed and every retry refused ("no pre-install snapshot; refusing to guess"). The script now
   leaves a completion marker first and the host skips the finished guest part.
5. **Resumed installs and repairs hit `dpkg was interrupted`.** apt refuses to work after a killed dpkg, so a resumed add-on install
   could never succeed. `aptInstall` now runs `dpkg --configure -a` first. (Asserted on the script text; the real effect needs a device.)
6. **The space check ignored bytes already on disk.** Resuming after a kill during unpacking demanded download + unpacked size again
   although the tarball was already there. Existing tarball and `.part` now count.
7. **Interrupted operations warned forever and the journal never shrank.** Nothing closed or compacted them. Startup now closes them
   (ABORT with reason), compacts the journal, reports them once and logs them.
8. **The crash-loop detector could not see crashes after startup.** `Startup.run` marked the start healthy at its own end, before any UI
   or desktop code ran, so a crash right after startup never counted. The mark is now given after the app stayed up 10 s or when the
   user leaves it (`onStop`).
9. **Stale `runtime/.current.tmp-*` links accumulated** after a death during activation; cleaned at startup.
10. **Disk-full while downloading was retried five times** with backoff; now a clear, non-retried "free some space" error.
11. **Defense in depth for downgrade:** only `Startup` checked the schema; any runner could write newer state. Runners now call
    `StateStore.requireWritable()` and the app's store (`StateStore.forApp`) refuses to save a newer schema.

## Wiring in the app (minimal)

- `Startup.kt` delegates to `installer/.../safety/StartupCore`; it adds the Android checks, an orphan sweep and delayed health mark.
- `DesktopRunner` got optional hooks (`beforeStart`, `afterStop`, `policy`); `Desktop` supplies `CrashRecovery` and a `RestartPolicy`.
  `CommandGuestDesktop` can wrap the command so the guest writes its pid to `state/run/desktop.pid`.
- `SessionRegistry` writes `state/sessions.txt` when tabs change and "Terminal" opens the saved tabs (`restoreOrOpen`).
- `MainActivity.onStop` marks the start healthy. `DesktopScreen` shows the crashed variant of the failure card.

## Terminal session restore: what it is and is not

Restored: the number of tabs, their titles, the directory each shell was in (found under the tab's proot process, mapped to the guest
path, applied with `cd` in the restored login shell, falling back to the home directory when it no longer exists). Opening the
terminal after the process was killed brings these back as NEW shells.
Not restored, and cannot be: running programs, scrollback, shell history not yet written, environment changes, jobs, ssh logins. A
PTY and its processes die with the app process. Desktop (XFCE) sessions are not restored either: the crash policy restarts a fresh one.

## Safety rules for killing processes

A process is killed only if its command line contains this installation's root directory (proot's `-r <rootfs>` and binds do), it is
not the app, an ancestor or pid <= 1, and it is not a descendant of the current process (live tabs are safe in a process that is already
running). Pid files are only a second source: a recycled pid whose command line is not ours is never signalled.

## Needs a device (not provable on the host)

- That `/proc/<pid>/cmdline` and `stat` of proot and its tracees are readable and look as modelled; that proot's `--kill-on-exit`
  plus the sweep leave no `labwc`, `Xwayland`, `pipewire` behind after `am force-stop`; that orphans of a force-stopped app really keep
  their sockets (and the sweep frees them).
- `android.os.Process.sendSignal` on those pids; `/system/bin/sh` wrapper writing the pid under proot.
- Restart under load: compositor restart with a live Android surface, the surface re-applied, audio bridge restart.
- Crash loop with a real native crash (load of a broken `libandrokern_compositor.so`): 3 starts reach safe mode, leaving it works;
  10 s health delay versus real startup time; `onStop` marking.
- `dpkg --configure -a` finishing a real killed `apt-get install`; `doctor tune` text on a real rootfs (apt lists age uses file mtimes).
- Terminal restore: cwd detection through `/proc/<pid>/cwd` of tracees, and the `su -l -c 'cd ...; exec $SHELL -l'` login path with
  zsh and p10k.
- ENOSPC on a really full volume (only the classification is unit tested).

## Risks and limits

- The tests simulate death by copying directories; they do not simulate a torn write inside a file (`AtomicFile` has its own SIGKILL
  test) or filesystem reordering after power loss.
- The orphan sweep trusts the command-line marker. The root path is unique per install, but a user who runs their own process whose
  arguments mention the app's private directory would match (only inside the app's own uid).
- Three deaths in a row during startup enter safe mode before the third attempt runs (the counter includes the current start). That is
  the existing design; safe mode is one tap to leave.
- Auto restart (3 crashes in 2 minutes) could hide a real bug from the user; every crash is logged, and giving up is visible.
- Schema 1 is the only real schema: the migration paths are tested with synthetic migrations, not with a real schema 2.
- `StateStore.forApp` guards only stores made through it; other app code builds `StateStore(layout)` for reads/writes of its own keys.
  Runners are guarded regardless (`requireWritable` uses the build's schema).
- The runtime layer API exists and is tested, but nothing in the app installs a runtime into `runtime/<ver>` yet (the GPU stack lives
  in the rootfs); auto-update (7b) is the first user.
