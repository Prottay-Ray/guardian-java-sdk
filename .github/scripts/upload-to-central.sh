#!/usr/bin/env bash
# Uploads a bundle to Maven Central and waits until it was checked. Publishes nothing: somebody has to do that at
# https://central.sonatype.com/publishing/deployments. docs/releasing.md has all steps.
set -euo pipefail

bundle=${1:?"Usage: $0 <bundle.zip>"}
: "${CENTRAL_USERNAME:?is missing. It is the first part of a user token}"
: "${CENTRAL_PASSWORD:?is missing. It is the second part of a user token}"
api=${CENTRAL_URL:-https://central.sonatype.com}/api/v1/publisher
seconds_between_checks=${CENTRAL_WAIT:-10}

# Curl reads the token from its input, so that no list of processes shows it.
call() {
    printf 'header = "Authorization: Bearer %s"\n' "$(printf '%s:%s' "$CENTRAL_USERNAME" "$CENTRAL_PASSWORD" | base64 | tr -d '\n')" |
        curl --config - --silent --show-error --fail-with-body --max-time 600 --request POST "$@"
}

if ! id=$(call --form "bundle=@$bundle;type=application/octet-stream" \
    "$api/upload?publishingType=USER_MANAGED&name=$(basename "$bundle" .zip)"); then
    echo "Maven Central refused the bundle: $id" >&2
    exit 1
fi
echo "Uploaded as deployment $id"

for _ in $(seq 60); do
    # One failed question is no reason to give up.
    status=$(call "$api/status?id=$id" || true)
    state=$(jq --raw-output '.deploymentState? // "UNKNOWN"' <<<"$status" 2>/dev/null || echo UNKNOWN)
    case $state in
        VALIDATED)
            echo "Maven Central accepted it. Publish or drop it at https://central.sonatype.com/publishing/deployments"
            exit 0
            ;;
        FAILED)
            echo "Maven Central found problems:" >&2
            jq '.errors' <<<"$status" >&2
            exit 1
            ;;
    esac
    sleep "$seconds_between_checks"
done
echo "Maven Central has not checked the bundle yet. Look at https://central.sonatype.com/publishing/deployments" >&2
exit 1
