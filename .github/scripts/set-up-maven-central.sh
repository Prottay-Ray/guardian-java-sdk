#!/usr/bin/env bash
# Prepares GitHub for releases to Maven Central: the environment that only tags v* can use, the token and the signing key.
# Secrets never get onto the screen, into a list of processes or into a file, except the key, which its password encrypts.
# It can run again at any time, and uses a key that exists. docs/releasing.md says when.
set -euo pipefail

owner=Prottay-Ray
repository=$owner/guardian-java-sdk
namespace=io.github.prottay-ray
environment=repos/$repository/environments/maven-central
central=${CENTRAL_URL:-https://central.sonatype.com}
key_server=${KEY_SERVER:-hkps://keyserver.ubuntu.com}
# Not the normal folder of gpg, so that no other key and no other address can get into a release.
home=$HOME/.gnupg-guardian
days_before_end=90

stop() {
    echo "$1" >&2
    exit 1
}

usage() {
    stop "Usage: $0 <address>        the token and the signing key
       $0 --token          only a new token
       $0 --key <address>  only the signing key
The address becomes part of the key, so it must be one that may be public."
}

with_token=yes with_key=yes
case ${1:-} in
    --token) with_key= ;;
    --key)
        with_token=
        shift
        ;;
esac
(($# == 1)) || usage
address=$1
[[ -z "$with_key" || "$address" =~ ^[^[:space:]\<\>@-][^[:space:]\<\>@]*@[^[:space:]\<\>@]+$ ]] || usage
name="guardian-java-sdk releases <$address>"

[[ -t 0 ]] || stop "Start this in a terminal, because it asks for secrets."
for tool in gh curl gpg zip unzip; do
    command -v "$tool" >/dev/null || stop "This needs $tool. Install it first."
done

terminal=$(stty -g)
clean() {
    # Ctrl+C at a hidden question would leave the terminal without an echo.
    stty "$terminal"
    # The agent of gpg would remember the password for a while.
    [[ ! -d "$home" ]] || gpgconf --homedir "$home" --kill all || true
}
trap clean EXIT

ask() { # <variable> <question>
    local value=
    while [[ -z "$value" ]]; do
        read -rsp "  $2: " value
        echo
    done
    printf -v "$1" '%s' "$value"
}

key() { gpg --homedir "$home" --quiet "$@"; }
key_with_password() { printf '%s' "$password" | key --batch --pinentry-mode loopback --passphrase-fd 0 "$@"; }
save() { printf '%s' "$2" | gh secret set "$1" --env maven-central --repo "$repository"; }

prepare_environment() {
    local answer rules
    if ! answer=$(gh api "$environment" --jq '.deployment_branch_policy.custom_branch_policies // false' 2>&1); then
        [[ "$answer" == *"HTTP 404"* ]] || stop "GitHub does not show the environment maven-central: $answer"
    fi
    if [[ "$answer" != true ]]; then
        gh api --method PUT "$environment" --silent \
            -F 'deployment_branch_policy[protected_branches]=false' \
            -F 'deployment_branch_policy[custom_branch_policies]=true'
    fi
    rules=$(gh api "$environment/deployment-branch-policies" --jq '.branch_policies[] | "\(.type) \(.name)"')
    if [[ -z "$rules" ]]; then
        gh api --method POST "$environment/deployment-branch-policies" --silent -f 'name=v*' -f type=tag
    elif [[ "$rules" != "tag v*" ]]; then
        stop "Only tags v* may use the environment maven-central, but its rules are: ${rules//$'\n'/, }.
Correct them at https://github.com/$repository/settings/environments, and start this again."
    fi
    echo "Only tags v* can use the environment maven-central."
}

token_answer() {
    printf 'header = "Authorization: Bearer %s"\n' "$(printf '%s:%s' "$username" "$token" | base64 | tr -d '\n')" |
        curl --config - --silent --max-time 60 --output /dev/null --write-out '%{http_code}' \
            "$central/api/v1/publisher/published?namespace=$namespace&name=guardian-core&version=1.0.0" || true
}

set_up_token() {
    local username token code
    echo
    echo "The token of Maven Central, from https://central.sonatype.com/usertoken"
    while true; do
        ask username "Paste its username"
        ask token "Paste its password"
        code=$(token_answer)
        case $code in
            200) break ;;
            401 | 403) echo "  Maven Central refused it (answer $code). Try again, or stop with Ctrl+C." ;;
            000) echo "  Maven Central cannot be reached. Try again, or stop with Ctrl+C." ;;
            *) echo "  Maven Central could not check it (answer $code). Try again, or stop with Ctrl+C." ;;
        esac
    done
    save CENTRAL_USERNAME "$username"
    save CENTRAL_PASSWORD "$token"
    echo "  Maven Central accepts the token, and GitHub has it."
}

