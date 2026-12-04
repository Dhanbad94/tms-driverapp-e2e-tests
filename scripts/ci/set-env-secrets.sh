#!/usr/bin/env bash
# Copies the settings of one server from a local env file into the GitHub environment of the same name.
# Values go to `gh` on standard input and are never printed. Run it yourself; it needs `gh auth login`.
#
#   usage: scripts/ci/set-env-secrets.sh <staging|pre_production|production> <env-file> [apk-download-url]
set -euo pipefail
server="${1:?server name}"
file="${2:?env file}"
apk="${3:-}"
case "$server" in staging | pre_production | production) ;; *) echo "unknown server $server"; exit 2 ;; esac
[ -f "$file" ] || { echo "no such file: $file"; exit 2; }

repo="$(gh repo view --json nameWithOwner -q .nameWithOwner)"
# Creating an environment that already exists keeps its protection rules.
gh api -X PUT "repos/$repo/environments/$server" >/dev/null

names="TMS_DRIVER_PHONE TMS_DRIVER_PASSCODE TMS_TRIP_API_URL TMS_TRIP_AUTH_VALUE TMS_TRIP_DRIVER_ID
TMS_RIDER_API_URL TMS_RIDER_ORG TMS_RIDER_BEARER TMS_RIDER_GATEWAY_AUTH TMS_RIDER_PHONE
TMS_DISPATCHER_PHONE TMS_DISPATCHER_PASSCODE
TMS_DRIVER2_PHONE TMS_DRIVER2_PASSCODE TMS_PROD_API_HOSTS"

(
  set -a; . "$file"; set +a
  for n in $names; do
    v="${!n:-}"
    [ -n "$v" ] || continue
    printf '%s' "$v" | gh secret set "$n" --env "$server"
  done
  # Not secret, and short values such as "true" or "91" would be masked all over the logs: stored as variables.
  for n in TMS_DISPATCHER_USE_QA_DRIVER TMS_DISPATCHER_ISD TMS_DRIVER2_ISD; do
    v="${!n:-}"
    [ -z "$v" ] || gh variable set "$n" --env "$server" --body "$v"
  done
  if [ "$server" != staging ] && [ "${TMS_ALLOW_PRODUCTION:-}" = yes ]; then
    gh variable set TMS_ALLOW_PRODUCTION --env "$server" --body yes
  fi
)
if [ -n "$apk" ]; then printf '%s' "$apk" | gh secret set TMS_APK_URL --env "$server"; fi
echo "Secrets now in '$server':"; gh secret list --env "$server" | cut -f1
