**Changelog since v1.0.0**

- New launcher icon: the phantom mascot — a glassy ghost rising out of a glass sandbox box.
- No other changes.

**Install** — pick the APK for your phone:
- `arm64-v8a` — almost every phone sold since ~2017 (Pixel, Samsung, Xiaomi, …)
- `armeabi-v7a` — older 32-bit devices
- `universal` — both ABIs, use if unsure (bigger)

**Verify** (sha256 of each shipped asset):
```
31830f4c2ab767fccf944aa28135eb6eb268131a50315b6bb2478aff460f567b  PhantomSandbox_1.0.1_arm64-v8a-release.apk
756cea37b7670a772507252fdd42c0e3e3c4ac942518adce8e1979ab6b1c4602  PhantomSandbox_1.0.1_armeabi-v7a-release.apk
aea48130ef493230dafa0b977c0aa5d30d7c5d16acda103ff5e7c59afdd5f463  PhantomSandbox_1.0.1_universal-release.apk
```

**Notes**
- Updatable over a v1.0.0 install (same release signing key).
- Targeting Android 7.0 (API 24) and up. Tor mode shows a VPN key icon by design; it is a leak guard, not a system VPN.
- A privacy/testing tool: use it on apps you own or may test, and respect the law where you live (README fair-use note).
