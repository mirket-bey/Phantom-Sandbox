First public release.

**What it is** — a non-root app sandbox with a per-profile privacy layer: run other APKs inside the app, each profile with its own device identity, SIM region, language & time zone, fake location, and network tunnel (built-in Tor or your own SOCKS5/HTTP proxy). Full details in the README.

**Install** — pick the APK for your phone:
- `arm64-v8a` — almost every phone sold since ~2017 (Pixel, Samsung, Xiaomi, …)
- `armeabi-v7a` — older 32-bit devices
- `universal` — both ABIs, use if unsure (bigger)

**Verify** (the sha256 of each shipped asset):
```
cac7a036f386fbb282a2ce98710cb9a615a40602950e44620ab123188bc7e78d  PhantomSandbox_1.0.0_arm64-v8a-release.apk
406b9b729d2b36a3233517ced50cf20d3140d2b26ca62f84d1afe5a60b2019f9  PhantomSandbox_1.0.0_armeabi-v7a-release.apk
5cb0b55a17b21cc2f904bf1903ebc1412276f001bab8659e1c0fcece15377da9  PhantomSandbox_1.0.0_universal-release.apk
```

**Notes**
- Targeting Android 7.0 (API 24) and up.
- Tor is embedded (tor 0.4.9.18) — Tor mode shows a VPN key icon by design; it is a leak guard, not a system VPN.
- A privacy/testing tool: use it on apps you own or may test, and respect the law where you live (see the README fair-use note).
