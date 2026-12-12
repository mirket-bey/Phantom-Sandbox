# Phantom-Sandbox — Project Notes for Claude Code

This file is read automatically by Claude Code at the start of every session in
this repo. It summarizes decisions and state built up over a long planning
session elsewhere, so a new session doesn't start from zero.

## What this project is

An Android app sandbox/virtualization + privacy-spoofing app for **non-rooted**
devices. Forked from `ALEX5402/NewBlackbox` (Apache-2.0) and moved to this
private repo: `github.com/mirket-bey/Phantom-Sandbox`. Remote `upstream` still
points at the original repo for pulling fixes; the old public fork was renamed
`Phantom-Sandbox-old` and is pending deletion once everything here is confirmed
copied over.

Architecture is **user-space virtualization with in-process native hooking**
(not root/Zygisk/Xposed) — the host app virtualizes other APKs inside itself,
so all their syscalls and Binder traffic pass through this app's own process
first, which is what makes spoofing possible without root.

Core engine is Java/C++ (module `Bcore`), original BlackBox code. UI is
module `app`. 2026-11-21, user's standing decision: **the UI moves to Jetpack
Compose + Material 3** ("dynamic, stylish" — dynamic = Material You), screens
migrating one at a time; until a screen is converted it runs on the
**Material 3 XML theme** (done app-wide the same day, so both UI layers look
alike). Compose toolchain (bumped 2026-11-21 to the **M3 Expressive** line, user's
explicit call): `compose-bom:2026.11.01` = material3 **1.5.0** + compose
1.13.0, Kotlin 2.2.10 + `org.jetbrains.kotlin.plugin.compose`. The bump dragged
the whole SDK chain: `minSdk 21 → 24` (material3-ripple 1.5 is minSdk 24;
Android ≤6 dropped by user decision — "android 5'i salla"),
`compileSdk 35 → 37.1` (AGP 9 sets a MINOR SDK via `compileSdk 37` +
`compileSdkMinor 1`, and the platform must be installed as
`platforms;android-37.1`; the bare `compileSdkVersion = "37.1"` string does NOT
work). compileSdk is compile-time only — **targetSdk stays 28** (the W^X
grandfather that makes virtual-app exec work). One engine fix came with the
newer stubs: `Context.FINGERPRINT_SERVICE` no longer exists in the android-37
stubs — `IFingerprintManagerProxy` now uses the raw `"fingerprint"` service-name
string. `PhantomTheme` renders through **`MaterialExpressiveTheme`** (public in
material3 1.5.0; it was `internal` in 1.4.0) with our own colorScheme passed
through — expressive shape scale (incl. the morphing `largeIncreased` pair the
FAB now uses) + spring-based `MotionScheme`; colors stay the user's dynamic/
palette choice either way. `App.onCreate` calls
`DynamicColors.applyToActivitiesIfAvailable` so the XML screens get the same
wallpaper palette. Hard gotcha learned: activity-compose bumps androidx.activity
to 1.10, whose `onNewIntent(Intent)` is NON-nullable — WelcomeActivity was
patched accordingly. First Compose screen: `TunnelActivity`; then the HOME
SCREEN was Composed too (`MainActivity` rewrite 2026-11-21): `HorizontalPager`
of per-profile `LazyVerticalGrid`s (tap=launch, long-press=M3
`ModalBottomSheet` stop/clear/shortcut/remove with `AlertDialog` confirms,
animated page dots, remark via `AlertDialog`, overflow menu identical), data
straight through `AppsRepository` (the old AppsViewModel was a thin wrapper —
deleted along with AppsFragment/AppsAdapter/AppsTouchCallBack/ViewPagerAdapter).
`TopAppBar` uses primary-container colors to match the XML toolbars/status bar.

