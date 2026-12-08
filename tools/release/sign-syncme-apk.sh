#!/usr/bin/env bash
# Sign outside CI using an owner-controlled keystore. Never pass passwords as arguments.
set -euo pipefail
umask 077

usage() {
    echo 'Usage: sign-syncme-apk.sh UNSIGNED_APK OUTPUT_DIRECTORY EXPECTED_CERTIFICATE_SHA256'
    echo 'Set ANDROID_BUILD_TOOLS, SYNCME_KEYSTORE, SYNCME_KEY_ALIAS, and SYNCME_STORE_PASSWORD_FILE.'
    echo 'Set SYNCME_KEY_PASSWORD_FILE only if the key and keystore passwords differ.'
}
[[ $# -eq 3 ]] || { usage >&2; exit 64; }
input=$(realpath -- "$1")
out=$2
expected=${3,,}
old_debug_cert=b0b051dc565c812fe17f6f3e945b4d79047123ab0da61286769eb2949197130e
[[ $expected =~ ^[0-9a-f]{64}$ && $expected != "$old_debug_cert" ]] ||
    { echo 'A dedicated release certificate SHA-256 is required.' >&2; exit 65; }
tools=${ANDROID_BUILD_TOOLS:?Point to a trusted Android SDK Build Tools directory.}
: "${SYNCME_KEYSTORE:?}" "${SYNCME_KEY_ALIAS:?}" "${SYNCME_STORE_PASSWORD_FILE:?}"
key_pass_file=${SYNCME_KEY_PASSWORD_FILE:-$SYNCME_STORE_PASSWORD_FILE}
key_args=()
if [[ ! "$SYNCME_STORE_PASSWORD_FILE" -ef "$key_pass_file" ]]; then
    key_args=(--key-pass "file:$key_pass_file")
fi
for file in "$input" "$SYNCME_KEYSTORE" "$SYNCME_STORE_PASSWORD_FILE" "$key_pass_file"; do
    [[ -f $file && -r $file ]] || { echo 'A required input is unreadable.' >&2; exit 66; }
done
mkdir -- "$out"
out=$(realpath -- "$out")
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
[[ $(basename -- "$input") =~ ^(SyncMe-[0-9]+\.[0-9]+\.[0-9]+-build[0-9]+-ARM64)-UNSIGNED\.apk$ ]] ||
    { echo 'Unexpected CI artifact filename.' >&2; exit 65; }
file=${BASH_REMATCH[1]}.apk
if "$tools/apksigner" verify "$input" >/dev/null 2>&1; then
    echo 'Refusing to re-sign an already signed APK.' >&2
    exit 65
fi
"$tools/zipalign" -P 16 -f 4 "$input" "$work/aligned.apk"
"$tools/apksigner" sign --ks "$SYNCME_KEYSTORE" --ks-key-alias "$SYNCME_KEY_ALIAS" \
    --ks-pass "file:$SYNCME_STORE_PASSWORD_FILE" "${key_args[@]}" \
    --v4-signing-enabled false --out "$work/$file" "$work/aligned.apk"
"$tools/apksigner" verify --verbose --print-certs -Werr "$work/$file" > "$work/SIGNER.txt"
"$tools/zipalign" -c -P 16 4 "$work/$file"
grep -Fx 'Number of signers: 1' "$work/SIGNER.txt"
mapfile -t digests < <(sed -nE 's/^(Signer #[0-9]+ |V[0-9.]+ Signer: )certificate SHA-256 digest: ([[:xdigit:]]{64})$/\2/p' "$work/SIGNER.txt" | sort -u)
if [[ ${#digests[@]} -ne 1 || ${digests[0],,} != "$expected" ]]; then
    echo 'APK signer does not match the pinned release certificate.' >&2
    exit 65
fi
printf 'Verified certificate SHA-256: %s\n' "$expected"
"$tools/aapt2" dump badging "$input" > "$work/unsigned.txt"
"$tools/aapt2" dump badging "$work/$file" > "$work/APK-METADATA.txt"
cmp "$work/unsigned.txt" "$work/APK-METADATA.txt"
grep -Eq "^package: name='io[.]syncme[.]app[.]syncmerelease' " "$work/APK-METADATA.txt"
grep -Eq "^native-code: 'arm64-v8a'[[:space:]]*$" "$work/APK-METADATA.txt"
(cd "$work"; sha256sum -- "$file" > SHA256SUMS)
mv -- "$work/$file" "$work/SHA256SUMS" "$work/SIGNER.txt" "$work/APK-METADATA.txt" "$out/"
