#!/usr/bin/env bash

# Dokploy v0.31.8 returns before the deployment finishes.
dokploy_error() { printf '::error::%s\n' "$1" >&2; exit 1; }

dokploy() {
  local route=$1
  shift
  curl --silent --show-error --fail --connect-timeout 8 --max-time 15 \
    --header @<(printf 'x-api-key: %s\n' "$DOKPLOY_TOKEN") \
    --header 'Content-Type: application/json' "${DOKPLOY_URL%/}/api/$route" "$@"
}

prepare_dokploy() {
  local kind=$1 resource=$2 component=$3
  local field="${kind}Id"
  [[ "$DOKPLOY_URL" =~ ^https://[a-zA-Z0-9.-]+(:[0-9]+)?/?$ && -n "$DOKPLOY_TOKEN" &&
    "$resource" =~ ^[a-zA-Z0-9_-]+$ && "$DOKPLOY_ENVIRONMENT_ID" =~ ^[a-zA-Z0-9_-]+$ ]] ||
    dokploy_error 'Configure the Dokploy API and the preproduction resource IDs.'
  DOKPLOY_TITLE="Blockout ${GITHUB_RUN_ID}/${GITHUB_RUN_ATTEMPT} $component"
  DOKPLOY_HISTORY="deployment.allByType?type=$kind&id=$resource"
  DOKPLOY_TARGET=$(dokploy "$kind.one?$field=$resource") || return 1
  jq -e --arg key "$field" --arg resource "$resource" --arg env "$DOKPLOY_ENVIRONMENT_ID" \
    '.[$key] == $resource and .environmentId == $env and .environment.name == "preproduction" and .autoDeploy == false' <<< "$DOKPLOY_TARGET" >/dev/null ||
    dokploy_error 'Unexpected Dokploy resource, environment or Auto Deploy setting.'
  dokploy "$DOKPLOY_HISTORY" | jq -e --arg title "$DOKPLOY_TITLE" '
    type == "array" and all(.[]; .title != $title and (.status == "done" or .status == "error" or .status == "cancelled"))
  ' >/dev/null || dokploy_error 'Reconcile the existing Dokploy deployment before continuing.'
}

deploy_dokploy() {
  local kind=$1 resource=$2 component=$3 image=$4
  local field="${kind}Id" deadline=$((SECONDS + 360)) result deployment
  echo "Submitting $DOKPLOY_TITLE."
  jq -cn --arg id "$field" --arg resource "$resource" --arg title "$DOKPLOY_TITLE" '{($id):$resource,title:$title}' |
    dokploy "$kind.deploy" --data-binary @- >/dev/null ||
    dokploy_error "Check whether Dokploy queued $DOKPLOY_TITLE before retrying."
  while (( SECONDS < deadline )); do
    result=$(dokploy "$DOKPLOY_HISTORY" --retry 2 --retry-delay 2 --retry-max-time 8 | jq -ce --arg title "$DOKPLOY_TITLE" --arg id "$field" --arg resource "$resource" '
      map(select(.title == $title and .[$id] == $resource)) | select(length < 2) | .[0] // {}
    ') || dokploy_error "Could not identify $DOKPLOY_TITLE. Check Dokploy before retrying."
    case "$(jq -r '.status // "queued"' <<< "$result")" in
      done)
        deployment=$(jq -er '.deploymentId | select(type == "string" and test("^[a-zA-Z0-9_-]+$"))' <<< "$result") || return 1
        printf -- '- %s `%s` · Dokploy deployment `%s`\n' "$component" "$image" "$deployment" >> "$GITHUB_STEP_SUMMARY"
        return 0 ;;
      queued|running) sleep 5 ;;
      *) dokploy_error "Dokploy did not complete $DOKPLOY_TITLE. Inspect that deployment before retrying." ;;
    esac
  done
  dokploy_error "Timed out waiting for $DOKPLOY_TITLE. Check Dokploy before retrying."
}
