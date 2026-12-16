# Design gaps: home, sessions, settings, about, dialogs

Boards in `design/canvas/*.dc.html` compared with the app (`app/.../home/*`, `app/.../ui/*`). Palette and type tokens in `ui/Theme.kt`
match `design/tools/lib.py` (DARK and LIGHT) exactly, so light and dark boards need no colour work; the light boards differ from dark
only by those tokens. Logic that can run on the host is in `home/HomeModel.kt` (tests: `HomeModelTest`).

Decision: **Fixed** = done in this pass, **Skip** = not done, with the reason, **Hook** = needs a change in a file another workstream owns.

## Home

| Board | Composable | Gap | Decision |
|---|---|---|---|
| PhoneHome 03 | `HomeScreen` | Header, sessions card, Terminal card, Desktop card, Storage card all present. Desktop card says "Not installed · 1.5 GB / Set up desktop" in the board; the app's add-on card has its own copy and install flow | Skip: `setup/AddonCard.kt` belongs to the add-on workstream |
| PhoneHome 03 | `StorageCard` | Board line "Your files: 84 MB · last backup never": there is no record of the last backup | Hook: `BackupController` would need to persist the time of the last backup (state key); then show it here |
| PhoneHome 01, 02 | Welcome, permissions | Setup screens | Skip: another workstream |
| TabletHome, TabletHomeLight | `HomeScreen(wide)` | Missing the promise line ("Everything runs on this device. No account, no telemetry.") and the "Doctor: all checks passed" line | Fixed (`roomy`) |
| TabletHome | `StorageCard` | Board is "Storage layers": Runtime, Root filesystem, Your files, each with what it holds, size and "replaced on update" / "kept on update"; a note that an update replaces only the first; a "Back up now" button | Fixed (`storageLayers`, roomy only; phones keep the compact legend as in PhoneHome) |
| TabletHome | Terminal card copy | Board: "zsh with Oh My Zsh and Powerlevel10k. Tabs, split panes, hardware keyboard."; app: shell + tabs + hardware keyboard, no split panes in the app | Skip: copy is accurate for the app (split panes do not exist) |
| TabletHome | Desktop card | Board copy "XFCE with GPU acceleration. About 1.5 GB and 700 MB of memory..." | Skip: add-on card owner |
| TabletPortraitHome | `HomeShell` | Portrait tablet: bottom bar, single column. App showed the rail from 600 dp width in any orientation | Fixed (`useRail`: rail only in landscape from 600 dp; portrait tablets get the bottom bar, one column, roomy padding and the roomy home extras) |
| TabletPortraitHome, TabletHome | Navigation | Board destinations are Home, Terminal, Desktop, Backups, Settings (Terminal and Desktop separate); the app has Home, Sessions, Backups, Settings (Sessions lists terminals and the desktop together, as in PhoneSessions/TabletSessions) | Skip: the phone boards use the app's four destinations; five on tablet would split Sessions in two with no new content |
| TabletHome | `NavRail` footer | "v0.1.0 · schema 1" | Fixed (`railFooter`, data schema from `Migrations.CURRENT_SCHEMA`) |
| TabletOverview | Desktop window overview | Desktop UI | Skip: desktop workstream |
| ResponsiveLayouts | Terminal split-screen, tiled desktop, half-open fold | Terminal and desktop | Skip: terminal/desktop workstreams |
| PhoneLight, PhoneLightMore, TabletHomeLight, TabletSettingsLight | all | Light palette | Nothing to do: `AkLight` equals the boards' LIGHT dict. Appearance setting switches it |

## Sessions