**Theme + appearance system (2026-11-21, same day):** the light-only assumption
is gone. `ThemePrefs` (`ui/theme/`) persists three choices — night mode
(follow system / light / dark), wallpaper-vs-static colors, base palette — and
exposes each as Compose snapshot state, so `PhantomTheme` recomposes the whole
app the instant a choice changes; `AppCompatDelegate.setDefaultNightMode`
carries the same decision to the still-XML screens (which is why their
`values-night/` counterparts now exist: `values-night/themes.xml` uses
`Theme.Material3.Dark.NoActionBar` and `values-night/colors.xml` mirrors
`ThemePrefs`' graphite DARK scheme). **2026-11-22 palette overhaul (user picked
a reference app's color system):** the hand-tuned five-table catalog is GONE —
`ui/theme/Schemes.kt` now GENERATES every scheme from one seed color
(`seedColorScheme`: lerp roles toward black/white; dark bases are near-black
#0E0E11/#16161A so dark mode never glows) and post-passes `contrastScheme`
(card tone filtered from primary + guaranteed WCAG ratios) over BOTH the seed
and the wallpaper schemes. Catalog = seeds only (Violet #6750A4, Emerald
#006C4C, Rose #984061, Amber #7A5900, Ocean #00639B; picker order);
`SchemePalette(nameRes, seed)` computes light/dark lazily. The XML graphite
mirror note is obsolete: no app screens are XML anymore. **Virtual-app launch
splash color bridge:** Bcore can't see Compose, so `MainActivity` pushes
`MaterialTheme.colorScheme` background/onBackground into
`top.niunaijun.blackbox.app.LauncherStyle` (statics; same process — the splash
activity has no `android:process`) on every scheme change; LauncherActivity
paints window + status bar + inflated root + name ink with it (the root view's
own `?android:attr/colorBackground` must be overridden AFTER setContentView —
setting the content view's color alone is invisible). Device-verified: splash
background #111016 / ink #E6E6EA match the live scheme. LATER SAME DAY the
splash itself went **dormant** (see launch-screen note below) — the bridge
stays wired in case `isEnableLauncherActivity()` is ever re-enabled.
**Launch screen = the steps overlay only (2026-11-22, user decision):**
`BlackBoxLoader`'s ClientConfiguration now returns `isEnableLauncherActivity()
= false`, so `BlackBoxCore.startActivity` goes straight to the engine — the
icon+name splash and the steps overlay used to stack (splash on top, hiding
the log). `PhantomLoadingOverlay` gained a `title` param (the app being
started names itself) and Main's overlay now lives from tap until the launched
app actually covers the home screen (`ON_STOP` clears it; `onLoadingEnd(failed)`
drops it instantly on a failed launch; 60 s safety timeout — the old 1.5 s
auto-hide is gone). **Running-app UI:** green dot on grid cells (`AppCell
running: Boolean`, fixed `#43A047` — deliberately not a palette role) driven by
`isVirtualAppRunning()` = `BActivityManager.getRunningAppProcesses(pkg, userId)`
non-empty (engine process records exist only for virtual apps, so a live
record == running; recomputed with every grid reload); overflow-menu **"Running
apps"** sheet (`RunningAppsSheet`) lists every live virtual app across profiles
("label / User N" rows, per-row stop via `stopPackage`, "Stop all", remark-aware
profile labels). Device-verified all three: overlay-wait-then-app-open, dot
appears on return + vanishes after stop, sheet stop-all empties + toasts.
**Same-evening follow-ups (2026-11-22, device-verified):** (a) *VPN-icon
lifecycle:* `heartbeatTick`'s reverse-orphan cleanup moved BEFORE the
`engaged` early-return (after a `:black` restart every map is empty — the old
`if (!engaged) return` skipped it and the previous instance's orphaned
guard/tor kept the VPN icon up forever); `startHeartbeat()` is now also called
from `BProcessManagerService.systemReady` (boot, not first launch);
LeakGuardService is `START_NOT_STICKY` on every path (STICKY + killProcess =
AMS relaunches a zombie `:leak_guard` — observed as a fresh pid at stop time);
`Liveness.virtualAppsRunning` ignores cmdlines without a "." — run-as-spawned
`logcat`/`sh` share our uid and one fooled it into "an app is alive, stay
armed" (that was the stuck-icon report). (b) *Tonal-card pass (user ask —
"text disappears into the background"):* shared `Modifier.tonalCard()` uses
**surfaceVariant**, the generated schemes' contrast-guaranteed card tone
(surfaceContainer is untouched M3 baseline) — applied to grid label pills,
picker/fake-list rows, SettingRow/SwitchRow, tunnel/appearance rows; both
bottom sheets get `containerColor = surfaceVariant` + `contentWindowInsets =
0`, and `SheetAction` became a full-width clickable Row (TextButton's enforced
48dp box made menus look like floating labels and hard to hit). (c) *The
settings ring is GONE:* ProfileSettingsActivity = system-defaults screen only
(profile middle-ring + "copy to defaults" deleted; remark edit moved to a
title-tap dialog in MainActivity); strings `profile_settings`/
`copy_to_defaults`/`profile_tunnel_desc`/`fake_location_for_app` deleted.
(d) *Default fake location (engine + UI):* DEFAULT_MODE fallback is now
profile-picked default spot → profile region → system default (userId -1) →
real; stored in the location config's existing (userId, pkg=`"__default__"`)
slot — no serialization change, two new AIDL methods (`setDefaultLocation`/
`getDefaultLocation`). Default settings screen: map picker +
"Follow the profile region instead" reset. Long-press menu: **"App fake
location"** opens the map directly (sets OWN_MODE, resolves the profile
region like the fake-location screen does) and **"Use real location"** appears
only while the app's pattern is on; the old pattern-toggle dialog is deleted.
(e) *Green-dot freshness:* stopping schedules refresh re-checks at +1.2 s and
+4.2 s (`refreshSoon`) — the engine process record dies slightly AFTER
stopPackage returns, so the immediate re-query kept the dot up until a pager
re-render (user-visible staleness). Test-harness note: an "app doesn't open
anymore" scare at 19:59 was **MIUI OneKeyClean** killing the app (`am_kill
... OneKeyClean` in the events buffer) — check that first when the app
"randomly" vanishes.
**2026-11-26 session (device-verified):** (a) *Menu slim-down (user ask):* the
home 3-dot is only **Setting / Running apps / Open Source** now; everything
global moved into Settings under a "Sandbox" header — **User defaults** (the
old defaults screen, retitled — sits FIRST under Appearance; now also holds
the proxy-URL field for CUSTOM_PROXY — validated with
`TunnelConfig.proxyUrlError` on save — and a "Fake Location" row opening the
per-app list on User 0) and **Logs** (bottom of the screen, under its own
"Diagnostics" header; the console text reads from a rounded tonal card, and
its copy action uses a hand-vectored clipboard glyph since ContentCopy is
icons-extended-only).
`TunnelActivity` is orphaned (no entry; per-profile tunnel.json still honored
by the engine). The dead upstream "Send Logs" settings row is GONE (its
`BlackBoxCore.sendLogs` needs a Telegram chatId we never set — no-op that
wedged the row on "Sending…"). (b) *Logs console* (`view/log/LogActivity`):
`logcat -d -v year` drained incrementally (timestamp cursor in prefs) into
`files/phantom-logs/captured.log`, capped 1 MB, shown in a 300 KB monospace
tail — copy/refresh/clear actions, auto-follow only while already at the
bottom. Every app uid's logs are visible (Android 7+ own-uid rule; all our
processes share the host uid); MIUI buffer-swallow still outruns it.
(c) *Map picker Google-style redesign:* `FollowMyLocationOverlay` is now
drop-a-pin — fixed centre pin (vector `ic_phantom_pin`, tip = selection),
`setMapListener` re-reads `boundingBox.center` on every pan/zoom, floating
region+coordinates card (`CountryCatalog.forPoint` label, **Locale.US**
formatting) with one "Set location here" button; tap-to-toast flow deleted.
Coordinate readouts switched to `Locale.US` everywhere (Turkish locale was
printing comma decimals). (d) Dead sweep: four orphan `res/menu/*.xml` +
14 zero-reference strings deleted from all three locale flavors; the grid
label pill moved to **surfaceVariant** to match `tonalCard`.
**2026-12-07: pre-release hardening pass** (device-verified): (a) *card-spacing
law* — no tonal card may touch another anywhere (PhantomScaffold lists 2dp->8dp,
the selectableGroup Columns had ZERO gap since the parent's spacedBy does not
cross into them, list rows 3->4dp); (b) *notification rebrand*: DaemonService's
channel/title finally says Phantom Sandbox (new channel ID + deleteNotification-
Channel of the legacy one — Android caches channel names at creation), plus the
two other BlackBox notification titles and zh strings; (c) *first-run battery
gate* in MainActivity: while `isIgnoringBatteryOptimizations` is false and the
user hasn't declined, a spec-shaped dialog (m3-expressive skill installed at
~/.claude/skills: icon => center-aligned dialog, max TWO actions — the MIUI
autostart pointer moved to body text, stacked confirm-above-dismiss) opens the
system grant dialog; (d) *battery watchdog* in TunnelManager.heartbeatTick:
tunnels engaged + exemption revoked => persistent "Battery optimization is on"
notification (tap re-opens the grant screen), auto-cancelled on the next 5s tick
once restored — MIUI can silently unfriend the tunnel otherwise; (e) *ModeCard
unification*: TunnelActivity and ProfileSettings had diverged private copies of
the radio card (one used a padding(top=10) fudge that made titles look like they
slid down) — both now call the shared ui/ModeCard (radio+label center-aligned,
spec input.md). Tor exit picker end-to-end verified on device: live Onionoo
survey cached, search, top-3 chips, "nearest" quick-fill, Apply->Save writes
`torExitCountries`, torrc gets `ExitNodes {de},{se}`/`StrictNodes 1` and tor
really circuits DE/SE exits. GOTCHA: on MIUI ACTION_REQUEST_IGNORE_BATTERY_-
OPTIMIZATIONS can open a CHOOSER ("Pil ayrıntıları") whose "Kısıtlama yok" does
NOT populate the doze whitelist — trust `dumpsys deviceidle whitelist`, not the
MIUI screen. Device etiquette: ask before taking the screen; verify
mCurrentFocus before tapping chains.
**2026-11-27: per-profile Tor exit-country picker** (build-verified,
device pass pending): `TunnelConfig` gained `torExitCountries` ("de,nl,us" /
`@region` sentinel / "" = global pool; old tunnel.json files default to the
field-verified `DEFAULT_TOR_EXIT` nl,de,us so upgrading changes nothing) —
`TunnelManager.exitCountryFor` resolves `@region` and passes the list via the
already-existing EXTRA_EXIT_COUNTRY; **PhantomTorService finally honors that
extra** (normalizeExitList -> torrc `{cc}` + StrictNodes; the hardcoded
constant is gone, it's only the no-intent fallback). The choice UI
(`view/tunnel/`): `TorExitRepository` pulls the LIVE exit survey from the Tor
Project's own Onionoo (6h cache; no shipped guess-lists per project rule) ->
searchable checkbox list, top-3 by relay count as recommended chips, plus a
"Nearest to my map location" quick-fill that resolves to explicit codes via
`CountryCentroids.kt` (generated 2026-11-27 from Natural Earth 110m LABEL
points — public-domain geography, sourced in the file header). Reached from
User defaults (when TOR chosen) and from the app long-press menu's new
"Network Tunnel" entry (`TunnelActivity` un-orphaned, gained the same exit
row; anchors on the profile's region capital). Gotchas hit: XML apostrophes
need `\'`; Kotlin `const` string concat needs the `+` LINE-FINAL (line-initial
breaks parsing); Onionoo `fields=` has no `location` selector.
Same day: **host boot is
quiet** — `WelcomeActivity` no longer shows the loader overlay (user decision:
the loader belongs to VIRTUAL-app launches; it stays in MainActivity's
launch-steps overlay and the GMS screen), it renders a plain scheme-colored
panel instead; `theme_restart_hint` and the `welcome_step_*` strings deleted
with their last users. DynamicColors is still only registered at process start
when the preference says so (affects the XML splash fallback pre-push only);
Compose reacts live. Two new
screens: `view/appearance/AppearanceActivity` (reached from Settings →
Appearance, the first preference) and `LoaderCatalogActivity`. `Loaders`
(`ui/anim/`) replaces every `CircularProgressIndicator`: six Canvas loaders
(ribbon wave, morphing blob, comet ring, chasing squares, sliding dashes,
breathing bars) driven by a single 0..1 phase, picked via `LoaderCatalog`
prefs + catalog screen (live previews, adaptive 150dp grid). `PhantomLoadingOverlay`
also lists the steps the launch is actually running (`launchStepsFor` reads
`tunnel.json`/`spoof.json` — real profile config, deliberately no fake
per-line progress) and stays 1.5s past completion so it's readable. Verified
on the phone: palette switch live on Compose, dark mode across Compose+XML,
catalog previews, loader selection. The Compose toolchain was then bumped to
the M3 Expressive line (material3 1.5.0, BOM 2026.11.01) — see the toolchain
note above for the SDK/minSdk cost that decision carried.
**Known dropped behavior: drag-to-reorder of grid icons** (TODO: stable
foundation reorderable API; saved order in prefs still respected). **2026-11-22:
the last XML screens are now Compose too** — `ListActivity` (app picker: search
top-bar swap, LazyColumn, `AppIcon` via `icon.toBitmap().asImageBitmap()`),
`FakeManagerActivity` (same picker pattern + long-press = disable-location
`AlertDialog`; the map `FollowMyLocationOverlay` became a `ComponentActivity`
hosting osmdroid `MapView` in `AndroidView` with lifecycle-aware onPause/onResume),
`GmsManagerActivity` and `SettingActivity` (was PreferenceFragmentCompat — now a
plain Compose list on the shared chrome; `R.xml.setting` deleted). All reuse a
new `ui/CommonUi.kt`: `PhantomScaffold` (tonal TopAppBar + status-bar fuse,
optional built-in scroll column), `SectionHeader`, `SettingRow`, `SwitchRow`,
`AppIcon`, and `ObserveLiveData` (LiveData→Compose bridge via DisposableEffect).
GMS screen had a real bug fixed: it never called `viewModel.getInstalledUser()`
(list stayed empty) — added `LaunchedEffect(Unit)`. Housekeeping in the same
pass: dead XML fully deleted — 16 orphan layouts (everything except
`view_float_rocker`), `view/base/BaseActivity.kt` + `LoadingActivity.kt`, the
four adapters + `SettingFragment`. (2026-11-26 follow-up: the four
`res/menu/*.xml` went too — nothing inflates `R.menu.*` since the overflow
became a Compose `DropdownMenu` — plus 14 zero-reference strings
(`xp_setting`, `module_setting`, `hider`, …) from all three locale flavors;
and the grid label pill switched to **surfaceVariant** to match `tonalCard`'s
contrast-guaranteed card tone.) Remaining afollestad MaterialDialogs: the
storage-permission gate and the remark/shortcut dialogs on main.
Device status of this migration: compiles + packages clean (assembleDebug
green), NOT yet re-verified on the phone.
Home-screen step's device status: FULLY VERIFIED on the phone 2026-11-21 —
long-press → bottom sheet → Stop confirm → toast, tap-launch (GPSTest reached
foreground), pager swipe both ways (spare page correctly titled "User 1"),
remark dialog pre-fill, overflow entries, FAB → ListActivity. One scare:
the grid momentarily dropped the stopped app's icon right after Stop —
recovered on next resume (the known transient `:black` binder query, pre-dates
Compose; NOT a grid bug).

**2026-12-12 UI batch + first public release prep** (device-verified): long-press
menu is now a cell-anchored DropdownMenu (App settings/Stop/Shortcut/Uninstall/Running
apps — bottom sheet + SheetAction deleted, ConfirmAction.Clear moved to the hub); new
`view/app/AppSettingsActivity` = per-app cascade screen (every row states the ring that
answers now: own/default/real location, app region+language via AppLocaleStore, profile
+ system ring jump rows, tunnel labelled profile-level, clear-data); new
`view/setup/SetupActivity` gates WelcomeActivity until completed OR skipped
(`PhantomSetup/configured`; Skip writes NOTHING, Get-started persists tunnel choice to
TunnelDefaults + profile 0). Launcher icon = pure black->grey gradient (no glyph) all
densities + adaptive XML (monochrome dropped); version 1.0.0/code 1; release signing via
OUT-OF-REPO keystore (`~/phantom-keystore/`, path in gitignored local.properties,
cert SHA-256 4bb5e2df...3409ea — BACK IT UP or future updates can't install over
users); commits carry NO co-author trailer anymore (user ask: no "X and claude" on
commit rows) — Claude appears in Contributors via authored commits only (GitHub does
NOT count co-authors there — verified live). README gained Tor-Project support links +
build-it-yourself sections. Tag v1.0.0 + GitHub release pending Contents:RW token.
**2026-12-08: language/region cascade UI** (build-green; device pass when the phone
returns): the LocaleSpoofer hook now resolves through a three-ring cascade mirroring the
tunnel/location rings — per-app override (`AppLocaleStore` → `app-locale.json` in the
profile dir) > profile choice (spoof.json) > system default (`LocaleDefaults` →
`system/locale-defaults.json`) > built-in (real region when nobody chose a country,
English when nobody chose a language — the real device language never leaks).
`SpoofConfig` v7: `prefLanguage` "" = inherit (v6's auto-filled "en" migrates away);
`spoofLocale()` replaced by static `localeFor(language, countryId)`; new
`SpoofStore.setLanguage`. mcc/mnc still follow ONLY the profile identity carrier — a
per-app region override changes the visible locale, not the telephony layer
(TODO: cross-layer match per app). UI: User defaults gains a "Language & region"
section (default region/language rows + "App language & region" app list →
`view/locale/AppLocaleActivity`), the long-press sheet gains "Language & region" →
`view/locale/LocaleActivity` (region via catalog list or the map picker — same
`CountryCatalog.forPoint` flow as fake-location; language list is curated BCP-47
subtags in `LanguageCatalog`), all sharing `OptionPickerDialog` (tap-to-select, single
Cancel action per m3-expressive). Same pass: LocaleSpoofer's TEMP `dumpLocaleSnapshot`
probe removed (release cleanup promised in the LocaleSpoofer section above).

**Hard product boundary, never relax this:** region/country selection is a
privacy/testing feature (per-profile SIM, time zone, language, fake location).
It must never be designed, marketed, or coded around bypassing age
verification or jurisdiction-based legal gates. A request along those lines
was explicitly refused earlier — don't reopen it.

## Coding conventions established in this project

- All log messages and code comments are in **English** (explicit user
  preference), even though planning conversation happens in Turkish.
- Never invent device fingerprints, carrier codes, or other "real-world fact"
  values. Every `DeviceCatalog`/`CountryCatalog` entry must be a value that
  was actually verified (web search or real-device log), and anything not
  fully verified is flagged with a `// TODO verify` comment — check for those
  before treating a value as trustworthy.
- Untrusted third-party infrastructure (public GitHub proxy-list scrapers,
  prebuilt third-party AARs of security-sensitive code) is never wired in as
  a *default* — see "Networking" below for a concrete example of this being
  rejected.
- When editing generated/engine files, prefer exact-string Python patches
  (read file, `str.replace` with an anchor string, assert it occurs exactly
  once, write back) over blind `sed`, so a missing/changed anchor fails loudly
  instead of silently doing nothing or double-patching.

## Completed so far (tested on a real Android 12 phone, Xiaomi Mi Note 10 Lite)

### Per-profile identity (`Bcore/src/main/java/top/niunaijun/blackbox/fake/spoof/`)
- `SpoofConfig` (currently version 5) + `SpoofStore`: generates and persists,
  per profile (`userId`), a fixed `androidId`, `imei`/`imei2` (valid Luhn),
  `meid`, `serial`, a `templateId` (device template) and a region
  (`countryId`/`carrierId`/`msin`). Stored as `spoof.json` in the profile's
  data dir, cached in memory, migrated forward across version bumps without
  losing the identity fields.
- `DeviceCatalog` / `DeviceTemplate`: a small catalog of **real** Pixel 6
  ("oriole") builds (several `SDxxx`/`SQxxx` build IDs). Picking logic only
  assigns a template whose Android SDK level matches the real device's SDK —
  never a template that would contradict `Build.VERSION.SDK_INT`. All field
  values verified 2026-12-09 against Google's factory images (see the
  flagged-facts section at the bottom).
- `BuildSpoofer`: on process start (hooked into
  `BActivityThread.handleBindApplication`), sets `android.os.Build.*` fields
  via reflection **and** calls `NativeCore.setBuildProps(...)` (JNI) so the
  native property table (see below) matches — Java and native used to
  disagree (native hardcoded "Pixel 6" while Java leaked the real Xiaomi
  values; this is fixed now, both sides agree, driven by the same template).
- `VirtualSpoof.cpp` was rewritten: the original only hooked
  `__system_property_get`; now `__system_property_find`,
  `__system_property_read_callback` and `__system_property_read` are also
  hooked (Dobby), since various Android/NDK code paths use those instead of
  `get`. The property table is no longer a hardcoded list — it's filled from
  Java at runtime per profile.
- `ITelephonyManagerProxy`: `getDeviceId`/`getImeiForSlot`/`getMeidForSlot`/
  `getDeviceIdWithFeature` return the profile's IMEI/MEID instead of the
  original `md5(hostPkg)` placeholder. `getSubscriberId` returns the
  profile's IMSI (carrier MCC/MNC + random MSIN) when a region is chosen,
  otherwise falls through to the real value.
- `SystemProviderStub` (wraps the real Settings content provider): spoofs
  `Settings.Secure android_id`, `Settings.Global device_name` and
  `Settings.Secure bluetooth_name` from the profile's identity/template.
  (The original `AndroidIdProxy`/`ISettingsProviderProxy`/
  `ISettingsSystemProxy`/`IContentProviderProxy` classes are **dead code** —
  their `getWho()` returns null or they never get wired into a real provider;
  left in place but not relied on.)

### Region / country packs (`CountryCatalog`, in the same `spoof` package)
- Countries so far: GB, US, TR, DE. Each has a capital lat/lon, IANA time
  zone, BCP-47 language tag, and a list of carriers with **verified** MCC+MNC
  codes (verified via web search during the session; a couple of display
  names were later corrected using real values seen in test logs — e.g. TR
  `28603` is "Turk Telekom", not "TT Mobil").
- Bounding boxes per country are **rough rectangles**, explicitly flagged as
  a known inaccuracy (e.g. southern Canada would fall inside the US box).
  Planned real fix: real border polygons (Natural Earth, public domain) with
  point-in-polygon matching — not done yet.
- **No random auto-assignment.** Every profile defaults to GB/London until
  the user explicitly picks a point on the existing map screen
  (`FakeManagerActivity`/`FollowMyLocationOverlay`, osmdroid-based — this was
  pre-existing UI, not newly built). On pick, `CountryCatalog.forPoint(lat,
  lon)` resolves the country and `SpoofStore.setRegion(userId, countryId, "")`
  persists it (keeps the current carrier if staying in the same country,
  otherwise picks a random carrier of the new country). A point outside every
  known country's box shows a toast ("not supported yet") and leaves the
  region unchanged — it never silently guesses.

### Fake location (`BLocationManagerService`, `ILocationManagerProxy`, `BLocation`, `RegionLocation`)
- `BLocationManager.DEFAULT_MODE` added to distinguish "never configured"
  from the user's explicit "disabled" (`CLOSE_MODE`) — previously both cases
  collapsed to the same value, which would have made a sane "default to the
  region's capital" behavior accidentally override an explicit opt-out.
- `RegionLocation.forProfile()`: a stable (not regenerated every call) offset
  of roughly ±1 km around the profile's region capital, derived from the
  profile's `androidId` hash, so co-located profiles in the same country
  don't sit on the exact same point.
- **Android 12 delivery bug fixed:** the original code only hooked the legacy
  `requestLocationUpdates`/single-`Location` listener path. Android 12+ apps
  (confirmed via GPSTest) actually call `registerLocationListener`, which
  wasn't hooked at all — real GPS leaked through untouched. Added hooks for
  `registerLocationListener`/`unregisterLocationListener`, and
  `BLocationManagerService.deliverLocation()` now reflectively detects which
  `onLocationChanged` signature the listener actually implements (old
  single-`Location` vs. newer `List<Location>` + callback) rather than
  assuming one.
- **GNSS leak hooks added:** `registerGnssNmeaCallback`,
  `addGnssMeasurementsListener`, `addGnssNavigationMessageListener`,
  `registerGnssAntennaInfoListener` are now swallowed (report success, never
  actually registered) while fake location is active — these previously
  leaked real NMEA sentences / raw satellite data straight through.
  `registerGnssStatusCallback` was already stubbed by the original code.
  **Known remaining gap:** satellite count/DOP fields stay at zero, which is
  itself a tell (a location fix with no satellites). Not fixed — would need
  fabricated GNSS status data, deemed lower priority than networking.
- `BLocation.convert2SystemLocation()`: fixed a real bug where
  `writeToParcel`/the `Parcel` constructor read fields back in the wrong
  order (speed/bearing/accuracy were scrambled across a Binder hop). Added
  realistic "fix quality": slow AR(1)-style position drift (~1–2 m,
  correlated between successive fixes rather than independent noise, so
  app-computed speed stays consistent with reported speed), wandering
  accuracy (3–15 m), a placeholder altitude (30–50 m, **not** tied to real
  terrain — no elevation data source), near-zero resting speed noise,
  suppressed bearing while stationary, `elapsedRealtimeNanos`, and a fake
  satellite-count extra (7–12).
- **Delivery throttling bug fixed:** the delivery loop in
  `BLocationManagerService` used to compare consecutive fixes with
  `Location.equals()` (object identity — always false for a freshly generated
  `Location`), so once fixes started drifting it delivered hundreds of
  updates/sec and spammed `DeadObjectException` logs after the listener died.
  Replaced with a real 1-fix-per-second time-based throttle, and failure
  logging is rate-limited to one line per 10 seconds.

### Repo / build housekeeping
- Removed the upstream repo's GitHub Actions workflow
  (`.github/workflows/build_and_telegram.yml`) — it posted built APKs to the
  original developer's Telegram channel, not wanted here, and was separately
  broken (an unrelated Android SDK `tools` package build failure).
- Standard dev loop in this project: edit files via the Python-patch pattern
  above (run from inside `bash`, since fish doesn't support `<<` heredocs
  directly), then in Android Studio `Ctrl+Alt+Y` (reload from disk) → Run.
  Testing a profile change usually requires **force-stopping** the virtual
  app (long-press → Stop in the BlackBox app list) and reopening it, not just
  backgrounding, since process-start hooks only fire on a real process start.
  Useful inspection command:
  `adb shell run-as com.mirketbey.phantomsandbox cat ./blackbox/data/user/<N>/spoof.json`.
  (Careful: the INSTALLED package is the applicationId
  `com.mirketbey.phantomsandbox`, NOT the Java/manifest package
  `top.niunaijun.blackbox` — run-as/`am force-stop`/pm commands against the
  old name are SILENT NO-OPS (bit a test session 2026-11-21: app "didn't
  update", phantom black-screen confusion). Component launches still use the
  manifest class names: `am start -n com.mirketbey.phantomsandbox/top.niunaijun.blackboxa.view.main.WelcomeActivity`.)
- **Gradle native-build cache trap (bit us 2026-11-18):** after editing C++
  under `Bcore/src/main/cpp`, a plain `assembleDebug` can package a STALE
  `libblackbox.so` — the `copyDebugJniLibs*`/merge tasks get restored from the
  build cache and never look at the freshly rebuilt object, and `:app`'s
  packaging then sees "up to date". Symptoms: code changes demonstrably
  missing on-device despite "BUILD SUCCESSFUL". Reliable sequence:
  `./gradlew :Bcore:clean` → `./gradlew :app:assembleDebug --no-build-cache
  --rerun-tasks`; then VERIFY by mtime/size of
  `Bcore/build/intermediates/cxx/.../obj/local/<abi>/libblackbox.so` AND the
  APK before installing. Also: never pipe the build through `| tail` in an
  `&&` chain — the pipeline's exit code becomes tail's, so a compile FAILURE
  silently proceeds to `adb install` of the previous APK.

## In progress right now: the network layer

Goal: per-profile outbound IP/tunnel, with three explicit design constraints
from the user:
1. Tor circuit count capped low (`TunnelConfig.DEFAULT_TOR_MAX_CIRCUITS = 2`)
   on purpose — many parallel circuits from one device is itself a
   fingerprint-able signal.
2. Tunnel should auto-start when a profile's first process launches and
   auto-stop ~30s after its last process dies (battery/connection hygiene),
   not run continuously.
3. A fallback proxy-list source for when Tor is unreachable was requested.
   **`Au1rxx/free-vpn-subscriptions` was evaluated and explicitly rejected as
   a default** — it's volunteer-run, unverifiable, auto-generated-looking
   marketing content around it, and nodes can see/MITM traffic. It may be
   offered later as an opt-in "fast but less trustworthy, don't log in over
   this" choice with an explicit warning, but `TunnelConfig.DEFAULT_PROXY_LIST_URL`
   is deliberately left empty for now. Don't fill it with an unvetted source
   without flagging the trust issue to the user again.

### What's done
- `TunnelConfig` (`fake/spoof/TunnelConfig.java`): per-profile `Mode` enum
  (`NONE`/`TOR`/`CUSTOM_PROXY`), the circuit cap and idle-shutdown timeout
  constants above, JSON (de)serialization. Not yet wired into `SpoofStore`'s
  persistence (TODO: decide whether it lives in `spoof.json` or its own
  file — spoof.json is identity, this is behavior, leaning towards a
  separate file).
- `TunnelManager` (`fake/spoof/TunnelManager.java`): **real, tested**
  lifecycle plumbing. `onProcessStarted(userId)` is called from
  `BProcessManagerService.startProcessLocked` right after a process is
  successfully initialized (not on early-return "already running" paths).
  `onProcessDied(userId, hasMoreProcesses)` is called from
  `BProcessManagerService.onProcessDie`, which now also checks whether any
  other process of the same `userId` is still in `mPidsSelfLocked` before
  reporting "no more processes". A double-shutdown-timer bug (two
  near-simultaneous process deaths each scheduling their own 30s timer,
  firing twice) was found and fixed — `onProcessDied` now cancels any
  previously scheduled shutdown before scheduling a new one.
  `start()`/`stop()` now drive real sing-box tunnels (see "Sing-box tunnel"
  section below) — this plumbing was verified live on the phone on 2026-11-17.

### Building the sing-box dependency (background for the section below)
- **No official prebuilt Android AAR exists.** `sagernet/sing-box`'s
  `libbox` must be compiled from source via Go + `gomobile` + the Android
  NDK (confirmed by reading the upstream build scripts and a NekoBoxForAndroid
  README that documents the same process). Decision: build it ourselves
  from the official upstream source rather than trust a prebuilt third-party
  AAR (e.g. `Leadaxe/sing-box-lx`, which adds undocumented "extra features"),
  for the same "know exactly what code runs" reasoning as the proxy-list
  decision above.
- Environment prep done on this machine (Arch Linux) as of 2026-11-17:
  - `go` via `pacman` (1.27.4 — fine for sing-box v1.14.4, which needs 1.25.5).
  - **sing-box cloned** (shallow) to `~/sing-box`, checked out at **stable tag
    `v1.14.4`** (main was on 1.15.0-alpha; deliberately avoided).
  - `gomobile`: the upstream `x/mobile` gomobile I installed earlier is NOT
    what sing-box builds with. The Makefile's `lib_install` target installs
    **`sagernet/gomobile` fork v0.1.13** (`go install github.com/sagernet/gomobile/cmd/gomobile@v0.1.13`
    and `.../cmd/gobind@v0.1.13`) — both are now in `~/go/bin`. `gomobile init`
    (run with the fork) succeeded, exit 0.
  - **JDK 17 required**: the build script (`cmd/internal/build_libbox/main.go`
    `checkJavaVersion`) hard-fails unless `java --version` says `openjdk 17`.
    System java is 21, so Temurin 17.0.21 was downloaded (no root needed) to
    `~/tools/jdk17`; set `JAVA_HOME=~/tools/jdk17` when building.
  - Build command (from `~/sing-box`): `go run ./cmd/internal/build_libbox -target android`
    with env `JAVA_HOME=~/tools/jdk17 PATH=~/go/bin:$PATH ANDROID_NDK_HOME=~/Android/Sdk/ndk/29.0.13846066`
    **and `CGO_LDFLAGS_ALLOW='-l:.*'`** — without it the build fails with
    `cronet-go: invalid flag in #cgo LDFLAGS: -l:libcronet.a` (Go's cgo
    security check rejects the `-l:<exact-filename>` linker syntax cronet-go
    uses; the regex env var allowlists it). Verified: with the env var, the
    arm64 build succeeds.

### libbox.aar: DONE (2026-11-17)
- Upstream full build (`libbox.aar` androidapi 24 + `libbox-legacy.aar`
  androidapi 21, all tags incl. tailscale/gvisor/wireguard/openvpn/usbip/
  clash_api) works, but the .so files are ~75–83 MB per ABI — overkill for
  our use (SOCKS5 inbound + direct/proxy outbounds, **no TUN/VpnService**,
  since traffic gets there via a future native `connect()` hook instead).
- **What's actually wired in: a slim build.** Direct gomobile invocation
  instead of the Makefile target, with minimal tags
  `with_utls,badlinkname,tfogo_checklinkname0` (uTLS kept for TLS
  fingerprint munging; core protocols — socks/http/ss/vmess/trojan/vless
  outbounds — need no tags; quic/gvisor/wireguard/tailscale/etc. dropped):
  ```
  gomobile bind -v -o libbox-slim.aar -target android -androidapi 21 \
    -javapkg=io.nekohasekai -libname=box -trimpath -buildvcs=false \
    -ldflags "-X github.com/sagernet/sing-box/constant.Version=1.14.4 -X runtime.godebugDefault=multipathtcp=0,tlssha1=1 -checklinkname=0 -s -w -buildid=" \
    -tags "with_utls,badlinkname,tfogo_checklinkname0" ./experimental/libbox
  ```
  (same env vars incl. `CGO_LDFLAGS_ALLOW` as above; run from `~/sing-box`)
  Result: 58 MB AAR / ~40 MB uncompressed per ABI, minSdk 21 (matches
  project minSdk, unlike the non-legacy upstream variant which needs 24).
- Slim AAR lives at **`libbox/libbox.aar`** (gitignored via `*.aar` rule;
  reproducible with the command above). AGP refuses direct local `.aar`
  deps inside a module that itself builds an AAR (Bcore), so the AAR is
  exposed through a **prebuilt-AAR wrapper module** `:libbox`
  (`libbox/build.gradle`: `configurations.maybeCreate("default")` +
  `artifacts.add("default", file('libbox.aar'))`), included in
  `settings.gradle`, and Bcore depends on it via `api project(':libbox')`
  (replacing the old `fileTree(dir: "libs", ...)` line). `Bcore`'s
  `abiFilters 'arm64-v8a', 'armeabi-v7a'` limits which .so files get
  packaged. Java API surface: `io.nekohasekai.libbox.*` (gomobile-generated).
  `:Bcore:assembleDebug` passes with this setup.
- Remaining big chunk in the slim .so is `sagernet/cronet-go`, which libbox
  imports unconditionally — not yet worth cutting.

### Sing-box tunnel: WIRED AND TESTED on real device (2026-11-17)
- v1.14 libbox has **no BoxService API anymore** (older notes here were stale).
  Current integration pattern (copied from SFA's `bg/BoxService.kt`):
  one in-process `CommandServer(handler, platformInterface)` per tunnel +
  `startOrReloadService(configJSON, OverrideOptions)`. Each CommandServer owns
  its own `daemon.StartedService`, so **N profiles = N concurrent sing-box
  instances in one process** — no subprocess trick needed.
- Classes added (`fake/spoof/`): `SingBoxTunnel` (one profile's box:
  Libbox.setup once → availablePort → JSON config → CommandServer),
  `LibboxStubPlatformInterface` (no-TUN/no-shell stubs for the 26-method
  PlatformInterface), `TunnelStore` (reads optional `tunnel.json` from the
  profile dir — behavior lives separately from spoof.json, as decided).
  `TunnelManager` now starts/stops real tunnels on a single background
  scheduler thread (never call libbox from its own Go callback threads).
- `TunnelConfig` gained `customProxyUrl` (socks/socks5/http/https URL →
  sing-box outbound; other link types like ss://vmess:// rejected until the
  fallback-list feature parses them). Modes: NONE=no tunnel,
  CUSTOM_PROXY=parsed proxy, TOR=routes through the embedded Tor daemon
  (see "Tor daemon" section below).

### Tor daemon: WIRED AND TESTED on real device (2026-11-17)
- Tor is embedded as a **prebuilt binary**: Briar's reproducible-build
  tor-android jar provides `libtor.so` (tor **0.4.8.14**, vendored in `Bcore`
  jniLibs); our own code on top is only `Bcore/src/main/cpp/Tor/PhantomTor.c`
  (JNI bridge → `libphantotor.so`) + `PhantomTorService.java` +
  `TorDaemon.java`. Tor's library API = one instance per process, no
  in-process shutdown, so the daemon lives in its own `:phantom_tor` process
  (start = startService, stop = the service kills its own process). `TorDaemon`
  (running in `:black`) starts/stops it via intent **class name string** — a
  class literal would run PhantomTorService's static initializer
  (`System.loadLibrary("phantotor")`) in the caller process, which must never
  have tor loaded.
- Per-profile daemon SLOTS (as of 2026-11-18): `TorDaemon.MAX_SLOTS =
  DEFAULT_TOR_MAX_CIRCUITS`; slot N = process `:phantom_tor` / `:phantom_tor2`
  (`PhantomTorService` / empty subclass `PhantomTorService2`, both in the
  manifest) on port 39050+N. Each slot serves one TOR profile (creds user
  `phantom<userId>`, pass = profile androidId; `IsolateSOCKSAuth` keeps
  circuits isolated). `TunnelManager.reserveTorSlot()` enforces the cap;
  profiles past the cap get NO tunnel rather than a silent direct fallback.
- **Entry-point name trap (already paid for once, see comment in
  PhantomTor.c):** tor 0.4.8's embed API is `tor_run_main(cfg)`; `tor_main()`
  is the classic CLI wrapper — passing the cfg struct to it makes tor treat
  the pointer as argc and abort in `size_mul_check` (malloc.c assert). If
  `files/tor/tor.log` shows that assert, check its mtime first — stale
  entries from pre-fix APKs linger (log is append-only).
- **Verified end-to-end on the Xiaomi (profile 0, GPSTest trigger,
  2026-11-17 17:16):** tap virtual app → `TorDaemon: start requested` →
  `PhantomTor: tor_run_main starting (15 args)` → sing-box SOCKS5 inbound
  127.0.0.1:38000 → `adb forward tcp:13999 tcp:38000` → curl returned HTTP
  200 with exit IP 192.42.116.58 (Tor exit block) vs direct 78.169.x.x;
  repeat request reused the same exit (circuit reuse). Idle shutdown:
  force-stop virtual app → `TorDaemon: stop requested` ~30s later,
  `:phantom_tor` process gone, proxy closes new connections.
- Test path notes: `am start-service` on PhantomTorService from shell is
  refused ("Requires permission not exported from uid") — drive it the real
  way: profile `tunnel.json {"mode":"TOR",...}` + launch a virtual app.
  Virtual GPSTest runs as its own `com.android.gpstest` process →
  `am force-stop com.android.gpstest` is the kill lever **only for virtual apps
  that also exist as a real system install** — the AM ProcessRecord belongs to
  the HOST package, so `am force-stop <virtual-pkg>` is a silent no-op otherwise
  (verified 2026-11-19/20 with Firefox: command "succeeded", all 5 virtual
  processes untouched). Reliable kill: BlackBox UI long-press → Stop, or
  `am force-stop com.mirketbey.phantomsandbox` (kills everything incl. :black — heavy).
- Test-harness gotchas hit this session: `run-as pkg sh -c '...'` with
  nested quoting misbehaves on this MIUI (files appear to exist then vanish
  between commands) — use `adb exec-out run-as pkg <tool> <args>` per command
  instead; and `run-as` cannot read `/proc/net/tcp` (SELinux) — empty output
  there does NOT mean no listener, verify sockets functionally (adb forward +
  curl).
- **libbox nil-deref trap (cost an hour, remember this):** the Go-side
  `platformInterfaceWrapper.FindConnectionOwner`/`LookupUser` dereference the
  Java return value **without a null check** — returning `null` from those
  Java stubs SIGSEGVs the whole box on the first real connection (curl saw it
  as "proxy closed connection", no logcat trace; the panic only lands in
  `files/singbox/working/CrashReport-Phantom.log`). Always return an
  empty-but-valid `ConnectionOwner`/`PlatformUser` (with non-null empty
  iterators for `androidPackageNames`/`groups`). `readWIFIState` is the one
  that does null-check properly.
- v1.14 config schema gotchas hit so far: socks **inbound** has no `version`
  or `udp` fields anymore (always SOCKS5, UDP rides via UoT); socks
  *outbound* keeps `version`. TLS on outbounds is the object form
  `"tls": {"enabled": true}`.
- **Verified end-to-end on the Xiaomi (profile 0, GPSTest as the trigger
  app):** `tunnel.json {"mode":"CUSTOM_PROXY","customProxyUrl":"socks://127.0.0.1:10800"}`
  → launch virtual app → "SOCKS5 on 127.0.0.1:38000" → `adb forward
  tcp:13999 tcp:38000` + a local SOCKS5 test server on the PC reached via
  `adb reverse tcp:10800 tcp:17080` → curl through it returned HTTP 200 and
  the proxy server logged the CONNECT. Idle shutdown also verified live:
  close the virtual app → port disappears ~30s later.
- Test-harness gotchas: `adb forward`/`reverse` rules die when the device
  list changes — re-add them after reconnects, and remember a dead tunnel
  looks like "proxy closed connection" through a live forward. On this
  Xiaomi, screen-off freezes things within a minute —
  `adb shell svc power stayon true` before tunnel tests.
### Tor config via torrc + geoip + exit policy (2026-11-18/19, cost a whole evening)
- **tor config now goes through a `torrc` FILE** (`files/tor<slot>/torrc`,
  argv is just `tor -f <file>`), not CLI args: tor 0.4.8's embedded
  `tor_run_main` CLI parser mis-pairs multi-token options — `--Log notice
  stderr` shifted pairing so a later value token became a valueless option
  ("Command-line option '1' with no value. Failing." → `tor_run_main`
  returns -1 instantly, daemon self-kills in ~1s).
- **tor logs NOTHING by default in this embedding**, and its startup notices
  go to **stdout**, not stderr. `nativeRun` now dup2's BOTH fds onto
  `tor.log` before anything else — that channel is our only tor telemetry,
  because **MIUI swallows this process's logcat lines entirely** (sometimes
  for whole runs, INFO through ERROR alike). Java-side death-path telemetry
  therefore writes `files/tor<slot>/boot-trace.log` breadcrumbs — trust
  those files, not logcat, for `:phantom_tor`.
- **geoip trap:** the vendored libtor's compiled-in geoip paths point at
  tor's build machine (`/opt/tor-reproducer/...`), which exists nowhere on
  device. Without geoip, `ExitNodes {cc}`/`ExcludeNodes` silently filters
  EVERY exit → tor hangs at "Bootstrapped 50%" with "0% of exit bw" and
  app connections never get a circuit (this was the original "sites freeze"
  bug of 2026-11-18). Fix: geoip/geoip6 shipped as `Bcore/src/main/assets/tor/`
  (since the 2026-12-09 libtor refresh these come from the Guardian Project
  tor-android 0.4.9.18.1 AAR's res/raw — same tor build as the binary; current
  sha256s in the Tor-library note below), extracted per slot when exit
  filtering is active; torrc then gets `GeoIPFile`/`GeoIPv6File`.
- **Exit policy (user decision 2026-11-19):** per-profile region pinning is
  OFF; `PhantomTorService.EXIT_COUNTRY_ALLOWLIST = "{nl},{de},{us}"` +
  `StrictNodes 1` for all profiles ("" = global pool). Single-country pools
  proved unusable: US-only exits are dominated by overloaded/flaky ASes
  (Quintex 204.8.96.x, Unredacted 23.191.x) → 15s-per-exit churn, page
  loads died after ~125s. Upgrade path: curated fingerprint list per
  country (Onionoo stable+fast) instead of raw `{cc}` matching.
- Also seen: tor 0.4.8.14 warns "recommended protocols missing (Desc=3-4,
  Microdesc=3, Relay=5-6) ... will eventually stop working" — plan a
  libtor.so version refresh before that bites.
- **Verified 2026-11-19 07:55:** virtual Firefox on ip.sb shows a German
  (185.220.101.x) exit while the phone's real IP is 78.169.x.x — with the
  QUIC fix below in place, the whole chain is clean.

### QUIC/HTTP3 leak — the "shows Turkey" mystery (2026-11-19)
- Firefox fetched QUIC-capable sites (Google, Cloudflare-fronted ip.sb /
  whatismyipaddress.com) over raw UDP that **bypassed the libc `connect`
  hook** — those pages saw the real Turkish IP while TCP-only sites saw the
  correct Tor exit. The hook's UDP policy (ECONNREFUSED on dgram
  connect/sendto) never fired for Gecko's QUIC sockets: Gecko's UDP path
  evidently doesn't go through the hooked libc entry points (v2 TODO: also
  hook `syscall()` and route SYS_CONNECT/SYS_SENDTO, or accept defeat and
  tunnel UDP via SOCKS5 UDP-Associate).
- **Ship-block for Firefox specifically:** `user.js` in the sandboxed
  profile now sets `network.http.http3.enable=false` — NOTE the pref name:
  `network.http.http3.enabled` (with d) is the OLD/WRONG name and does
  NOTHING; cost another 2 test rounds. Also cleared `alt-svc-service`.
  Debugging note: pages can ALSO render stale from Firefox disk cache or
  session restore with zero network activity — always check the NetBridge
  `redirected` log for the load window before believing a page.
- Related hygiene bug found the same night: MIUI killed the `:black` core
  process while the screen was off → sing-box died silently, `bridge-<uid>.json`
  stayed `"state":"ready"` with a dead port. TODO: heartbeat `updatedAt`
  from TunnelManager and have NetBridge treat a stale file as not-ready.
  Reproduced live 2026-11-19/20 during the guard test: `:black` died screen-off,
  and the orphan pattern is wider than just the bridge file — `:leak_guard` (VPN
  still capturing the whole uid!) and `:phantom_tor` survive as orphans while the
  funnel is dead (virtual apps go fully offline: fail-closed + guard). Restarting
  `:black` (open the host UI) mostly self-heals: new start reuses the live tor
  process (onStartCommand no-op), rebinds the guard (flags=0 bind attaches to the
  running service), overwrites the bridge file; a NONE-profile launch even releases
  the orphaned guard (evaluateGuard want=false). But TunnelManager's in-memory
  state lost the ACTIVE profiles, so idle-shutdown never fires for the orphan
  window — the heartbeat TODO must cover guard+tor orphan cleanup too.
- Still TODO in this area: sing-box log capture (its own logs go to the
  CommandClient log stream, not logcat; crash file path above is the only
  current window), ~~TOR outbound~~ (done — see "Tor daemon" above), fallback proxy list
  (opt-in + warning, never default, per the standing rule), ~~TunnelConfig
  write-side + settings UI~~ (done 2026-11-21 — see "Tunnel settings UI"
  below), then the native hook that moves virtual-app
  traffic into the profile's port (**v1 DONE** `connect()` bridge, **v2 DONE**
  `getaddrinfo()` fake-IP DNS-through-tunnel, **v3 DONE** netd/Java class via
  `android_getaddrinfofornet`, **v4 DONE** raw-UDP/53 fake-DNS responder — see
  "Per-profile net bridge" below; remaining DNS surface is only reverse
  `getnameinfo` (low priority) and DNS-over-TCP-by-design).
    It builds **two** AARs: `libbox.aar` (androidapi 24) and `libbox-legacy.aar`
    (androidapi 21, no naive outbound) — project minSdk is 21, so both may be
    needed. NDK 29.0.13846066 works (script prefers 28.0.13004108 but falls
    back to `ANDROID_NDK_HOME`).
  - Note: in Claude Code's bash sessions `ANDROID_HOME` may still show
    `/opt/android-sdk`; harmless — sing-box's `build_shared.FindSDK()` falls
    back to `~/Android/Sdk` (which has `licenses/android-sdk-license`).
- Tor library choice: vendored prebuilt `libtor.so` + our thin JNI bridge
  (see "Tor daemon" section above; chosen over Arti/Rust). **Refreshed
  2026-12-09 to tor 0.4.9.18** (kills the 0.4.8.14 "recommended protocols
  missing" warning) from Guardian Project `info.guardianproject:tor-android:
  0.4.9.18.1` on **Maven Central** (repo1.maven.org — official upstream
  distribution, sha512 verified against the repo listing AND PGP-signed by
  "Nathan of Guardian" key A801183E69B37AA9, verified via keyserver.ubuntu.com;
  supersedes the old Briar reproducible-build jar as source). The AAR's
  `res/raw/geoip`/`geoip6` (built for 0.4.9.18) replaced our tor-0.4.8.14-tag
  geoip assets at the same time. sha256 of the vendored
  `Bcore/src/main/jniLibs/*/libtor.so` (tor 0.4.9.18.1): arm64-v8a
  `2b75a5d76ee5baa739c1cf507252ce04f81d39fb3128117cf02e3c110598378e`,
  armeabi-v7a `c88855fef9296d3419f6d283a606431d03dc8ea4fd68587a7fe982cd7a64b5fd`.
  geoip `7a86edc26ee017a58775a5370b0d27274203288c860134aae23b7fc6ca35801b`,
  geoip6 `f0ebeade3ff4859d5508654417be7dfd6e93c6570f9aa491399a95c46199e263`.
  ELF notes: "for Android 24" (matches minSdk), NDK r30; embed API symbols
  (`tor_main_configuration_new/_set_command_line/_free`, `tor_run_main`)
  verified with nm before vendoring.

### Per-profile net bridge (v1): WIRED AND TESTED on real device (2026-11-18)
- This is the piece that actually moves a **virtual app's** traffic into its
  profile's sing-box port — before it, the tunnel existed but nothing used it.
- **Native side** (`cpp/Hook/NetBridge.{h,cpp}`, compiled into libblackbox.so):
  Dobby+xdl hooks on libc `connect`/`socket`/`close`/`send`/`sendto` (+`sendmsg`
  since v4), installed ONLY in virtual-app processes (never host/`:black`/`:phantom_tor`).
  TCP gets an inline SOCKS5 CONNECT to the profile port; loopback/non-INET
  bypasses (also what makes our own proxy connect recursion-safe); UDP/53 is answered
  by the in-process fake-DNS responder (v4, see below — was pass-through in v1);
  loopback passes through; other UDP gets ECONNREFUSED on purpose (QUIC → TCP
  fallback). Every internal socket op uses the saved `orig_*` pointers.
  The proxy sockaddr's family is chosen from the app socket's real family
  (`getsockname`) — not from the address the app passed — and `::ffff:a.b.c.d`
  on a v4 socket is unwrapped to plain v4 (ATYP=1) before the SOCKS CONNECT.
  `SingBoxTunnel` therefore binds the inbound on BOTH `127.0.0.1` and `::1`
  (same port; Firefox opens real `IPV6_V6ONLY=1` sockets, on which the kernel
  rejects v4-mapped loopback with EAFNOSUPPORT).
- **Dangling-stack-frame bug (found the hard way, 2026-11-18):** the proxy
  sockaddr structs were declared INSIDE the if/else that fills them while
  `proxy_addr` was consumed after the branch closed — a read of a dead stack
  frame. "Worked" in Instagram by luck; Firefox reached the same code after a
  printf had reused the frame and handed the kernel `sin_family=0` →
  `EAFNOSUPPORT` flood. Diagnosed by dumping the sockaddr bytes right before
  `connect()` (fam=0) plus a raw-syscall retry from a freshly created socket
  (same 97 → ruled out trampoline/kernel theories). Structs now hoisted to
  function scope; debug probes removed. Lesson: when a syscall returns an
  "impossible" errno, dump the exact bytes the kernel will copy before
  theorizing.
- **Install point**: `BActivityThread.handleBindApplication`, right after the
  IO redirect — only when the profile's `TunnelConfig.mode != NONE` (a NONE
  profile gets zero hooks = direct, by design). JNI entry:
  `NativeCore.enableNetBridge(stateFilePath)`.
- **Cross-process signaling** = state file `blackbox/system/bridge-<userId>.json`
  (`{"state":"starting|ready|failed|off","port":N,...}`); single writer
  TunnelManager via `TunnelState` (atomic tmp+fsync+rename), native reader
  caches on mtime (250 ms). "Never existed yet" = wait (write-race window);
  "seen then deleted" = OFF.
- **Fail-closed policy** (v1): `connect()` blocks up to 90 s waiting for READY
  (Tor bootstrap is slow); FAILED/OFF/timeout → `ENETUNREACH`, never a silent
  direct fallback. Policy constants at the top of NetBridge.cpp with
  `TODO(settings)` — the wait-vs-fail choice belongs in the future settings UI.
- **Verified on the Xiaomi (profile 0, virtual Instagram, 2026-11-17/18)**:
  every virtual process (main + `:fbns`) logs `net bridge enabled` →
  `redirected <fb-edge-ip>:443 via profile tunnel :38000`; login screen loads
  over the tunnel; `adb forward` + curl through :38000 showed exit 185.129.61.10
  (Tor exit) vs real 78.169.145.100. Wait-then-proceed behavior observed during
  bootstrap (`tunnel not ready, holding connect open`), NONE mode confirmed
  hook-free (control test). Handshake failures now log an explicit reason
  string (errno gets clobbered between the failed syscall and the log line —
  that's what the old misleading `Invalid argument` flood was).
- **Browser-level proof (2026-11-18):** virtual Firefox on the TOR profile
  browses normally through the bridge; whatismyip.com rendered
  **185.183.157.214** (Tor exit) while the phone's real IP is 78.169.145.100,
  and the page itself + all subresources logged `redirected <ip>:443 via
  profile tunnel :38000`. `IPv6: Not Detected` on the page = expected (Tor
  exits have no v6; see v1 gaps). IP-blocking sites (whatismyipaddress.com,
  2ip.io, ip.sb) refusing is normal Tor-exit behavior, not a bridge bug.
- **Firefox/Fenix engine fixes made to get there** (both in the BlackBox
  Binder layer, useful for any other heavy app):
  1. `IRoleManagerProxy` (NEW, `fake/service/`, registered under
     `BuildCompat.isQ()`): `isRoleHeld`/`isRoleHeldAsUser` → `false`. Fenix's
     `Browsers.isDefaultBrowser` asks the real system RoleManager whether the
     virtual package holds the BROWSER role; the real service rejects the
     (package, host-uid) pair with `SecurityException: Package ... does not
     belong to <hostUid>` and Fenix crashes at launch. A sandboxed app never
     holds a real role → canned false. This is the same shape of bug the old
     (dead) `AndroidIdProxy` notes describe — expect it wherever an app asks
     a system service to validate its own package identity.
  2. `IActivityManagerProxy`: `ValueMethodProxy("updateServiceGroup", true)`
     + the catch-all in `invoke()` no longer re-throws into the app (it used
     to call `super.invoke` again in the error path, re-raising the original
     exception; now logs and returns a safe default). Gecko calls
     `updateServiceGroup` for its child processes and **MOZ_CRASHes on ANY
     JNI exception** ("Could not find connection for BinderProxy…" from the
     real AMS killed the content process mid-page-load). Crash forensics tip:
     Fenix minidumps' sibling `.extra` file has the Java stack as plain text.
  - Residual experiment to clean up: a `user.js` remains in the sandboxed
    Firefox profile (`files/mozilla/kgyhflfq.default/user.js`, backup attempt
    at files/userjs.bak failed on run-as perms, still in place) that disables
    Gecko's content sandbox and pins fission=false/processCount=1. It was NOT
    the fix (updateServiceGroup was), but fission=false may be load-bearing
    for stability — binary-search it before deleting.
- **Test-app reality check** (cost time, remember): **Termux** under BlackBox:
  TOR mode → its ~50MB bootstrap download dies over Tor; NONE mode → bootstrap
  succeeds but `exec()` of the extracted binaries is Permission denied — W^X
  applies by the HOST's targetSdk (BlackBox targets 35), while real Termux
  (targetSdk 28) is grandfathered. Unfixable without root; don't use Termux as
  a sandbox test app. Instagram (native app) and Firefox (hardest engine) are
  the two working heavy-app benchmarks now.
- **MIUI test-harness gotcha:** `adb shell input text` DROPS characters
  (dots, colons, random letters) on this device's IME — verify every typed
  value with a screenshot before pressing Enter, and prefer tapping results
  over typing URLs. Google TR-consent-wall also hides the "my ip" instant card
  for cookie-less sessions; use whatismyip.com for IP display instead.
- **DNS fake-IP (v2, 2026-11-19): WIRED AND TESTED.** `getaddrinfo` is hooked
  in the same NetBridge install: in-process resolvers (native SDKs, Gecko —
  Firefox PROVED it live: `fake-IP assigned <host> -> 198.18.0.N` +
  `redirected <host>:443 (domain, resolved at exit)`) get `198.18.0.0/15`
  fakes (+ `fc00::<idx>` v6 twins); a fake-IP `connect()` sends a SOCKS5
  **ATYP=3 hostname** CONNECT so the real resolution happens at the tunnel
  exit. Table: 8192 slots, process-local (resolution and connect share the
  process), wrap-around eviction logged. Bionic `freeaddrinfo` is a plain
  free-chain walk, so malloc-ing the standard addrinfo shape is safe. Hook is
  optional at install (bridge still works in v1 IP mode without it).
- **Java-resolver DNS class CLOSED (v3, 2026-11-20): WIRED AND TESTED.** libcore's
  `InetAddress.getAllByName` does NOT call `getaddrinfo` — it calls Bionic's
  `android_getaddrinfofornet` (verified on device: `libjavacore.so` imports exactly
  `android_getaddrinfofornet` + `getnameinfo`, nothing else; arm64 call site shows the
  Android-12 6-arg form `(node, service, hints, netId, mark, res)`). Hooked with the same
  fake-IP policy (`fake_bypass_lookup` + `fake_build_result` now shared by both entry
  points; `via getaddrinfo` vs `via android_getaddrinfofornet` in the log names which one
  fired). Proof (virtual IG, TOR profile, 2026-11-20 19:51): `b-www.facebook.com` resolved
  `via android_getaddrinfofornet` → fake-IP → `redirected ... (domain, resolved at exit)` —
  netd never saw the query; IG login screen renders fine over the Java fake-IP path
  (regression passed). Firefox's `:service` telemetry process caught on the same hook.
  Remaining DNS classes (NetBridge.cpp header): `getnameinfo` (reverse/PTR,
  `InetAddress.getHostName()`) still goes to netd — leaks the IP, not a wanted name, low
  priority. DNS-over-TCP/53 rides the tunnel to the REAL server (ATYP=1, query visible to
  that server FROM THE EXIT — safe vs the ISP). Numeric hosts, `localhost`/`.local` and
  AI_PASSIVE/AI_NUMERICHOST always go to the original resolver (both hooks share the bypass).
- **Raw-UDP/53 class CLOSED (v4, 2026-11-20): WIRED AND TESTED on device.** Cronet-style
  resolvers (Chromium's async resolver & similar SDKs) never call ANY resolver symbol —
  they craft DNS packets and sendto()/sendmsg() them to public servers, so no Bionic hook
  sees them (this was the class that leaked cleartext queries when the guard was down and
  silently died when it was up). Fix = **fake-DNS responder** (the "fake-IP at packet level"
  option of the DoH plan — a full DoH-over-SOCKS answer engine became unnecessary: fake-IPs
  already resolve at the tunnel exit via ATYP=3, same exit-geo answer, zero extra TLS/Java
  machinery): dgram port-53 connect()/sendto()/sendmsg() destinations are REWRITTEN to an
  in-process dual-stack (:: socket, V6ONLY=0, answers 127.0.0.1 AND ::1 clients,
  kernel-picked port) UDP responder that parses the QNAME and answers A/AAAA from the SAME
  fake-IP table (TTL 60). Query never leaves the phone; kernel-mediated loopback delivery
  so recv/epoll work un-hooked. Fail-closed: qd≠1/compressed/localhost/.local/malformed →
  SERVFAIL, other qtypes → empty NOERROR, never forward. Accepted risk (documented in
  code): an UNconnected sendto+recvfrom client sees reply source 127.0.0.1:<port> instead
  of <server>:53 — Chromium (the target class) CONNECTs and doesn't check source.
  `sendmsg` was additionally hooked with the full UDP policy (it was the v1 UDP bypass).
  Responder starts eagerly at bridge init (not lazily) so the per-process self-test is
  deterministic; self-test = kernel-loopback roundtrip probe for `phantom.invalid`
  (RFC-6761 TLD, costs 1 fake-table slot, can never be queried by an app):
  `fake-DNS self-test OK (loopback roundtrip, answer 198.18.x.x)` — verified per IG
  process on device 2026-11-21 00:30 (main + :fbns), login screen regression passed,
  all 8 hooks install (`hooked sendmsg` visible).
  **Host unit test: `tests/native/test_fakedns.cpp`** (g++ -I stubs -I ../../Bcore/src/main/cpp
  ... -lpthread; compiles the REAL NetBridge.cpp against host libc with log/dobby/xdl stubs;
  28 checks). IT CAUGHT A REAL SHIP-BLOCKER pre-device: the 2-byte answer NAME pointer was
  left out of the length arithmetic → every response's last 2 RDATA bytes truncated. Also
  handcrafted-inline-DNS-bytes trap: "invalid" is 7 letters — a length-byte typo (8) desyncs
  the parser and yields header-only SERVFAIL (the first device self-test caught exactly
  this symptom: "malformed answer (12 bytes)").
- **v1 known gaps (deliberate, also in code comments):** reverse `getnameinfo` (all
  forward-DNS classes are fixed — v2 in-process, v3 Java, v4 raw-UDP/53 notes above);
  non-DNS UDP dropped → `TODO(udp)` SOCKS5 UDP-Associate (UoT) — we do NOT want
  UDP dropped forever; PURE-IPv6 destinations handed over as ATYP=4 and most
  Tor exits have no IPv6 → those connections fail (v4-mapped `::ffff:x` is
  correctly unwrapped to ATYP=1 v4 first); sing-box inbound has no auth (any
  local app could use a profile's port) → v2 password, hook already speaks
  RFC1929, state file has the `user`/`pass` fields ready; and Gecko's
  QUIC/HTTP3 UDP path bypasses the hook entirely (see "QUIC/HTTP3 leak"
  section above — Firefox is held off via user.js, other apps are NOT — until the
  null-VPN leak guard arms: it drops exactly this class uid-wide while a TOR profile
  runs, see "Null-VPN leak guard").
- Also added: `IOCore` rule for `/storage/self` (modern per-app alias of the
  emulated tree) — without it an app spelling that path explicitly bypassed
  per-profile external-storage isolation. Per-profile `Android/data` +
  `Android/media` + `Android/obb` redirection itself was already built into
  the engine (`blackbox/storage/emulated/<userId>/` under the host's external
  files dir) and verified on-device (`.../Android/data/org.mozilla.firefox`
  etc.). Symlinks are NOT an option on non-rooted Android (FUSE rejects them).

### Virtual-app launch splash: white flash FIXED (2026-11-21, device-verified)
- The "Firefox opens all white" complaint was NOT Firefox: BlackBox's own
  `LauncherActivity` (custom icon+name splash shown while the virtual app
  cold-starts — Gecko-over-Tor takes 30-40s, so it is on screen the whole
  time) was `Theme.AppCompat.Light` + hardcoded white/black in
  `activity_launcher.xml`. Fix: `LauncherTheme` → DayNight, layout colors →
  theme attrs, and `LauncherActivity` now extends **AppCompatActivity** so
  DayNight follows our `ThemePrefs` night-mode choice (not just the system
  toggle). Verified sequence on device: dark splash → brief black window
  handoff (stub window is `fmt=TRANSLUCENT` pre-Gecko-paint — black is fine)
  → Firefox dark home. Note the splash shows the VIRTUAL app's real
  icon/label (BActivityManager PackageInfo), so icon/label were always right;
  only the backdrop was wrong.

### Tunnel settings UI + Material 3 migration — VERIFIED on device (2026-11-21)
- **User's standing UI decision:** the app UI moves to Material 3 (Material
  Components XML, current version) — not Compose. `Theme.BlackBox` parent is
  now `Theme.Material3.Light.NoActionBar`; full M3 color-role set defined in
  colors.xml as a neutral "graphite" scheme derived from the brand #3F3F3F
  (incl. the surfaceContainer roles). Only themes.xml had referenced M2-only
  attrs — no layout did, so the swap was contained. Verified on the Xiaomi:
  main/fake-location/settings screens, M3 popup menus and switches render
  correctly; the afollestad `MaterialDialog` (M2-era lib) still renders under
  M3 (M2 look — replace with M3 dialogs gradually); `colorPrimaryVariant`/
  `colorSecondaryVariant` are gone from the theme (status bar uses the brand
  color directly).
- **New screen: `view/tunnel/TunnelActivity`** ("Network Tunnel" in the main
  overflow menu, acts on the current profile): radio selector
  Direct/Tor/Custom-proxy + outlined URL field (enabled only for custom).
  Saves `tunnel.json` via **`TunnelStore.set()`** (Bcore): atomic
  tmp+fsync+rename, `mkdirs` for never-launched profiles. Custom URLs are
  validated with the EXACT parser the tunnel uses at start
  (`SingBoxTunnel.parseProxyUrl` made public via
  `TunnelConfig.proxyUrlError()`) — the form can never accept a URL that
  would only fail later as a dead bridge. Config is rebuilt with
  `withMode().withCustomProxyUrl()` on top of the stored one so
  UI-invisible fields survive.
- Apply semantics: TunnelManager re-reads tunnel.json per process start, so
  a saved change takes effect on the profile's next COLD app start (toast
  says so; matches every other profile setting).
- Device-verified round-trip: read pre-fill (TOR), inline error on empty
  custom URL, save CUSTOM → file contents checked via run-as → reload
  pre-fills → restored TOR. MIUI input-text gotcha again: verify typed URLs
  with a screenshot; keyboard covered Save once (position changes when IME
  opens).

### Null-VPN leak guard (`LeakGuardService` + `GuardHook`) — VERIFIED on device (2026-11-19/20)
- Verified end-to-end (profile 0 TOR): guard armed (`tun0` 10.114.0.1 + fd00::1), tor binder
  attached, ORCONNs bypass capture via protect(), funnel exit `185.220.101.14` vs real
  `88.237.x`; FULL LIFECYCLE re-verified 2026-11-20 00:25 — arm → protect → exit IP →
  virtual-app stop → 30 s idle timer → `leak guard released` → guard+tor processes gone,
  no orphans. Three bugs found and fixed during those tests:
  1. **`VpnCommonProxy.establishVpn` rewrote EVERY establishVpn — including the host's own**
     (the binder hooks are installed in host processes too) — to component `ProxyVpnService`,
     which the system then rejected. Fixed: hook passes through when
     `BActivityThread.getAppPackageName()` is null (no virtual app bound = host process).
     Any future host-side binder feature must expect this same host-process-hook trap.
  2. **Guard binder handoff (two layers):** must pass the **IGuard interface object**, not
     `asBinder()` (modern AIDL Stub.Proxy doesn't extend Binder; asBinder() = raw BinderProxy
     with no `protectFd`), and the native ParcelFileDescriptor must be built via **public
     static `adoptFd(int)`** (PFD's `(I)` ctor is @hide → GetMethodID null → the old code
     mislabeled THAT as "protectFd method not found"). adoptFd steals ownership, so native
     dup()s the socket fd first and closes the dup on any failure path.
  3. **`stopService` never tears the guard down**: while the VPN network is up, the system
     holds its own BIND_AUTO_CREATE binding on the service (dumpsys: `startRequested=false`
     + alive + `act=android.net.VpnService CREATE` binding) — an un-started-but-still-bound
     service never gets `onDestroy`, so the tun would never close and the binding never
     drops (deadlock: destroy needs close, close needs destroy). Fixed like PhantomTorService's
     "stop = process death" pattern: `release()` sends an explicit `ACTION_STOP` start intent;
     the service closes the tun, stopSelf()s and `killProcess()`es itself — bindings cannot
     hold back a kill. Any future VpnService here must use the same stop path.
- Product decision (user, 2026-11-20): the VPN icon is an accepted cost of TOR mode —
  QUIC/raw-UDP escapes cannot be closed at the tunnel layer (packets never reach the funnel;
  Tor carries no UDP anyway), the guard is the containment net, hooks stay the transport.
  Firefox's user.js keeps http3 off anyway (belt-and-braces: avoids h3-timeout stall while
  armed, and NONE/CUSTOM modes still have no QUIC cover).
- Purpose: while a TOR profile runs, every packet leaving the host uid that did not enter the
  profile's SOCKS port (QUIC-via-Gecko class, forgotten code paths) is captured by a null
  VpnService tunnel and dropped. Capture is EXCLUSIVE and uid-scoped:
  `setBlocking(true) + addAllowedApplication(own pkg)`. **Without those two a VpnService
  captures the WHOLE DEVICE, not just our uid — first version of open() had exactly that bug.**
  Loopback (our SOCKS funnel) is never captured; DNS via netd runs as root uid → unaffected
  (the standing "invisible DNS" non-goal is unchanged).
- Components: `LeakGuardService` (VpnService; own process `:leak_guard`; default route + drain
  thread = null sink), `IGuard.aidl` + `cpp/Hook/GuardHook.cpp` (libc `socket()` hook,
  installed ONLY in `:phantom_tor` via `NativeCore.enableTorGuard`; every new AF_INET socket
  is shipped as a ParcelFileDescriptor over binder to the guard process, which calls
  `VpnService.protect(fd.getFd())` — a Binder-transferred PFD is a dup of the SAME socket, so
  protecting the receiver's copy marks tor's ORCONN and it bypasses capture). Without that
  round-trip the guard eats tor itself (same uid). JNI entries: `setGuardBinder`/
  `enableTorGuard` (BoxCore.cpp). `onBind` MUST hand `super.onBind()` to the
  `android.net.VpnService` action (system management/onRevoke) and only return the IGuard
  stub to same-uid helpers.
- Lifecycle = `TunnelManager.evaluateGuard()`: arms only while the running profile set is
  PURE TOR. NONE disarms it (direct-by-design); **CUSTOM_PROXY also disarms it** — sing-box's
  upstream hop is dialed from our own `:black` uid and Go dials raw syscalls (not libc), so
  that socket cannot be protect()ed: guard up would kill every CUSTOM tunnel. One shared uid
  means any NONE/CUSTOM straggler disables the guard for all (TODO(multi-profile) per-uid).
- Constraints discovered: SDK stubs have NO `protect(FileDescriptor)` overload — only
  int/Socket/DatagramSocket; `ParcelFileDescriptor.getFd()` is API 30+ → guard refuses to arm
  below Android 11 (an arm without a working tor bypass would starve the daemon, worse than
  no guard). First use needs ONE user consent tap (system dialog launched from the service —
  background-activity launch only works because BlackBox holds SYSTEM_ALERT_WINDOW; consent
  persists afterwards).
- Manifest: **exactly ONE VpnService-intent-filter service per package** — Android 12's
  consent resolver (VpnUtils.getVpnInfo) fails when multiple services match the action.
  Upstream `ProxyVpnService`'s intent-filter + BIND_VPN_SERVICE permission were REMOVED for
  this (its `ClientConfiguration.useVpnNetwork` switch is never set → dead path);
  `LeakGuardService` is now the package's only VPN service (`exported=true` +
  BIND_VPN_SERVICE = the standard pattern; same-uid binds pass the permission check).
- Startup race handled: PhantomTorService binds the guard with flags=0 (never auto-create —
  TunnelManager owns the lifecycle; bindService into a not-yet-running service returns FALSE
  silently and nothing retries → own 3 s retry loop), and the tor thread waits up to 3 s for
  binder attach before starting tor (unprotected early ORCONNs would otherwise get dropped).
- Known Stage-A trade-offs (deliberate, in code comments): while armed, the launcher UI's own
  traffic (osmdroid map tiles!) also dies — same uid; DNS-over-VPN (Stage B) not done; no
  settings UI for the consent/always-on pointer yet; MIUI screen-off kill of `:leak_guard`
  joins the existing `:black` heartbeat TODO (guard dying silently = all virtual traffic
  drops, the loudest possible failure — watch it first in the field).

### Per-profile language/locale spoofing (`LocaleSpoofer`) — VERIFIED on device (2026-11-19)
- `SpoofConfig` **v6** adds `prefLanguage` (BCP-47, default `en`); `spoofLocale()` combines it
  with the map-picked country (an explicit region in the tag like `de-DE` overrides the catalog
  country; null = region deliberately unset → apps keep the real locale, by design).
- Wiring: `BActivityThread.handleBindApplication` (before makeApplication), `HCallbackProxy`
  (every `EXECUTE_TRANSACTION` + any message whose `msg.obj` is a raw `Configuration`), and the
  pre-S launch path. Every layer below was a REAL leak first — the app re-stamps the real
  locale from multiple directions; all fixed, Instagram login screen confirmed in English
  (phone is Turkish, `tr_TR` real locale).
- Leak sources found the hard way, in order:
  1. bind-time Configuration sweep (`mConfiguration`, `reqConfig/curConfig`,
     `ResourcesManager.mSystemConfig`, cached `ResourcesImpl`s) — necessary but not sufficient.
  2. ClientTransaction items carry real-locale Configurations (launch + config-change).
  3. ActivityThread REVERTS `Locale.setDefault()` during launch handling (logcat
     `default locale reverted` WARNs are expected) → `assertDefaultLocale()` re-asserts per msg.
  4. **WindowManagerService pushes the window's real config** (real `tr_TR` + real SIM
     `286mcc3mnc` — see `dumpsys window` `mFullConfiguration`) into ViewRootImpl →
     ResourcesManager *outside any mH message* (not hookable via the Handler callback). Only
     in-process repair: `Resources.updateConfiguration` (public/deprecated) on live Resources —
     the session-Proxy on `WindowManagerGlobal.sWindowSession` is kept but turned out NOT to be
     the delivery path on Android 12. Transaction-triggered repair alone is not enough: the
     LAST WMS push lands after the last transaction and a quiescent screen never delivers
     another → tick loop (500 ms × 240 after bind; later real changes all ride transactions).
  5. **`Resources.getSystem()` is `ResourcesManager.mSystemImpl` — a separate object built at
     zygote pre-load with the REAL locale, NOT in `mResourceImpls`** (the bind sweep missed it;
     fixed by `forceResources(Resources.getSystem())` at bind). This was Instagram's actual
     "device language": the Bloks login UI is SERVER-rendered from the `ig_ui_locale` header
     computed at Application-init from system Resources — only fixing systemRes at bind time
     flipped it (full app-data wipe changed nothing; a stale cached setting was NOT the cause).
  6. Native: `NativeCore.setProcLocale` (BoxCore.cpp) sets `setlocale(LC_ALL)` + `LC_ALL` env +
     `tzset()` — Bionic only ships `C`/`C.UTF-8`/`en_US.UTF-8` locale data; non-en_US targets
     silently fall back to `en_US.UTF-8` (`TODO` per-language data, better than leaking `tr`).
- **Debug tool: `dumpLocaleSnapshot()`** prints `PROBE` lines ~6 s post-bind per virtual process
  covering every source (default/localeList/adjusted/systemRes/appRes/actRes/mConfig/userProps/
  nativeProps). It located this whole chain. TEMP — remove (or gate behind a marker file) before
  release. Methodology lesson (user's idea): don't try to inspect the app's encrypted API calls —
  probe the in-process values that BUILD those headers; the virtual process is under our control.
- Test hygiene for language changes: language changes only take effect on a COLD process start
  (force-stop the virtual app), and apps with server-driven UI (IG/Bloks) need fresh requests —
  clearing `cache/` alone was insufficient history-wise; a full app-data wipe was the clean test.
- Remaining known gaps: Java `user.language`/`user.region` System properties are read-only
  snapshots from Android 11+ (`setProperty` is ignored — probe shows `tr/TR`); native ICU default
  (`uloc_getDefault`) may still cache the pre-zygote locale for C++ intl code (not yet measured —
  next suspect if some other app still leaks, would need `uloc_setDefault` via xdl); WMS-side
  window config stays the real locale (only visible via dumpsys/root, not readable from the app).
- Related uncommitted change in the same working tree: `IPackageManagerProxy` fake-vending
  PackageInfo demoted to fallback-only (virtual-PM result wins when GMS is really installed,
  since the fake has no signatures for signature-checking apps).

## Deprioritized / not started (in order roughly discussed)

- **GAID (advertising ID) / Widevine DRM ID spoofing.** Reasoned (not yet
  empirically measured — a device-info app on this phone doesn't expose a
  GAID field, likely due to Play policy changes) to probably be a real leak:
  Android's advertising ID is device-wide by design, and the motor's
  `GmsProxy` only patches the calling package name on `getService()`, it
  doesn't touch the ad-ID service itself (and `DeviceIdProxy` is dead code,
  same pattern as the old `AndroidIdProxy`). User explicitly chose to
  deprioritize this below the network layer. If picked back up: the ad-ID
  request goes through a `bindService` call, not a content-provider call,
  so it needs a different hook point than the Settings-provider trick used
  for `android_id` — look at `IActivityManagerProxy`'s `bindService` handling
  first.
- **Profile picker ("TikTok 1/2/3" style menu) / richer settings screens.**
  The tunnel-mode picker is DONE (see "Tunnel settings UI" above, built on
  the new Material 3 theme — the UI direction changed from "add Compose" to
  "Material 3 XML" per the user, 2026-11-21). Still open: the "..." menu
  that will eventually expose the opt-in proxy-list link, and restyling the
  older screens' remaining M2-look parts (MaterialDialog usages).
- **Xposed-style module runner.** Investigated and deprioritized: confirmed
  the motor only *hides* Xposed traces (`NativeCore.hideXposed()`,
  `StackTraceFilter`, `AntiDetection.cpp`) and has zero module-loading code
  (`BEnvironment.getXPModuleConf()` path exists but nothing reads/writes it
  meaningfully). Would need a Java hook library (LSPlant was the candidate)
  added from scratch. No urgency.
- **Map UI redesign** (a nicer, more "Google Maps-ish" look for the fake
  location picker) — purely cosmetic, deferred until functional work is
  further along. Current map is plain osmdroid with a default pin.

## Flagged-but-unverified facts (search for `TODO verify` / `TODO` in code)

- ~~`DeviceCatalog`'s Pixel 6 values~~ — RESOLVED 2026-12-09: every field of
  all four templates (build IDs, dates, SDK, incrementals, board, device,
  model, brand, fingerprint shape) verified against Google's own factory
  images on dl.google.com (values read from the system/vendor build.prop
  inside `oriole-*-factory-*.zip` via HTTP-range extraction; build IDs/dates
  cross-checked with the official build-numbers page). Only `ro.hardware`
  remains indirect: it's bootloader-supplied (androidboot.hardware), and the
  bootloader's board table contains "oriole".
- IMEI TAC (first 8 digits) is fully random, not tied to any real device
  model's registered TAC — a future improvement once the device catalog
  grows.
