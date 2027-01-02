#!/usr/bin/env bash
# Tests the scripts of a release with a new key and a server that answers like Maven Central, both only on this computer.
# test_set_up_maven_central.py does the same with the script for the time before the first release.
# Needs gpg, zip, unzip, jq, curl and python3.
set -euo pipefail

scripts=$(cd "$(dirname "$0")" && pwd)
# Short, because gpg cannot work in a folder with a long name.
work=$(mktemp -d /tmp/guardian-release.XXXXXX)
server=
clean() {
    [[ -z "$server" ]] || kill "$server" 2>/dev/null || true
    GNUPGHOME=$work/gpg gpgconf --kill all || true
    rm -rf "$work"
}
trap clean EXIT

# Fails unless the command ends as expected and says the text: check <0 or 1> <text> <command>
check() {
    local expected=$1 text=$2 output code=0
    shift 2
    output=$("$@" 2>&1) || code=$?
    if ((code != expected)) || [[ "$output" != *"$text"* ]]; then
        printf 'Expected code %s and "%s", but got code %s and:\n%s\n' "$expected" "$text" "$code" "$output" >&2
        exit 1
    fi
    echo "As expected: $text"
}

# The key of the owner is in another folder, and nothing here sees it.
mkdir -m 700 "$work/gpg"
export GUARDIAN_SIGNING_PASSWORD=only-for-this-test
GNUPGHOME=$work/gpg gpg --batch --quiet --pinentry-mode loopback --passphrase "$GUARDIAN_SIGNING_PASSWORD" \
    --quick-generate-key "Test of guardian-java-sdk <test@example.com>" rsa3072 sign 1d 2>/dev/null
GUARDIAN_SIGNING_KEY=$(GNUPGHOME=$work/gpg gpg --batch --quiet --pinentry-mode loopback \
    --passphrase "$GUARDIAN_SIGNING_PASSWORD" --armor --export-secret-keys)
export GUARDIAN_SIGNING_KEY CENTRAL_USERNAME=name CENTRAL_PASSWORD=password

check 0 "the key can sign" "$scripts/check-secrets.sh"
check 1 "maven-central: GUARDIAN_SIGNING_KEY CENTRAL_PASSWORD." \
    env GUARDIAN_SIGNING_KEY= CENTRAL_PASSWORD= "$scripts/check-secrets.sh"
check 1 "GUARDIAN_SIGNING_KEY cannot sign" env GUARDIAN_SIGNING_PASSWORD=wrong "$scripts/check-secrets.sh"
check 1 "GUARDIAN_SIGNING_KEY cannot sign" env GUARDIAN_SIGNING_KEY=text "$scripts/check-secrets.sh"

mkdir -p "$work/files/group"
echo content >"$work/files/group/a.jar"
echo content >"$work/files/group/a.pom"
echo checksum >"$work/files/group/a.jar.sha1"
(cd "$work/files" && zip --quiet --no-dir-entries --recurse-paths "$work/unsigned.zip" .)
check 0 "Signed 2 files" "$scripts/sign-bundle.sh" "$work/unsigned.zip" "$work/signed.zip"
unzip -q "$work/signed.zip" -d "$work/signed"
for file in a.jar a.pom; do
    # The proof of where a file comes from was made before.
    cmp "$work/files/group/$file" "$work/signed/group/$file"
    GNUPGHOME=$work/gpg gpg --batch --quiet --verify "$work/signed/group/$file.asc" "$work/signed/group/$file" 2>/dev/null
done
if [[ -e "$work/signed/group/a.jar.sha1.asc" ]]; then
    echo "A checksum has a signature" >&2
    exit 1
fi

# The first part of the token says how the server answers.
cat >"$work/central.py" <<'PYTHON'
import base64
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

ANSWERS = {
    "good": ['{"deploymentState":"PENDING"}', "no JSON", '{"deploymentState":"VALIDATED"}'],
    "bad": ['{"deploymentState":"FAILED","errors":{"file":["Missing signature"]}}'],
}
asked = {}


class Central(BaseHTTPRequestHandler):
    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        user = base64.b64decode(self.headers["Authorization"].removeprefix("Bearer ")).decode().split(":")[0]
        if user not in ANSWERS:
            return self.answer(401, "Invalid token")
        if self.path.startswith("/api/v1/publisher/upload?"):
            # Anything but USER_MANAGED could publish without the owner.
            right = "publishingType=USER_MANAGED&" in self.path and Path(sys.argv[2]).read_bytes() in body
            return self.answer(201 if right else 400, "id-of-the-deployment")
        asked[user] = asked.get(user, 0) + 1
        return self.answer(200, ANSWERS[user][min(asked[user], len(ANSWERS[user])) - 1])

    def answer(self, code, text):
        self.send_response(code)
        self.send_header("Content-Length", str(len(text)))
        self.end_headers()
        self.wfile.write(text.encode())

    def log_message(self, *_):
        pass


central = HTTPServer(("127.0.0.1", 0), Central)
Path(sys.argv[1]).write_text(str(central.server_port))
central.serve_forever()
PYTHON
python3 "$work/central.py" "$work/port" "$work/signed.zip" &
server=$!
for _ in $(seq 50); do
    [[ ! -s "$work/port" ]] || break
    sleep 0.1
done
CENTRAL_URL=http://127.0.0.1:$(cat "$work/port")
export CENTRAL_URL CENTRAL_WAIT=0

check 0 "Maven Central accepted it" env CENTRAL_USERNAME=good "$scripts/upload-to-central.sh" "$work/signed.zip"
check 1 "Missing signature" env CENTRAL_USERNAME=bad "$scripts/upload-to-central.sh" "$work/signed.zip"
check 1 "refused the bundle: Invalid token" env CENTRAL_USERNAME=other "$scripts/upload-to-central.sh" "$work/signed.zip"
python3 "$scripts/test_set_up_maven_central.py"
echo "All scripts of a release work"