| Board | Composable | Gap | Decision |
|---|---|---|---|
| PhoneSessions 02 | `SessionsTab` | Header has "+ New" at the right (app had a New button at the bottom); cards show a Running pill and the last lines of the screen ("❯ make -j8"); "Stop all sessions" at the foot; desktop card has a Running/Starting pill | Fixed (`transcriptPreview` reads the emulator transcript every 3 s) |
| TabletSessions | `SessionsTab(roomy)` | "Stop all" and "+ New session" in the header; footnote "Sessions keep running when you leave the app..." | Fixed |
| PhoneSessions 02, TabletSessions | session cards | Uptime ("zsh · 2 h 14 min") | Hook: `terminal.Tab` has no start time. Add `val startedAt = System.currentTimeMillis()` (or a restored value) and format it here |
| TabletSessions | stopped session card ("logs", Stopped, "Starts in about 2 s"), desktop card "3 windows open" | Sessions that ended are forgotten by the registry; no window count | Skip: needs registry changes and a compositor stats hook |
| PhoneSessions 01, TabletSessionStates 01 | Foreground notification | Notification text | Skip: `terminal/SessionService`, `desktop/*` owners |
| PhoneSessions 03, TabletSessionStates 02 | "Debian was stopped by Android" recovery card (Restart sessions, Keep it from happening, Dismiss) | Needs detection that the process was killed (e.g. `ApplicationExitInfo` at start, or a marker file written on a clean stop), then a card on Home | Hook: `Startup`/`MainActivity` (outside this area) must report "last run was killed"; the Home card itself is small once that flag exists |
| PhoneSessions 04, TabletSessionStates 03 | "Restored 2 tabs..." banner in the terminal | Terminal UI | Skip: terminal workstream |
| TabletSessionStates 04, PhoneHelp 04 | "Keep sessions alive" guide | Content is covered by the Keep Linux running page (notification, battery, background limit, Shizuku, adb command, "Disable child process restrictions") | Skip: `keeprunning/*` owner restyles it |
| PhoneHelp 01-03 | Powerlevel10k wizard in the terminal | Terminal output | Skip |

## Settings

