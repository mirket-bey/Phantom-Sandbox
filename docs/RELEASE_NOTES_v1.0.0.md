First public release.

**What it is** — a non-root app sandbox with a per-profile privacy layer: run other APKs inside the app, each profile with its own device identity, SIM region, language & time zone, fake location, and network tunnel (built-in Tor or your own SOCKS5/HTTP proxy). Full details in the README.

**Install** — pick the APK for your phone:
- `arm64-v8a` — almost every phone sold since ~2017 (Pixel, Samsung, Xiaomi, …)
- `armeabi-v7a` — older 32-bit devices
- `universal` — both ABIs, use if unsure (bigger)

**Verify** (the sha256 of each shipped asset):
```
db1e709a1f103342e1b89a15437545637aa42942c978736f4b5d863cd2e23e6b  PhantomSandbox_1.0.0_arm64-v8a-release.apk
95bcd1ed2d78341c1da8173b2cbd80ca55a5520b275e2081b7dfe42e5c574727  PhantomSandbox_1.0.0_armeabi-v7a-release.apk
3c6f1df8cb57662522f80603c402f8433a556f5db4e80b07f4eab792819be5fe  PhantomSandbox_1.0.0_universal-release.apk
```

**Notes**
- Targeting Android 7.0 (API 24) and up.
- Tor is embedded (tor 0.4.9.18) — Tor mode shows a VPN key icon by design; it is a leak guard, not a system VPN.
- A privacy/testing tool: use it on apps you own or may test, and respect the law where you live (see the README fair-use note).
