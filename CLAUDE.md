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
currently 100% the original View/XML UI (module `app`); Compose has not been
added yet (plan: add it alongside the XML UI, not a rewrite).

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
  never a template that would contradict `Build.VERSION.SDK_INT`. Board/
  hardware values and the incremental build numbers are flagged `TODO verify`
  — they came from memory / a single secondary source, not cross-checked
  against a real Pixel 6 `build.prop`.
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
  `adb shell run-as top.niunaijun.blackbox cat ./blackbox/data/user/<N>/spoof.json`.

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
  CUSTOM_PROXY=parsed proxy, TOR=currently falls back to direct w/ warning.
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
- Still TODO in this area: sing-box log capture (its own logs go to the
  CommandClient log stream, not logcat; crash file path above is the only
  current window), TOR outbound (tor-android), fallback proxy list
  (opt-in + warning, never default, per the standing rule), TunnelConfig
  write-side + settings UI, then the native `connect()`/`getaddrinfo()`
  hook that moves virtual-app traffic into the profile's port automatically.
    It builds **two** AARs: `libbox.aar` (androidapi 24) and `libbox-legacy.aar`
    (androidapi 21, no naive outbound) — project minSdk is 21, so both may be
    needed. NDK 29.0.13846066 works (script prefers 28.0.13004108 but falls
    back to `ANDROID_NDK_HOME`).
  - Note: in Claude Code's bash sessions `ANDROID_HOME` may still show
    `/opt/android-sdk`; harmless — sing-box's `build_shared.FindSDK()` falls
    back to `~/Android/Sdk` (which has `licenses/android-sdk-license`).
- After `libbox.aar` exists: add it as a local AAR dependency (likely a
  `flatDir` repo + `implementation` on the file, or a new Gradle module),
  design a per-profile SOCKS5 inbound (`127.0.0.1:<port per profile>`) with
  an outbound selected by `TunnelConfig.mode` (direct passthrough for `NONE`,
  a Tor-capable outbound once a Tor library is chosen for `TOR`, user-picked
  proxy for `CUSTOM_PROXY`), wire that into `TunnelManager.start()`/`stop()`,
  **then** (separate, later step) add the native `connect()`/`getaddrinfo()`
  hook that actually routes a virtual app's traffic into its profile's local
  port — sing-box running standalone has to work first.
- Tor library choice not yet made; `tor-android` (Guardian Project) was
  the leading candidate discussed (over Arti/Rust) but nothing's been added
  to Gradle yet.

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
- **Compose UI / profile picker ("TikTok 1/2/3" style menu) / settings
  screen** (including the future tunnel-mode picker and the "..." menu that
  will eventually expose the opt-in proxy-list link). Not started — current
  UI is still 100% the original XML/View BlackBox UI. Plan discussed: add
  Compose alongside it for new screens rather than rewriting everything.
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

- `DeviceCatalog`'s Pixel 6 "oriole" `board`/`hardware` values are from
  memory, not cross-checked against a real device's `build.prop`.
- The four Pixel 6 incremental build numbers came from a single secondary
  source (a conference slide deck), not Google's official factory images.
- IMEI TAC (first 8 digits) is fully random, not tied to any real device
  model's registered TAC — a future improvement once the device catalog
  grows.
