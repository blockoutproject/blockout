#!/usr/bin/env bash
set -euo pipefail

fail() { printf '::error::%s\n' "$1" >&2; exit 1; }

dokploy() {
  local route=$1
  shift
  curl --silent --fail --max-time 15 \
    --header @<(printf 'x-api-key: %s\n' "$DOKPLOY_TOKEN") \
    --header 'Content-Type: application/json' "${DOKPLOY_URL%/}/api/$route" "$@"
}

get() {
  # Allow a full minute of Retry-After after a 15-second read.
  # A retry can append to a partial response on stdout. Require one complete JSON value.
  dokploy "$1" --retry 2 --retry-max-time 75 \
    --write-out '%{onerror}%{stderr}::error::Dokploy read failed (curl %{exitcode}, HTTP %{response_code}, DNS %{time_namelookup}s, TCP %{time_connect}s, TLS %{time_appconnect}s).\n' |
    jq -cse 'select(length == 1) | .[0]' 2>/dev/null
}

post() {
  local status
  status=$(dokploy "$1" --connect-timeout 8 --data-binary @- --output /dev/null --write-out '%{http_code}') &&
    [[ "$status" == 2[0-9][0-9] ]]
}

component=$1
resource=$2
case "$component" in
  migrations) kind=compose ;;
  backend|collector) kind=application ;;
  *) fail 'Unknown component.' ;;
esac
field="${kind}Id"
title="Blockout $GITHUB_RUN_ID/$GITHUB_RUN_ATTEMPT $component"
history="deployment.allByType?type=$kind&id=$resource"

[[ -n "$DOKPLOY_TOKEN" ]] || fail "Configure the Dokploy token for $TARGET."
current=$(get "$kind.one?$field=$resource") || fail "Could not read the $component resource."
jq -e --arg key "$field" --arg id "$resource" '
  .[$key] == $id and .environmentId == env.DOKPLOY_ENVIRONMENT_ID and .environment.name == env.TARGET and .autoDeploy == false
' <<< "$current" >/dev/null 2>&1 || fail 'Unexpected Dokploy resource, environment or Auto Deploy setting.'
get "$history" | jq -e --arg title "$title" '
  type == "array" and all(.[]; .title != $title and (.status == "done" or .status == "error" or .status == "cancelled"))
' >/dev/null 2>&1 || fail 'Reconcile the existing Dokploy deployment before continuing.'

if [[ "$kind" == compose ]]; then
  payload=$(jq -ce '
    def migration: test("^\\s*(export\\s+)?MIGRATIONS_IMAGE\\s*=");
    select(.sourceType == "raw" and .composeType == "docker-compose" and .createEnvFile == true and
      .command == ("compose --env-file .env -p " + .appName + " -f docker-compose.yml run --rm -T --no-deps migrations"))
    | (.env | split("\n")) as $lines
    | select([$lines[] | select(migration)] | length == 1)
    | {composeId, createEnvFile, env: ($lines | map(if migration then "MIGRATIONS_IMAGE=" + env.IMAGE else . end) | join("\n"))}
  ' <<< "$current" 2>/dev/null) || fail 'Unexpected migration configuration or command.'
  route=compose.saveEnvironment
else
  payload=$(jq -ce --arg package "$IMAGE_PREFIX-$component@sha256:" '
    select(.sourceType == "docker" and (.dockerImage | startswith($package))) | {applicationId, dockerImage: env.IMAGE}
  ' <<< "$current" 2>/dev/null) || fail "Unexpected $component image source."
  route=application.update
fi
post "$route" <<< "$payload" || fail "Could not set the $component image."
unset current payload

# Dokploy queues the request. Match this exact attempt before advancing.
jq -cn --arg field "$field" --arg id "$resource" --arg title "$title" '{($field):$id,title:$title}' |
  post "$kind.deploy" || fail "Check whether Dokploy queued $title before retrying."
deadline=$((SECONDS + 900))
# Give the queue time to start, then back off to one read per minute.
delay=5
while (( SECONDS < deadline )); do
  remaining=$((deadline - SECONDS))
  sleep "$((delay < remaining ? delay : remaining))"
  status=$(get "$history" |
    jq -er --arg title "$title" --arg field "$field" --arg id "$resource" '
      map(select(.title == $title and .[$field] == $id)) | select(length < 2)
      | if length == 0 then "queued"
        else .[0] | select(.status != "done" or (.deploymentId | test("^[a-zA-Z0-9_-]+$"))) | .status end
    ' 2>/dev/null) || fail "Could not identify $title. Check Dokploy before retrying."
  case "$status" in
    done) printf -- '- %s requested image `%s`\n' "$component" "$IMAGE" >> "$GITHUB_STEP_SUMMARY"; exit 0 ;;
    queued|running) delay=$((delay < 30 ? delay * 2 : 60)) ;;
    *) fail "Dokploy did not complete $title. Inspect that deployment before retrying." ;;
  esac
done
fail "Timed out waiting for $title. Check Dokploy before retrying."