| Board | Composable | Gap | Decision |
|---|---|---|---|
| PhoneSettings, TabletSettings, PhoneSettingsTheme, TabletSettingsTheme (+Light) | `SettingsTab` | Boards: Appearance first, then rows with a one-line summary (Desktop, Keep Linux running "2 to check", Report, Doctor "7 passed · 1 warning", About "Version 0.1.0 · GPL-3.0"), each opening a page. Tablet: list on the left, page on the right. The app was one long scroll of cards | Fixed: `SettingsCategory` rows with `settingsSubtitle`; phone list then page with back (system back returns to the list); roomy screens (>= 600 dp) show list and page side by side. Rows added beyond the boards, for features the boards do not cover: Files and sharing, Updates, Move to another device |
| PhoneSettingsTheme 02 | `AppearanceCard` | Copy: "Dark is the default...", per-option blurbs, "Android is set to dark right now, so the app is dark.", "Changes apply at once and only to the app. The Linux desktop keeps its own theme, and the terminal keeps its colors." | Fixed (`appearanceNote`, `appearanceBlurb`, `APPEARANCE_SCOPE`). The swatch tiles stay (richer than the board's rows) |
| PhoneSettingsTheme 01 | Desktop scale inside the list | Board shows the scale control inline under Appearance | Skip: it is the first control on the Desktop page; inline on the list would defeat the list |
| PhoneSettings 01 | Shell section ("Configure Powerlevel10k", "Re-run shell setup") | No such actions in the app; the p10k wizard was deliberately removed from setup (HANDOFF) | Skip: new feature, not a styling gap |
| PhoneSettings 01 | Desktop add-on row ("Installed · 1.5 GB", GPU acceleration, Remove desktop) | Lives on the Home Desktop card (add-on card) | Skip: add-on card owner |
| PhoneSettings 01, TabletSettings | Storage row, Updates "Notify me, check every day" | Storage is on Home; Updates card exists (`UpdatesCard`) with its own options | Skip (owner: update workstream) |
| PhoneSettings 02, TabletSettings | Backups page with previous backups list | `BackupCard` in the Backups destination | Skip: backup workstream |
| PhoneSettings 03 | `DoctorPage` | Doctor page: verdict, summary, checks list with OK/WARN/FAIL | Fixed (summary + pill above the checks; checks keep the mono report) |
| PhoneAbout 03, TabletAbout 03 | `ReportPage` | "Report a problem": made on device, secrets removed, Included / Not included, Share report; redacted preview | Fixed except the preview (needs a function returning the exact text that will be shared: `Startup.bugReport(report)` is the source; the preview should render that string) |
| PhoneSettings 03 | Doctor "Check" tag | Doctor row shows a pill when something needs a look | Fixed |

## About, licences, systems

| Board | Composable | Gap | Decision |
|---|---|---|---|
| PhoneAbout 01, TabletAbout 01 | `AboutPage` | Logo, "AndroKern", "0.1.0 · data version 1", Source code (github.com/PrayasJ/AndroKern), Open-source licences "GPL-3.0 and others", Report a problem, "No accounts, no analytics, no tracking. The only network use is downloads you start." | Fixed (source link opens the browser; Report a problem jumps to the Report page) |
| PhoneAbout 02, TabletAbout 02 | `OpenSourceLicenses` | Board: short two-column list (name, licence). App: full screen with groups, texts and source offer from `open_source_licenses.txt` | Skip: the app's list is a superset (more legally complete). Title now "Licences", row copy from the board |
| PhoneAbout 04, TabletAbout 04 | `AboutPage` | Systems: Debian installed, Ubuntu, Arch, Fedora planned | Fixed (static `systemsList`) |

## Integrations (PhoneIntegrations, TabletIntegrations)

| Board | App | Gap | Decision |
|---|---|---|---|
| 01 Audio | `audio/AudioBridge` | Output device, latency choice, test sound | Skip: the audio bridge has no output/latency settings to bind; new feature |
| 02 Clipboard | Clipboard bridge (`desktop/ClipboardBridge`) | Direction, clear after 60 s, images | Skip: the desktop workstream owns the bridge; settings would need its API |
| 03 Android files | `FilesCard` | Board: pick Android folders mounted under /mnt/android with read/write per folder. App: fixed shared folder `~/shared`, optional All files access `~/Android`, import/export via the system picker | Skip: different (shipped) model, documented in `docs/PHASE6-*`; keep |
| 04 Links and sharing | `FilesCard` | "Open links in Android" exists. "Open files with Android apps", "Receive shared files" (share target), notifications from Linux do not exist | Skip: new features |

## Dialogs (PhoneDialogs, TabletDialogs)

| Board | App | Gap | Decision |
|---|---|---|---|
| Remove desktop | add-on card | Confirmation copy and button order | Skip: `setup/AddonCard.kt` owner |
| Re-run shell setup | none | No such action | Skip (see Settings) |
| Restore over your files | `BackupCard` | Safety-backup checkbox | Skip: backup workstream |
| Erase everything | none | Type your username to confirm; deletes system, files, settings | Skip: destructive and needs a restart path through `Startup`/`MainActivity` (stop sessions, delete data root, reset state); not something to add blind. Sketch: Settings > About danger row, `AkDialog` with a text field that enables the button only when it equals `account.user` |
| Before a migration (Tablet) | update/migrate | Update workstream | Skip |
| All files access (not on boards) | `FilesCard` | Dialog uses Material `AlertDialog` with AK colours | Fine |
| Tablet dialogs "safe choice on the left" | `FilesCard` dialogs | App puts Continue (confirm) in the confirm slot, Not now as dismiss; Material places dismiss left of confirm | Matches |

## Hooks for other workstreams

- `terminal.Tab.startedAt` (uptime on session cards).
- `MainActivity`/`Startup`: a "last run was ended by Android" flag for the recovery card.
- `BackupController`: last backup time (Home storage card line).
- `Startup.bugReport(report)`: expose as a string for a Report preview.
- Removing `UpdatesCard`/`MigrateCard`/`KeepRunningCard` internal titles would avoid the duplicate heading under the phone back row (kept to not touch their files).
