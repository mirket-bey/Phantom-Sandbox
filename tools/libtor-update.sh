#!/usr/bin/env bash
# Refresh the vendored Tor binary + geoip assets from the official upstream.
#
# Upstream: Guardian Project's tor-android, published to Maven Central as
# info.guardianproject:tor-android (the same artifact the tor-android README
# points at). We vendor:
#   jni/arm64-v8a/libtor.so   -> Bcore/src/main/jniLibs/arm64-v8a/libtor.so
#   jni/armeabi-v7a/libtor.so -> Bcore/src/main/jniLibs/armeabi-v7a/libtor.so
#   res/raw/geoip|geoip6      -> Bcore/src/main/assets/tor/
# (The geoip files must come from the SAME artifact as the binaries — the
# binary's compiled-in geoip paths point at the build machine, so our torrc
# always passes explicit GeoIPFile/GeoIPv6File; version-skewed geoip files are
# a silent exit-filter footgun, see CLAUDE.md "geoip trap".)
#
# Verification performed here (all must pass before anything is replaced):
#   1. sha512 of the AAR matches Maven Central's published .sha512 file.
#   2. The AAR's detached GPG signature is valid for the Guardian Project
#      release key (fingerprint below).
#   3. The extracted binaries export Tor's embedding API (tor_run_main +
#      tor_main_configuration_{new,set_command_line,free}) — the exact symbols
#      Bcore/src/main/cpp/Tor/PhantomTor.c resolves with dlsym().
#   4. The binaries target Android >= our minSdk (24) for both ABIs.
#
# Usage:
#   tools/libtor-update.sh <version>          # e.g. 0.4.9.18.1
#   tools/libtor-update.sh --list             # newest published versions
# After a successful run: update the sha256 records + version note in
# CLAUDE.md ("Tor library choice"), rebuild with the no-build-cache sequence
# (:Bcore:clean -> :app:assembleDebug --no-build-cache --rerun-tasks) and test
# tor bootstrap on a real device before committing.
set -euo pipefail

GROUP_PATH="info/guardianproject/tor-android"
BASE="https://repo1.maven.org/maven2/${GROUP_PATH}"
# Guardian Project release key (Nathan of Guardian). Import on demand:
#   gpg --keyserver keyserver.ubuntu.com --recv-keys A801183E69B37AA9
SIGNER_FPR="BBE20FD6DA48A3DD4CC7DF41A801183E69B37AA9"
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

die() { echo "ABORT: $*" >&2; exit 1; }

case "${1:-}" in
    --list)
        curl -s "${BASE}/maven-metadata.xml" | grep -oP '(?<=<version>)[^<]+' | tail -12
        exit 0 ;;
    "")
        die "usage: $0 <version>   (see $0 --list)" ;;
esac
VER="$1"
AAR="tor-android-${VER}.aar"
WORK="$(mktemp -d /tmp/libtor-update.XXXXXX)"
trap 'rm -rf "$WORK"' EXIT

echo "==> fetching ${AAR} (+ checksum + signature)"
curl -fsSLO --output-dir "$WORK" "${BASE}/${VER}/${AAR}"
curl -fsSLO --output-dir "$WORK" "${BASE}/${VER}/${AAR}.sha512"
curl -fsSLO --output-dir "$WORK" "${BASE}/${VER}/${AAR}.asc"

echo "==> [1/4] sha512 against Maven Central's published checksum"
# Maven's .sha512 holds only the bare hash; rebuild the "hash  file" format.
(cd "$WORK" && printf '%s  %s\n' "$(cat "${AAR}.sha512" | tr -d '[:space:]')" "$AAR" | sha512sum -c -) \
    || die "checksum mismatch"

echo "==> [2/4] GPG signature for the Guardian Project release key"
if ! gpg --list-keys "$SIGNER_FPR" >/dev/null 2>&1; then
    echo "    importing signer key ${SIGNER_FPR: -16}..."
    gpg --quiet --keyserver keyserver.ubuntu.com --recv-keys "$SIGNER_FPR" \
        || die "could not import signer key; import it manually"
fi
gpg --quiet --verify "$WORK/${AAR}.asc" "$WORK/${AAR}" 2>&1 \
    | grep -q "Good signature" || die "bad signature"
gpg --quiet --status-fd 1 --verify "$WORK/${AAR}.asc" "$WORK/${AAR}" 2>/dev/null \
    | grep -q "VALIDSIG ${SIGNER_FPR}" \
    || die "signature is good but NOT from the expected Guardian release key"

echo "==> extracting the two ABIs + geoip files"
unzip -oq "$WORK/$AAR" -d "$WORK/aar" \
    'jni/arm64-v8a/libtor.so' 'jni/armeabi-v7a/libtor.so' 'res/raw/geoip' 'res/raw/geoip6'
for f in jni/arm64-v8a/libtor.so jni/armeabi-v7a/libtor.so res/raw/geoip res/raw/geoip6; do
    [ -f "$WORK/aar/$f" ] || die "AAR missing $f"
done

echo "==> [3/4] embedding API symbols (nm)"
for abi in arm64-v8a armeabi-v7a; do
    nm -D "$WORK/aar/jni/$abi/libtor.so" > "$WORK/$abi.syms" || die "nm failed for $abi"
    for sym in tor_run_main tor_main_configuration_new \
               tor_main_configuration_set_command_line tor_main_configuration_free; do
        grep -q " T $sym\$" "$WORK/$abi.syms" || die "$abi missing symbol $sym"
    done
done

echo "==> [4/4] minSdk compatibility (Android ident note, both ABIs)"
for abi in arm64-v8a armeabi-v7a; do
    # the note's data starts with a little-endian u32 minSdkVersion
    API=$(readelf -n "$WORK/aar/jni/$abi/libtor.so" 2>/dev/null \
          | grep -oP 'description data: \K[0-9a-f]{2}( [0-9a-f]{2}){3}' | head -1 \
          | awk '{print strtonum("0x" $4 $3 $2 $1)}')
    [ -n "$API" ] || die "no android ident note for $abi"
    [ "$API" -le 24 ] || die "$abi needs API $API > our minSdk 24"
    echo "    $abi minSdkVersion=$API"
done

echo "==> tor version inside the binaries:"
strings -a "$WORK/aar/jni/arm64-v8a/libtor.so" | grep -m1 -E '^0\.4\.[0-9]+\.[0-9]+$' || true

echo "==> replacing vendored files"
cp "$WORK/aar/jni/arm64-v8a/libtor.so"   "$REPO_ROOT/Bcore/src/main/jniLibs/arm64-v8a/libtor.so"
cp "$WORK/aar/jni/armeabi-v7a/libtor.so" "$REPO_ROOT/Bcore/src/main/jniLibs/armeabi-v7a/libtor.so"
cp "$WORK/aar/res/raw/geoip"             "$REPO_ROOT/Bcore/src/main/assets/tor/geoip"
cp "$WORK/aar/res/raw/geoip6"            "$REPO_ROOT/Bcore/src/main/assets/tor/geoip6"

echo "==> done. NEW SHA256s (record these in CLAUDE.md 'Tor library choice'):"
sha256sum "$REPO_ROOT"/Bcore/src/main/jniLibs/*/libtor.so \
          "$REPO_ROOT"/Bcore/src/main/assets/tor/geoip*
echo "==> next: ./gradlew :Bcore:clean && ./gradlew :app:assembleDebug --no-build-cache --rerun-tasks"
echo "          then device-test tor bootstrap before committing."
