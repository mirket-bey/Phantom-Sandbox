# Phantom Sandbox

A **non-root app sandbox and privacy layer for Android**: it runs other APKs
inside itself (user-space virtualization, no root/Zygisk/Xposed), and gives
each virtual **profile** its own device identity, SIM region, language/time
zone, fake location and network tunnel — including a built-in **Tor** exit.

Forked from [BlackBox](https://github.com/ALEX5402/NewBlackbox) (Apache-2.0)
with a rebuilt network stack, a Jetpack Compose / Material 3 UI, and a spoof
layer engineered to be internally consistent (Java, native property table,
telephony, Settings provider, and locale all agree on the same persona).

> **Status:** active personal project. Engine + features are developed and
> verified on a real Android 12 device (Xiaomi Mi Note 10 Lite); other
> devices/ROMs — MIUI's aggressive process killing aside — are not
> systematically tested yet. No warranty of any kind.

## Screenshots

| Home (per-profile grids) | Settings | Map point picker | Log console |
|---|---|---|---|
| ![home](docs/screenshots/home.png) | ![settings](docs/screenshots/settings.png) | ![map](docs/screenshots/map.png) | ![logs](docs/screenshots/logs.png) |

## What it does

**Sandboxing**
- Install and run apps inside the app — multiple instances of the same app,
  each in its own profile, with its own data dirs (`Android/data`, media and
  obb redirection included).
- Every virtual app runs under the host uid with cmdline/`/proc` names of the
  virtual package; process lifecycle, launch and IPC go through the engine.

**Per-profile identity (`spoof.json`)**
- Stable generated `androidId`, IMEI/MEID (valid check digits), serial, and a
  **real device template** (Pixel 6 builds matched to the actual SDK level of
  the host — never a template that contradicts `Build.VERSION.SDK_INT`).
- Spoofed at every layer apps can read: `android.os.Build.*`, the native
  property table (via hooked `__system_property_*`), telephony
  (`getDeviceId`/IMSI…), `Settings.Secure/Global` (android_id, device and
  Bluetooth name).

**Region & location**
- Pick a country point on the map (osmdroid, Google-Maps-style drop-a-pin);
  the choice drives SIM MCC/MNC (verified carrier codes), time zone, locale
  (`LocaleSpoofer` fixes every leak path, including WMS config pushes and
  `Resources.getSystem()`), and a stable fake GPS position near the region
  with realistic drift/accuracy/satellite telemetry.
- GNSS side channels (NMEA, measurement/antenna listeners) are swallowed
  while fake location is active; Android 12's `registerLocationListener`
  path is hooked too — real GPS never leaks through.

**Network tunnel (per profile)**
- Three modes: **Direct**, **Tor** (embedded tor daemon in its own process,
  circuits capped deliberately low), **custom SOCKS5/HTTP proxy** — all
  served by an in-process **sing-box** (`libbox`) instance per profile.
- A native `connect()`/`getaddrinfo`/`sendmsg` hook layer in every virtual
  app process moves its traffic into the profile's SOCKS port — with
  fake-IP DNS (in-process, Java `android_getaddrinfofornet`, and a raw
  UDP/53 fake-DNS responder), so queries never reach the network un-tunneled.
- **Null-VPN leak guard:** while a Tor profile runs, anything leaving the
  uid that bypassed the funnel (QUIC etc.) is captured by an exclusive
  uid-scoped `VpnService` and dropped. The VPN key icon is visible by design.
- Tunnels auto-start when a profile's first process launches and shut down
  ~30 s after the last one exits.

**App**
- Jetpack Compose + Material 3 (Material You / dynamic color, five generated
  base palettes, full dark mode), per-profile launch steps overlay, running
  apps sheet with per-app stop, in-app log console (logcat drain with copy),
  six selectable loading animations.

## Fair use

This is a **privacy, research and testing tool**. Use it on apps you own or
have permission to test, and respect the terms of service you agree to and
the law where you live. It is explicitly **not** intended for bypassing age
verification or jurisdiction-based legal gates. Sandbox/anti-tamper systems
can detect virtualization — assume it's detectable by design.

## Building

Requirements: Android SDK (platform `android-37.1`), NDK r29, JDK 17 (only
for building `libbox`), Go ≥ 1.25 + `sagernet/gomobile` (only for `libbox`).

`libbox.aar` (sing-box's Go library, slim-tag build) is **not** checked in —
build it once from [sing-box](https://github.com/SagerNet/sing-box) `v1.14.4`:

```bash
gomobile bind -v -o libbox/libbox.aar -target android -androidapi 24 \
  -javapkg=io.nekohasekai -libname=box -trimpath -buildvcs=false \
  -ldflags "-X github.com/sagernet/sing-box/constant.Version=1.14.4 \
    -X runtime.godebugDefault=multipathtcp=0,tlssha1=1 -checklinkname=0 -s -w -buildid=" \
  -tags "with_utls,badlinkname,tfogo_checklinkname0" ./experimental/libbox
```

Then simply:

```bash
./gradlew :app:assembleDebug
```

APKs land in `app/build/outputs/apk/debug/` (arm64-v8a / armeabi-v7a splits).
`targetSdk` is pinned to 28 on purpose — it is the W^X grandfather that lets
the engine exec virtual-app code; `compileSdk` is 37.x.

## Repository layout

- `Bcore/` — the engine (Java + C++/Dobby hooks + vendored `libtor.so`)
- `app/` — the Compose UI
- `libbox/` — wrapper module for the locally built sing-box AAR
- `CLAUDE.md` — engineering log/notes kept in sync with the code

## License

Apache License 2.0 — see [LICENSE](LICENSE). Includes code from the original
BlackBox project (Copyright (c) its authors) and the BlackBox authors' work;
modifications copyright (c) the Phantom-Sandbox contributors.
