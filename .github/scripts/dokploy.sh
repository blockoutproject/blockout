#!/usr/bin/env bash

# Dokploy queues deployments. Match each component to this run and attempt.
dokploy_error() { printf '::error::%s\n' "$1" >&2; exit 1; }

dokploy() {
  local route=$1
  shift
  curl --silent --fail --connect-timeout 8 --max-time 15 \
    --header @<(printf 'x-api-key: %s\n' "$DOKPLOY_TOKEN") \
    --header 'Content-Type: application/json' "${DOKPLOY_URL%/}/api/$route" "$@"
}

dokploy_post() {
  local status
  status=$(dokploy "$1" --data-binary @- --output /dev/null --write-out '%{http_code}') &&
    [[ "$status" == 2[0-9][0-9] ]]
}

prepare_dokploy() {
  local kind=$1 resource=$2 component=$3
  local field="${kind}Id"
  [[ -n "$DOKPLOY_TOKEN" ]] || dokploy_error "Configure the Dokploy token for $TARGET."
  DOKPLOY_TITLE="Blockout ${GITHUB_RUN_ID}/${GITHUB_RUN_ATTEMPT} $component"
  DOKPLOY_HISTORY="deployment.allByType?type=$kind&id=$resource"
  DOKPLOY_TARGET=$(dokploy "$kind.one?$field=$resource") || dokploy_error "Could not read the $component resource."
  jq -e --arg key "$field" --arg resource "$resource" --arg env "$DOKPLOY_ENVIRONMENT_ID" --arg target "$TARGET" \
    '.[$key] == $resource and .environmentId == $env and .environment.name == $target and .autoDeploy == false' <<< "$DOKPLOY_TARGET" >/dev/null 2>&1 ||
    dokploy_error 'Unexpected Dokploy resource, environment or Auto Deploy setting.'
  dokploy "$DOKPLOY_HISTORY" | jq -e --arg title "$DOKPLOY_TITLE" '
    type == "array" and all(.[]; .title != $title and (.status == "done" or .status == "error" or .status == "cancelled"))
  ' >/dev/null 2>&1 || dokploy_error 'Reconcile the existing Dokploy deployment before continuing.'
}

deploy_application() {
  local resource=$1 component=$2 image=$3 payload
  prepare_dokploy application "$resource" "$component"
  payload=$(jq -ce --arg image "$image" --arg package "$IMAGE_PREFIX-$component@sha256:" '
    select(.sourceType == "docker" and (.dockerImage | startswith($package))) | {applicationId, dockerImage: $image}
  ' <<< "$DOKPLOY_TARGET" 2>/dev/null) || dokploy_error "Unexpected $component image source."
  unset DOKPLOY_TARGET
  dokploy_post application.update <<< "$payload" || dokploy_error "Could not set the $component image."
  deploy_dokploy application "$resource" "$component" "$image"
}

deploy_dokploy() {
  local kind=$1 resource=$2 component=$3 image=$4
  local field="${kind}Id" deadline=$((SECONDS + 900)) result
  echo "Submitting $DOKPLOY_TITLE."
  jq -cn --arg id "$field" --arg resource "$resource" --arg title "$DOKPLOY_TITLE" '{($id):$resource,title:$title}' |
    dokploy_post "$kind.deploy" ||
    dokploy_error "Check whether Dokploy queued $DOKPLOY_TITLE before retrying."
  while (( SECONDS < deadline )); do
    result=$(dokploy "$DOKPLOY_HISTORY" --retry 2 --retry-delay 2 --retry-max-time 8 | jq -ce --arg title "$DOKPLOY_TITLE" --arg id "$field" --arg resource "$resource" '
      map(select(.title == $title and .[$id] == $resource)) | select(length < 2) | .[0] // {}
    ' 2>/dev/null) || dokploy_error "Could not identify $DOKPLOY_TITLE. Check Dokploy before retrying."
    case "$(jq -r '.status // "queued"' <<< "$result")" in
      done)
        jq -e '.deploymentId | type == "string" and test("^[a-zA-Z0-9_-]+$")' <<< "$result" >/dev/null ||
          dokploy_error "Missing deployment ID for $DOKPLOY_TITLE."
        printf -- '- %s requested image `%s`\n' "$component" "$image" >> "$GITHUB_STEP_SUMMARY"
        return 0 ;;
      queued|running) sleep 5 ;;
      *) dokploy_error "Dokploy did not complete $DOKPLOY_TITLE. Inspect that deployment before retrying." ;;
    esac
  done
  dokploy_error "Timed out waiting for $DOKPLOY_TITLE. Check Dokploy before retrying."
}
