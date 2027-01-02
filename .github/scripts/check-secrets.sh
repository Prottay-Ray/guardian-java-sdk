#!/usr/bin/env bash
# Says which secrets for a release are missing, and whether the key can sign. Release.yml runs it before everything that
# takes long. docs/releasing.md says where each secret comes from.
set -euo pipefail

missing=()
for name in GUARDIAN_SIGNING_KEY GUARDIAN_SIGNING_PASSWORD CENTRAL_USERNAME CENTRAL_PASSWORD; do
    [[ -n "${!name:-}" ]] || missing+=("$name")
done
if ((${#missing[@]} > 0)); then
    echo "::error::Missing in the environment maven-central: ${missing[*]}. Start .github/scripts/set-up-maven-central.sh on your computer, as docs/releasing.md says, and choose 'Re-run failed jobs'"
    exit 1
fi

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
echo "A file to sign" >"$work/file"
(cd "$work" && zip --quiet unsigned.zip file)
if ! "$(dirname "$0")/sign-bundle.sh" "$work/unsigned.zip" "$work/signed.zip" >/dev/null; then
    echo "::error::GUARDIAN_SIGNING_KEY cannot sign. Look whether it is the whole private key, and whether GUARDIAN_SIGNING_PASSWORD is its password"
    exit 1
fi
echo "All secrets are there, and the key can sign. Whether Maven Central accepts the token shows at the upload."
