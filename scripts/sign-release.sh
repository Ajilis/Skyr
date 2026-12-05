#!/usr/bin/env bash
# Signs Skyr's release APK with the person's own key ($SKYR_KEYSTORE), the development key before it in a signing
# lineage (APK Signature Scheme v3 key rotation): a phone with a test build (signed with app/debug.keystore) updates
# to the release in place, its meetings and models kept. The development key can't sign an update over it afterwards
# (it is given no rollback right), so test builds no longer install over a release.
#
#   SKYR_KEYSTORE=… SKYR_KEYSTORE_PASSWORD=… SKYR_KEY_ALIAS=… [SKYR_KEY_PASSWORD=…] scripts/sign-release.sh in.apk out.apk
set -euo pipefail

in="$1"
out="$2"
: "${SKYR_KEYSTORE:?the release keystore file}"
: "${SKYR_KEYSTORE_PASSWORD:?the keystore password}"
: "${SKYR_KEY_ALIAS:?the key alias}"
# a key without its own password has the keystore's
export SKYR_KEY_PASSWORD="${SKYR_KEY_PASSWORD:-$SKYR_KEYSTORE_PASSWORD}"

tools="$(ls -d "${ANDROID_HOME:?the Android SDK}"/build-tools/* | sort -V | tail -1)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# native libraries stored uncompressed, on 16 KB pages (phones with 16 KB memory pages need it)
"$tools/zipalign" -f -P 16 4 "$in" "$work/aligned.apk" 2>/dev/null || "$tools/zipalign" -f -p 4 "$in" "$work/aligned.apk"

debug=(--ks app/debug.keystore --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android)
release=(--ks "$SKYR_KEYSTORE" --ks-key-alias "$SKYR_KEY_ALIAS" --ks-pass env:SKYR_KEYSTORE_PASSWORD --key-pass env:SKYR_KEY_PASSWORD)

"$tools/apksigner" rotate --out "$work/lineage" --old-signer "${debug[@]}" --new-signer "${release[@]}"
# the rotation from Android 12 (Skyr's minimum) on, in the v3.0 block every phone that runs Skyr reads
"$tools/apksigner" sign --out "$out" --lineage "$work/lineage" --rotation-min-sdk-version 31 --alignment-preserved \
  "${debug[@]}" --next-signer "${release[@]}" "$work/aligned.apk"

"$tools/zipalign" -c -P 16 4 "$out" 2>/dev/null || "$tools/zipalign" -c -p 4 "$out"
"$tools/apksigner" verify --verbose --print-certs "$out"
# the lineage it carries: the development key, then the release key
"$tools/apksigner" lineage --in "$out" --print-certs
