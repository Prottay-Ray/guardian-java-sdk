#!/usr/bin/env bash
# Signs every file of a bundle for Maven Central. Only gpg gets the key, and it is gone afterwards. It is a script and not
# a part of the build, so that no plugin of the build can read the key. docs/releasing.md has all steps.
set -euo pipefail

unsigned=${1:?"Usage: $0 <unsigned.zip> <signed.zip>"}
signed=${2:?"Usage: $0 <unsigned.zip> <signed.zip>"}
: "${GUARDIAN_SIGNING_KEY:?is missing. docs/releasing.md says how to create the key}"
: "${GUARDIAN_SIGNING_PASSWORD:?is missing. It is the password of the key}"
# Other programs that this script starts do not need them.
export -n GUARDIAN_SIGNING_KEY GUARDIAN_SIGNING_PASSWORD

work=$(mktemp -d)
export GNUPGHOME=$work/gpg
clean() {
    gpgconf --kill all || true
    rm -rf "$work"
}
trap clean EXIT
mkdir -m 700 "$GNUPGHOME"

# With "<<<", Bash could write them to a file.
printf '%s\n' "$GUARDIAN_SIGNING_KEY" | gpg --batch --quiet --import
unzip -q "$unsigned" -d "$work/files"
count=0
while IFS= read -r -d '' file; do
    # Gpg reads the password from its input, so that no list of processes shows it.
    printf '%s\n' "$GUARDIAN_SIGNING_PASSWORD" |
        gpg --batch --quiet --pinentry-mode loopback --passphrase-fd 0 --armor --detach-sign "$file"
    gpg --batch --quiet --verify "$file.asc" "$file" 2>/dev/null
    count=$((count + 1))
done < <(find "$work/files" -type f ! -name '*.md5' ! -name '*.sha1' ! -name '*.sha256' ! -name '*.sha512' -print0)
if ((count == 0)); then
    echo "$unsigned has no files to sign" >&2
    exit 1
fi

(cd "$work/files" && zip --quiet --no-dir-entries --recurse-paths "$work/signed.zip" .)
mv "$work/signed.zip" "$signed"
echo "Signed $count files: $signed"