# The fingerprint and the end of the key, or nothing. A revoked key does not count.
find_key() {
    key --list-secret-keys --with-colons "=$name" 2>/dev/null |
        awk -F: '/^sec/ {good = $2 != "r"; end = $7} /^fpr/ && good && !found {print $10, end; found = 1}' || true
}

choose_password() {
    local again
    while true; do
        ask password "Password"
        ask again "The same again"
        if [[ "$password" != "$again" ]]; then
            echo "  They are different. Try again."
        elif ((${#password} < 16)); then
            echo "  It needs at least 16 characters. Try again."
        else
            break
        fi
    done
}

set_up_key() {
    local password fingerprint end private problem answer
    echo
    [[ -d "$home" ]] || mkdir -m 700 "$home"
    read -r fingerprint end <<<"$(find_key)"
    if [[ -n "$fingerprint" ]]; then
        echo "The signing key exists already."
        while true; do
            ask password "Its password"
            ! key_with_password --armor --export-secret-keys "$fingerprint" >/dev/null 2>&1 || break
            echo "  This is not the password of the key. Try again, or stop with Ctrl+C."
        done
        if [[ -n "$end" ]] && ((end < $(date +%s) + days_before_end * 24 * 60 * 60)); then
            key_with_password --quick-set-expire "$fingerprint" 3y
            echo "  It was about to end, or had ended, and is now good for three more years. Publish it again below."
        fi
    else
        echo "There is no signing key for $address in ~/.gnupg-guardian, so this creates one."
        echo "If you have a copy of that folder, stop with Ctrl+C and put it back first."
        echo "Create a long password in your password manager."
        choose_password
        # Maven Central cannot check signatures of subkeys, and this creates none. "--yes" is for a revoked key with this name.
        key_with_password --yes --quick-generate-key "$name" rsa4096 sign 3y
        read -r fingerprint end <<<"$(find_key)"
    fi
    private=$(key_with_password --armor --export-secret-keys "$fingerprint")

    # The same check that the release does first. It only looks whether there is a token.
    problem=$(GUARDIAN_SIGNING_KEY=$private GUARDIAN_SIGNING_PASSWORD=$password CENTRAL_USERNAME=- CENTRAL_PASSWORD=- \
        "$(dirname "$0")/check-secrets.sh" 2>&1) || stop "$problem"
    save GUARDIAN_SIGNING_KEY "$private"
    save GUARDIAN_SIGNING_PASSWORD "$password"
    echo "  The key can sign, and GitHub has it."

    echo
    echo "The public part of the key, for the key server"
    key --list-keys "$fingerprint"
    echo "With it, everybody can check your releases. Nobody can remove it again, and $address stays visible there."
    read -rp "  Publish it? Type yes: " answer
    if [[ "$answer" != yes ]]; then
        echo "Not published. Maven Central needs the newest one before a release. Start this again when you want to."
        return
    fi
    key --keyserver "$key_server" --send-keys "$fingerprint" ||
        stop "The key server did not take the key. Everything else is done, so start this again later with --key."
    echo "  Published."
}

[[ "$(gh api user --jq .login)" == "$owner" ]] || stop "Sign in to GitHub as $owner first, with: gh auth login"
echo "What you type or paste as a secret stays invisible."
prepare_environment
[[ -z "$with_token" ]] || set_up_token
[[ -z "$with_key" ]] || set_up_key
echo
echo "Done."
