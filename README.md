<div align="center">

<img src="docs/phantom-icon-masked.png" alt="Phantom Sandbox logo" width="120"/>

# 【 Phantom Sandbox 】

**Non-root app sandbox + per-profile privacy layer for Android.**

Runs other APKs *inside itself* (user-space virtualization — no root, no
Zygisk, no Xposed), and gives every virtual profile its own device identity,
SIM region, language & time zone, fake location and network tunnel —
including a built-in **Tor** exit.

[![License](https://img.shields.io/badge/license-Apache--2.0-8b5cf6?style=for-the-badge&logo=apache&logoColor=D9E0EE&labelColor=1E1B2E)](LICENSE)
![Android](https://img.shields.io/badge/min%20Android-7.0%20(API%2024)-8b5cf6?style=for-the-badge&logo=android&logoColor=D9E0EE&labelColor=1E1B2E)
![Tor](https://img.shields.io/badge/tor-0.4.9.18-8b5cf6?style=for-the-badge&logo=torproject&logoColor=D9E0EE&labelColor=1E1B2E)
![Last commit](https://img.shields.io/github/last-commit/mirket-bey/Phantom-Sandbox?style=for-the-badge&color=8b5cf6&logo=git&logoColor=D9E0EE&labelColor=1E1B2E)
![Repo size](https://img.shields.io/github/repo-size/mirket-bey/Phantom-Sandbox?style=for-the-badge&label=SIZE&color=8b5cf6&logoColor=D9E0EE&labelColor=1E1B2E)
![Stars](https://img.shields.io/github/stars/mirket-bey/Phantom-Sandbox?style=for-the-badge&color=8b5cf6&logo=andela&logoColor=D9E0EE&labelColor=1E1B2E)

*Forked from [BlackBox](https://github.com/ALEX5402/NewBlackbox) (Apache-2.0), rebuilt network stack, Compose/Material 3 UI.*

</div>

## • download •

Grab the latest signed APKs from [**Releases**](https://github.com/mirket-bey/Phantom-Sandbox/releases) —
pick `arm64-v8a` (nearly every modern phone), `armeabi-v7a` (older 32-bit devices) or
`universal` (both, bigger). Each release lists sha256 checksums, or skip the download
entirely and [build it yourself](#-building-).

## • screenshots •

<table>
  <tr>
    <td align="center" width="25%"><img src="docs/screenshots/home.png" alt="home — per-profile app grids"/></td>
    <td align="center" width="25%"><img src="docs/screenshots/settings.png" alt="user defaults screen"/></td>
    <td align="center" width="25%"><img src="docs/screenshots/appearance.png" alt="appearance — generated palettes & dark mode"/></td>
    <td align="center" width="25%"><img src="docs/screenshots/locale.png" alt="language & region picker"/></td>
  </tr>
  <tr>
    <td align="center">home · per-profile grids</td>
    <td align="center">settings hub</td>
    <td align="center">appearance · Material You</td>
    <td align="center">language &amp; region cascade</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/tunnel.png" alt="network tunnel modes"/></td>
    <td align="center"><img src="docs/screenshots/map.png" alt="fake location map picker"/></td>
    <td align="center"><img src="docs/screenshots/sheet.png" alt="per-app actions sheet"/></td>
    <td align="center"><img src="docs/screenshots/logs.png" alt="in-app log console"/></td>
  </tr>
  <tr>
    <td align="center">network tunnel · Tor / proxy</td>
    <td align="center">fake location · drop-a-pin</td>
    <td align="center">per-app actions</td>
    <td align="center">log console</td>
  </tr>
</table>

## • features •

**Sandboxing**
- Install and run apps inside the app — multiple instances of the same app,
  each in its own profile, with its own data dirs (`Android/data`, media and
  obb redirection included).
- Every virtual app runs under the host uid with cmdline/`/proc` names of the
  virtual package; process lifecycle, launch and IPC go through the engine.

**Per-profile identity**
- Stable generated `androidId`, IMEI/MEID (valid check digits), serial, and a
  **real device template** (Pixel 6 builds matched to the actual SDK level of
  the host — never a template that contradicts `Build.VERSION.SDK_INT`; every
  catalog value verified against Google's factory images).
- Spoofed at every layer apps can read: `android.os.Build.*`, the native
  property table (hooked `__system_property_*`), telephony
  (`getDeviceId`/IMSI…), `Settings.Secure/Global` (android_id, device and
  Bluetooth name) — Java and native always agree on the same persona.

**Region, language & location**
- Country picker on the map drives SIM MCC/MNC (verified carrier codes), time
  zone and locale; a three-ring **language/region cascade** lets each app
  override the profile choice, which overrides the system default.
- `LocaleSpoofer` fixes every leak path found on device — bind-time
  configurations, ClientTransactions, WMS config pushes, even
  `Resources.getSystem()`.
- Stable fake GPS near the chosen region with realistic drift, accuracy and
  satellite telemetry; GNSS side channels (NMEA, measurement/antenna
  listeners) are swallowed while fake location is active.

**Network tunnel (per profile)**
- Three modes: **Direct**, **Tor** (embedded tor daemon in its own process,
  circuits capped deliberately low), **custom SOCKS5/HTTP proxy** — all
  served by an in-process **sing-box** (`libbox`) instance per profile.
- Native `connect()`/`getaddrinfo`/`sendmsg` hooks in every virtual app
  process move its traffic into the profile's SOCKS port, with fake-IP DNS at
  three levels (in-process resolver, Java `android_getaddrinfofornet`, raw
  UDP/53 fake-DNS responder) — queries never reach the network un-tunneled.
- **Null-VPN leak guard:** while a Tor profile runs, anything leaving the uid
  that bypassed the funnel (QUIC etc.) is captured by an exclusive uid-scoped
  `VpnService` and dropped. The VPN key icon is visible by design.
- Tunnels auto-start when a profile's first process launches and shut down
  ~30 s after the last one exits.

**App**
- Jetpack Compose + Material 3 (Material You / dynamic color, five generated
  base palettes, full dark mode), per-profile launch-steps overlay, running
  apps sheet with per-app stop, in-app log console, six selectable loading
  animations.
- First-run **setup wizard**: pick the default tunnel mode, theme, region /
  language and default fake spot before the home screen opens (one tap to
  skip, everything editable later).
- Per-app **App settings** hub: long-press an app → its own screen, where
  every row states which ring currently answers — fake location
  (own point / follow default / real), language & region override with jumps
  down to profile and system rings, the profile's tunnel mode, clear data.

## • fair use •

> [!WARNING]
> This is a **privacy, research and testing tool**. Use it on apps you own or
> have permission to test, and respect the terms of service you agree to and
> the law where you live. It is explicitly **not** intended for bypassing age
> verification or jurisdiction-based legal gates.

> [!NOTE]
> Sandbox/anti-tamper systems can detect virtualization — assume it *is*
> detectable by design. No warranty of any kind.

## • building •

<details>
<summary><b>Requirements</b></summary>

- Android SDK with platform `android-37.1`, NDK r29
- JDK 17, Go ≥ 1.25 + `sagernet/gomobile` v0.1.13 — **only** for step 1
  (`libbox`)
</details>

<details>
<summary><b>1 · Build <code>libbox.aar</code></b> (sing-box's Go library, slim-tag)</summary>

`libbox.aar` is **not** checked in — build it once from
[sing-box](https://github.com/SagerNet/sing-box) `v1.14.4`
(with `JAVA_HOME` on JDK 17 and `CGO_LDFLAGS_ALLOW='-l:.*'` set):

```bash
gomobile bind -v -o libbox/libbox.aar -target android -androidapi 24 \
  -javapkg=io.nekohasekai -libname=box -trimpath -buildvcs=false \
  -ldflags "-X github.com/sagernet/sing-box/constant.Version=1.14.4 \
    -X runtime.godebugDefault=multipathtcp=0,tlssha1=1 -checklinkname=0 -s -w -buildid=" \
  -tags "with_utls,badlinkname,tfogo_checklinkname0" ./experimental/libbox
```
</details>

<details>
<summary><b>2 · <code>libtor.so</code></b> — vendored; refresh with one command</summary>

Tor ships as a **prebuilt binary** from Guardian Project's
[`tor-android`](https://github.com/guardianproject/tor-android) published to
Maven Central (`info.guardianproject:tor-android`) — we vendor the `libtor.so`
for both ABIs and the matching `geoip`/`geoip6` files under
`Bcore/src/main/`.

To refresh or re-verify the vendored copies (sha512 against Maven Central,
detached GPG signature against the Guardian release key, embedding-API symbol
check, minSdk check), then print the new sha256s for `CLAUDE.md`:

```bash
tools/libtor-update.sh --list     # newest published versions
tools/libtor-update.sh 0.4.9.18.1 # verify + vendor this version
```

Afterwards rebuild with the cache-nuke sequence (see below) and device-test
tor bootstrap before committing.
</details>

<details>
<summary><b>3 · Build the app</b></summary>

```bash
./gradlew :app:assembleDebug
```

APKs land in `app/build/outputs/apk/debug/` (arm64-v8a / armeabi-v7a splits).

> After changing C++ code or anything under `jniLibs`, the Gradle build cache
> can happily package a stale `.so` — use the safe sequence:
>
> ```bash
> ./gradlew :Bcore:clean
> ./gradlew :app:assembleDebug --no-build-cache --rerun-tasks
> ```
</details>

`targetSdk` is pinned to **28** on purpose — it is the W^X grandfather that
lets the engine exec virtual-app code; `compileSdk` is 37.x.

## • repository layout •

| Path | What's in it |
|---|---|
| `Bcore/` | the engine — Java + C++/Dobby hooks + vendored `libtor.so` |
| `app/` | the Compose / Material 3 UI |
| `libbox/` | wrapper module for the locally built sing-box AAR |
| `tools/` | maintenance scripts (`libtor-update.sh`) |
| `CLAUDE.md` | engineering log kept in sync with the code |

## • tor •

The **Tor** option in the tunnel is the real thing — tor 0.4.9.18 from the Guardian
Project's verified `tor-android` builds, running as a daemon inside the app with the
circuit count deliberately kept low.

Tor is not ours: it is free, open-source software by the
[Tor Project](https://www.torproject.org/), a non-profit that builds privacy tools for
everyone. Phantom Sandbox sends them nothing — but if your traffic benefits from their
network, consider supporting them:

- **[Donate](https://torproject.org/donate/)** — their servers and full-time developers run on donations
- **[Run a relay](https://community.torproject.org/relay/)** — an idle always-on machine with spare bandwidth is the most direct contribution
- **[Contribute](https://community.torproject.org/)** — development, translation, community support and outreach all need people

## • build it yourself •

You don't have to trust the prebuilt APKs under Releases. The whole app is source here:
follow the [Building](#-building-) section — same steps this repo builds from (slim
`libbox`, vendored `libtor`, plain Gradle) — and you get your own signed copy to install.
The Release notes publish sha256 for each asset so you can verify a download was not
altered in transit; a build you run yourself is the only one you never have to trust.

## • license •

Apache License 2.0 — see [LICENSE](LICENSE). Includes code from the original
BlackBox project (Copyright (c) its authors); modifications copyright (c) the
Phantom-Sandbox contributors.
