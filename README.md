# Ultimate Freeze

A lightweight native Android app built with **Kotlin + Jetpack Compose + Material 3** that uses
[Shizuku](https://shizuku.rikka.app/) to stop selected apps when you leave them — without hiding
their launcher icon, disabling them, or touching a single `Activity`.

- **Package:** `io.github.ghazalyabiodun.ultimatefreeze`
- **Min SDK:** 31 (Android 12) · **Target / compile SDK:** 35
- **UI:** Compose + Material 3, indigo / icy teal / amber dark-first palette
- **No telemetry, no ads, no remote servers** (`INTERNET` is used only for the `127.0.0.1`
  loopback guard-daemon IPC socket)

## Download

Grab the single **universal APK** (works on all supported devices, Android 12+) from
[GitHub Releases](https://github.com/GhazalyAbiodun/UltimateFreeze/releases):
`UltimateFreeze-v2.0.0-universal.apk`.

### What's new in v2.0.0

- New **Memory** tab next to **Apps**: live RAM and ZRAM usage, a background-kill threshold card,
  and a running apps/services list with per-app memory, importance badges and expandable process
  and service details.
- The background-kill card shows Android's first cached-app kill line, current headroom, a
  Normal / Tight / Killing pressure badge and the OOM kill ladder, with a plain note that Ultimate
  Freeze can stop managed apps before Android does.
- Polling runs only while the Memory tab is visible. Switching tabs or leaving the app stops the
  probes and clears the snapshot.
- Apps tab UI polish: managed-app cards are tighter, with Configure on the same row as the status
  badges, clearer badge contrast, and stronger contrast for the hero status text.
- Everything from v1.1.0 is unchanged: the 3-layer stop engine, guard daemon, self-protection,
  exit detector, keyboard handling, per-app config and restore behavior.

### What's new in v1.1.0

- Fixed repeat lockdowns: saved wake components are re-disabled on every exit, Shizuku
  auto-rebinds/retries instead of dropping a kill, and pending timer/epoch state is cleaned up.
- Added self-protection, a detached privileged guard daemon with loopback IPC + on-disk JSON
  config, and live daemon/self-protection indicators on the hero card.
- Cut RAM usage: UI list/state/icons are released on leave, trim-memory and `onCleared()`, and
  icons load lazily only for visible rows.
- Apps that Android respawns through system bindings (preinstalled SMS/RCS, keyboards, providers
  or any managed package) are force-stopped again by the guard daemon's lightweight respawn
  verifier. A keyboard still runs while it is visible — that is required to type.

## What makes Ultimate Freeze different

- **Launcher-safe by design.** Most "freezer" apps disable, hide or suspend the whole package, so
  the icon disappears or tapping it fails. Ultimate Freeze never does that: it never calls
  `pm disable/hide/suspend` on a package and never disables any `Activity`. Every component is
  cross-checked against `PackageManager.GET_ACTIVITIES` in the privileged service itself and the
  request is refused (fail-closed) if a component is a declared Activity.
- **A real layered engine, not just force-stop.** On exit it runs `am force-stop`, applies four
  AppOps lockdowns + the `restricted` standby bucket, disables wake-up receivers/services where the
  platform permits it, and finishes with a second `am force-stop` seal to close any restart race.
- **Exact, auditable restore.** The exact component names disabled for each package are persisted.
  Turning an app off cancels timers, re-enables every tracked component, restores every AppOps
  permission to `allow`, and sets the standby bucket back to `active`. If Shizuku is down, the
  restore is queued durably and finishes on reconnect.
- **Zero-polling exit detection.** A tiny `AccessibilityService` listens only to
  `TYPE_WINDOW_STATE_CHANGED` (no screen content, no polling). Each managed app gets its own
  pending timer; re-entering cancels it, leaving starts it, and expiry re-checks that the app is
  still in the background. Keyboards, permission prompts and other transient system windows never
  count as leaving.
- **Survives reboot-free background life.** The privileged `UserService` runs in Shizuku daemon
  mode with a detached guard daemon, self-exempts Ultimate Freeze from battery/background
  restrictions, mirrors settings to an on-disk JSON snapshot, and keeps enforcing exits if
  Android kills the UI process.
- **Honest about Android's rules.** Android 10+ blocks component state changes from the `shell` UID
  for regular apps. Ultimate Freeze **detects this and tells you plainly** instead of pretending
  Layer 3 ran. See [Layer 3 platform note](#layer-3-platform-note).
- **Tiny, no heavy stack.** No Room, no KSP, no Hilt, no analytics. DataStore Preferences + `org.json`
  persistence, one persistent `/system/bin/sh` inside a Shizuku `UserService`, a small pure-JDK
  guard daemon with zero Compose/AndroidX UI dependencies, and a single coroutine state machine.
- **Low-RAM UI.** The installed-app list, Compose UI state and icon cache are released when the
  screen leaves the foreground, on `onTrimMemory()` and in `ViewModel.onCleared()`. Icons are
  decoded lazily only for visible `LazyColumn` rows — never preloaded for every system app.

## The 3-layer stop engine

Every managed app uses the same layered lockdown, executed by the privileged Shizuku `UserService`:

| Layer | What it does | Toggle |
| --- | --- | --- |
| **1 · Force-stop** | `am force-stop <pkg>` when the grace timer expires, plus a final force-stop seal after layers 2–3 | Always on |
| **2 · Background lockdown** | `cmd appops set <pkg> {RUN_IN_BACKGROUND, RUN_ANY_IN_BACKGROUND, WAKE_LOCK, START_FOREGROUND} ignore` and `am set-standby-bucket <pkg> restricted` | `hardLockBackground` |
| **3 · Wake components** | Disables manifest `BroadcastReceiver`s and background wake-up `Service`s with `pm disable --user 0 <pkg>/<component>`: boot / connectivity / package-replaced receivers, exported receivers, Firebase messaging services, `JobService`s and exported services. Interactive binding services (keyboards, accessibility tools, notification listeners, quick-settings tiles, VPN, wallpaper, autofill, media browsers…) stay enabled. | `disableWakeComponents` |

### Layer 3 platform note

Android's `PackageManagerService` only lets the `shell` UID change component state for packages
marked `testOnly`; for regular apps it throws
`SecurityException: Shell cannot change component state …`. That is an Android platform rule, not
an Ultimate Freeze bug.

| How Shizuku is running | Target app | Layer 1 | Layer 2 | Layer 3 |
| --- | --- | --- | --- | --- |
| Non-root (ADB / wireless debugging shell) | Regular app | ✅ | ✅ | ❌ Android blocks it — app shows a clear warning and keeps layers 1–2 active |
| Non-root (shell) | `testOnly` app (e.g. test fixtures) | ✅ | ✅ | ✅ |
| Root | Any app | ✅ | ✅ | ✅ |

The component layer is **on by default** as requested. When it cannot run, failure is explicit:
the warning message is shown, the disabled-component set stays empty, and the UI never claims a
component was disabled.

**Hard safety rule:** Ultimate Freeze never disables an `Activity` and never
`pm disable/hide/suspend`s an entire package. Every component passed to the privileged shell is
validated as a fully-qualified `pkg/pkg.Class` belonging to that package, and the `UserService`
cross-checks it against `PackageManager.GET_ACTIVITIES` and refuses anything that is a declared
Activity. `Ultimate Freeze`, `moe.shizuku.privileged.api` (Shizuku) and `android` are protected
and can never be managed.

## How to use

1. **Install Shizuku** (from the Play Store / GitHub) and start it via wireless debugging
   (non-root) or root. For Layer 3 on regular apps, start Shizuku in **root mode**.
2. **Install Ultimate Freeze** (build from source below, or install a release APK).
3. **Grant Shizuku permission.** Open Ultimate Freeze and tap **Grant permission** on the hero
   card, then allow access in Shizuku's prompt. The card changes to **Permission Granted** with
   `READY` when the privileged `UserService` is connected.
4. **Turn on the exit detector.** Tap **Enable exit detector** → enable *Ultimate Freeze exit
   detector* in Android Accessibility settings → return to the app. The card must show **Active**.
5. **Pick apps.** Use the search box or the **All / User / System / Core / Managed** chips, then
   flip an app's switch on. System apps show a warning badge and ask for confirmation; critical
   apps (SystemUI, the active launcher) require an explicit critical confirmation; protected apps
   have a disabled switch with an explanation.
6. **Tune per app (optional).** Tap **Configure** on a managed app:
   - **Grace period:** Instant (0 s, with a 500 ms debounce), 10 s, 30 s, 1 m, 2 m, 5 m, or
     **Custom** seconds (0–86,400).
   - **Layer 2 / Layer 3 toggles.**
   - **Re-enable while app is open:** `Permanent` keeps components disabled until you turn the app
     off; `Open-window` re-enables tracked components while the app is open and disables them
     again on exit.
   - **Disabled components:** exact list of components currently disabled for that app.
   - **Stop & lock now** and **Turn off & restore**.
7. **Use your apps normally.** Leave a managed app; when the grace timer expires, the layers run
   and the app is force-stopped. Swipe it back open and the timer is cancelled/reset.
8. **Restore any app:** flip its switch off, or use **Turn off & restore** in its sheet. AppOps go
   back to `allow`, the standby bucket to `active`, and every tracked component is re-enabled.

### Check the state yourself (optional)

With Shizuku / ADB shell access:

```bash
# Layer 2
adb shell cmd appops get <pkg> RUN_IN_BACKGROUND
adb shell cmd appops get <pkg> WAKE_LOCK
adb shell am get-standby-bucket <pkg>          # 45 = restricted, 10 = active

# Layer 3 (root-mode Shizuku or testOnly targets)
adb shell dumpsys package <pkg> | grep -A12 disabledComponents
adb shell dumpsys package <pkg> | grep -E "stopped=|enabled="
```

## Features

### Per-app configuration

Persisted in DataStore Preferences:

```kotlin
data class ManagedAppConfig(
    val packageName: String,
    val enabled: Boolean = false,
    val gracePeriodSeconds: Int = 0,
    val hardLockBackground: Boolean = true,
    val disableWakeComponents: Boolean = true,
    val keepComponentsDisabledWhileClosedOnly: Boolean = false,
    val disabledComponents: Set<String> = emptySet(),
    val wakeComponents: Set<String> = emptySet()
)
```

`wakeComponents` remembers every discovered wake receiver/service independently of
`disabledComponents`, so open-window mode can re-enable components while the app is on screen and
the coordinator can still re-disable the same saved set on **every** exit.

- **Grace periods:** Instant (0 s), 10 s, 30 s, 1 m, 2 m, 5 m, and a Custom seconds dialog
  (0–86,400 s). A 500 ms minimum debounce is always enforced.
- **Component mode:**
  - `keepComponentsDisabledWhileClosedOnly = false` → **Permanent**.
  - `keepComponentsDisabledWhileClosedOnly = true` → **Re-enable while open**.
- **Exact restore:** every disabled component name is stored per package; turning an app off
  cancels pending timers, re-enables each tracked component with `pm enable --user 0`, restores
  AppOps to `allow`, and sets the standby bucket to `active`. Partial failures stay in the pending
  restore queue and are retried on reconnect.
- **Every exit is re-applied:** saved wake components + a fresh manifest scan are submitted on
  each exit (including launcher/Recents transitions), even if the component layer was re-enabled
  while the app was open. Completed or cancelled timer jobs and their epochs are always cleaned up.
- **Shizuku auto-reconnect:** binder death, `onServiceDisconnected`, failed bindings and failed
  calls automatically unbind, rebind and retry the privileged call so a lockdown is not dropped
  after the UserService process restarts.
- **Grace-only edits** don't disturb the current lockdown; layer/mode edits are reconciled
  immediately unless the managed app is on screen (it is never force-stopped by a settings edit).

### Exit detection

An `AccessibilityService` listening **only** to `TYPE_WINDOW_STATE_CHANGED`:

- No polling, no screen content access (`canRetrieveWindowContent="false"`).
- A pending timer per managed app. Entering a managed app cancels its timer immediately; leaving
  starts it. At expiry the app is re-checked and never killed if it is foreground again.
- Ignores transient system windows (`com.android.systemui`, permission controllers, package
  installer, `android`, intent resolver) and enabled IME packages so a keyboard or dialog never
  counts as "leaving".
- Last real foreground package is persisted in SharedPreferences to survive process restarts.

### Full app list

- `QUERY_ALL_PACKAGES` so all user, system and core apps are listed.
- Filter chips: **All**, **User**, **System / Core**, **Managed**.
- Live search by app label and package name.
- Warning badges and confirmation dialogs:
  - **Critical** apps (`com.android.systemui`, the active launcher, etc.) require an explicit
    critical-system confirmation.
  - Other **System** apps require a system-app warning confirmation.
  - **Protected** apps (Ultimate Freeze, Shizuku, `android`) have a disabled switch and a
    "why protected" explanation dialog.

### Shizuku status

A live hero card at the top shows **Not Running**, **Running** or **Permission Granted** and a
contextual action button:

- Not Running → open Shizuku (or its setup guide if not installed)
- Running → request permission
- Permission Granted → privileged service status (`READY` / `CONNECTING` / `WAITING`) with a
  Refresh / Reconnect action

The privileged `UserService` keeps one persistent `/system/bin/sh` session and parses each
command with a marker + exit-code protocol, so the 3-layer lockdown does not fork a new shell per
action. A watchdog restarts the shell if a command times out.

### Self-protection & detached guard daemon

When Shizuku connects, Ultimate Freeze automatically runs these privileged commands for its own
package only:

```text
dumpsys deviceidle whitelist +io.github.ghazalyabiodun.ultimatefreeze
am set-standby-bucket io.github.ghazalyabiodun.ultimatefreeze active
cmd appops set io.github.ghazalyabiodun.ultimatefreeze RUN_IN_BACKGROUND allow
cmd appops set io.github.ghazalyabiodun.ultimatefreeze RUN_ANY_IN_BACKGROUND allow
```

The Shizuku `UserService` is bound with `.daemon(true)` and starts `PrivilegedDaemon` inside the
privileged `:freeze` process (pure JDK/`org.json` Kotlin, no Compose/Room/AndroidX UI classes):

- **Loopback IPC:** authenticated TCP server on `127.0.0.1` with a random port + one-time token,
  exposed through `daemonInfo()` on the AIDL binder. The app's `DaemonIpcClient` maintains one
  socket and pushes reactive DataStore snapshots (managed list, grace, layer toggles, disabled +
  wake components, pending restores) on every change — no polling. Foreground transitions are
  mirrored over the same socket.
- **Disk snapshot:** every sync is written atomically to
  `/data/local/tmp/ultimate_freeze_daemon.json`. The daemon reads that JSON file directly at
  startup and reloads it if it changes on disk.
- **Failover:** while the app IPC socket is connected, the accessibility service + coordinator
  handle event-driven exits with zero polling. Only when the app process is killed and the socket
  closes does the detached daemon start a low-frequency (1.5 s) failover watcher using the on-disk
  config, enforcing the same 3-layer stop engine until reboot or Shizuku stops.
- **UI indicator:** the hero card shows `Guard daemon: alive & connected · PID …` (or
  reconnect/starting/offline) and `Self-protection: active / pending / off`.

### Memory & processes tab

The segmented switcher at the top toggles between **Apps** and **Memory**. The Memory tab pulls one
read-only report through `systemSnapshot()` on the existing Shizuku `UserService`, using its own
short-lived shell so the probes never queue in front of a lockdown command:

- **RAM:** `/proc/meminfo` total and available memory, used percentage, and idle free RAM. Usage
  turns amber at 85% or higher.
- **ZRAM:** swap used/total, physical RAM used by compressed pages, free swap and compression
  ratio. Devices without ZRAM swap get a short explanation instead.
- **Background kills:** reads the OOM levels table from `dumpsys activity oom` and marks the first
  cached-app kill line (`CACHED_APP_MAX_ADJ`), then compares it with Android's available memory on
  a total-RAM bar. Shows headroom, a Normal / Tight / Killing badge, five representative steps of
  the kill ladder, and the `ActivityManager` low-memory threshold. This is Android's estimate;
  leaving a managed app lets Ultimate Freeze stop it earlier.
- **Running apps & services:** per-app PSS and swap totals sorted largest first, importance
  badges, foreground-service badges, process/service counts, and filter chips for **All**,
  **With services** and **Cached**. Tapping a card expands its processes (PID, PSS, swap, OOM adj,
  state) and up to 8 service names. Native system processes are summarized as one aggregate row.
- **Refresh & lifecycle:** a snapshot starts as soon as the tab resumes and refreshes about every
  4 seconds from the start of each load, with a manual refresh button. Leaving the tab, backgrounding
  the app or closing the UI cancels the loop and clears the snapshot. Errors keep the last good
  snapshot on screen with an inline retry banner; a cold failure shows a Retry card that keeps
  retrying while the tab is open.

## Building

Requirements: JDK 17+ and the Android SDK with platform 35 and build-tools 35.0.0. Gradle wrapper
8.9 is included.

```bash
./gradlew testDebugUnitTest assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

For a release APK (R8 minified, resources shrunk):

```bash
./gradlew testDebugUnitTest assembleRelease
```

The unsigned release APK is written to `app/build/outputs/apk/release/app-release-unsigned.apk`.
Sign it with `apksigner` and verify it before installing.

Install on a connected device with:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Project structure

```
app/src/main/
├── AndroidManifest.xml                  # QUERY_ALL_PACKAGES, ShizukuProvider, accessibility service
├── aidl/.../IUltimateFreezeService.aidl # UserService binder contract (JSON results)
├── java/.../
│   ├── UltimateFreezeApp.kt             # Application-scoped graph (repo, Shizuku, coordinator, stats)
│   ├── data/
│   │   ├── ManagedAppConfig.kt          # Data model + JSON codec
│   │   ├── ManagedAppRepository.kt      # DataStore persistence + pending restores
│   │   └── InstalledAppLoader.kt        # Full installed-app loader + protection flags
│   ├── shizuku/
│   │   ├── ShizukuManager.kt            # Binder listeners, auto-rebind/retry, daemon(true) binding
│   │   ├── UltimateFreezeUserService.kt # Privileged 3-layer executor, shell, self-protection
│   │   └── PrivilegedCommandPolicy.kt   # Validation + shell quoting rules
│   ├── daemon/
│   │   ├── DaemonProtocol.kt            # Shared JSON IPC/download snapshot protocol
│   │   ├── PrivilegedDaemon.kt          # Detached loopback IPC server + disk snapshot + failover
│   │   └── DaemonIpcClient.kt           # App-side reactive config sync + self-protection trigger
│   ├── engine/
│   │   ├── WakeComponentPolicy.kt       # Which receivers/services are wake channels
│   │   ├── WakeComponentScanner.kt      # PackageManager scanner (never Activities)
│   │   ├── LockdownEngine.kt            # Config → UserService calls
│   │   └── LockdownCoordinator.kt       # Foreground tracking, timers, reconciliation, statuses
│   ├── service/
│   │   └── AppExitAccessibilityService.kt
│   ├── system/
│   │   ├── SystemStats.kt               # Snapshot model + pure Kotlin parser for OOM, meminfo, services
│   │   └── SystemStatsLoader.kt         # Shizuku snapshot fetch + ActivityManager memory info
│   ├── util/                            # Formats, filters, accessibility status helper
│   └── ui/                              # MainActivity, ViewModel, MainScreen, MemoryScreen, config sheet, theme
│       └── AppIconCache.kt              # Bounded icon cache (visible rows only, cleared on leave)
└── res/                                 # Strings, accessibility config, adaptive snowflake icon
```

Unit tests (`app/src/test`) cover the JSON codec (including saved wake components), grace/format
helpers, app filtering, safe command/component validation, wake-component policy
(receivers + services), the daemon JSON protocol and loopback IPC/disk persistence, plus the
system stats parser (compact meminfo PSS pass, restarting-service dedupe, cached detection, kill
threshold/ladder/pressure, and ZRAM-less devices).

## Verified on-device

Tested on an Android 15 (API 35) device with Shizuku running as the `shell` UID and a disposable
test fixture package (`testOnly` so Layer 3 is permitted):

- Hero card shows **Permission Granted / READY**; exit detector shows **Active** when enabled.
- **Layers 1–2:** force-stop ran, all four AppOps were set to `ignore`, standby bucket became `45`
  (restricted), and the process was gone after leaving the app with Instant grace.
- **Exit detection:** launching the fixture made it foreground (`stopped=false`, process alive);
  switching to another app triggered lockdown after the 500 ms debounce (`stopped=true`, process
  gone) without any polling.
- **Layer 3:** exactly the 6 wake receivers/services were disabled; `MainActivity`,
  `PrivateReceiver` and `PrivateService` stayed enabled.
- **Restore:** turning the fixture off re-enabled all 6 components, reset AppOps to `allow`,
  restored the standby bucket to `10` (active), and cleared persisted state.
- **Platform limit:** for a regular non-test app under the non-root shell, Layers 1–2 applied and
  Layer 3 failed with the explicit Android `Shell cannot change component state` warning, leaving
  the disabled-component set empty.

## Limitations & notes

- **Memory tab figures are live estimates.** Kill lines and the OOM ladder come from the device's
  own OOM level table; OEM memory managers, ZRAM settings and swap layouts vary. Android may still
  kill processes in a different order, and managed apps can be stopped earlier by Ultimate Freeze.
  The Memory tab needs Shizuku permission to read system stats, and polling pauses whenever the
  tab is not visible.
- **Layer 3 on non-root Shizuku:** see [Layer 3 platform note](#layer-3-platform-note). Use
  root-mode Shizuku if you need wake-component disabling for regular apps.
- **Apps and keyboards can be respawned by Android.** Preinstalled apps (default
  SMS/RCS/messages, IMEs, providers) and any app with system-bound services can be restarted by
  system bindings even after `am force-stop`; non-root Layer 3 cannot disable their components.
  Layers 1–2 still apply, and the guard daemon re-stops any running enabled managed app every 5 s
  unless it is the visible app or inside its grace period. An enabled keyboard must run while it
  is on screen; it is stopped again once hidden.
- **Device runtime depends on Shizuku and the accessibility service.** Without Shizuku, enabled
  apps stay **Pending Shizuku** and restores stay **Restore queued** until it reconnects. The
  detached daemon and its config file live until reboot / Shizuku stop; Android may still kill
  Shizuku or revoke Shizuku permission at any time.
- **Detached failover is best-effort.** While the app process is alive, exits are event-driven via
  the accessibility service. If Android kills the app process, the daemon falls back to a 1.5 s
  foreground check using `dumpsys activity` and the last synced JSON snapshot; transitions during
  the tiny gap before the socket closes may be handled at the next check.
- **OEM battery managers** may stop Ultimate Freeze or its accessibility service. Reopening the app
  rebinds the service and reconciles pending restores and enabled apps. If an OEM force-stops
  Ultimate Freeze, Android may remove its accessibility service from enabled services — re-enable
  it in Accessibility settings.
- Disabling background components can stop notifications, sync or alarms for the managed app until
  it is turned off — that is the point of Layer 3. Layer 2 restores AppOps to `allow` and the
  bucket to `active` rather than an app-specific prior value.
- Managed system apps can break core phone features. SystemUI and launchers are allowed only after
  an explicit critical confirmation; Ultimate Freeze, Shizuku and `android` are never manageable.
