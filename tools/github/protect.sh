#!/usr/bin/env bash
# No mode changes repository visibility. Run as the repository owner.
set -euo pipefail
cd "$(dirname "$0")/../.."
repo=mako-code/vita-code
mode=${1:---dry-run}
case "$mode" in
  --dry-run|--apply|--check) ;;
  *) echo "Usage: $0 [--dry-run|--apply|--check]" >&2; exit 2 ;;
esac
rulesets=(.github/rulesets/main.json .github/rulesets/tags.json)
settings='{
  "description": "Unofficial native Android client for T3 Code, built with Kotlin and Jetpack Compose.",
  "homepage": "https://github.com/mako-code/vita-code/releases/latest",
  "has_issues": true,
  "allow_squash_merge": true,
  "allow_merge_commit": false,
  "allow_rebase_merge": false,
  "delete_branch_on_merge": true,
  "security_and_analysis": {
    "secret_scanning": {"status": "enabled"},
    "secret_scanning_push_protection": {"status": "enabled"}
  }
}'
topics='{"names":["android","jetpack-compose","kotlin","t3-code","t3code"]}'
api() { gh api "repos/$repo$1" "${@:2}"; }
fail() { echo "$*" >&2; exit 1; }

for file in "${rulesets[@]}"; do
  jq -e '.enforcement == "active" and .bypass_actors == [] and (.rules | length > 0)' "$file" >/dev/null
done
if [[ $mode == --dry-run ]]; then
  echo "Plan for $repo. No requests will be sent."
  jq . "${rulesets[@]}"
  echo "$settings"
  echo "$topics"
  echo "Enable private vulnerability reporting and Dependabot alerts."
  echo "Create or update these labels:"
  tools/github/labels.sh
  exit
fi

current=$(api '')
jq -e '.visibility == "public" and .default_branch == "main" and .permissions.admin == true' <<<"$current" >/dev/null ||
  fail "Requires a public repository with main as its default branch and administrator access."

for file in "${rulesets[@]}"; do
  name=$(jq -r .name "$file")
  id=$(api '/rulesets?includes_parents=false&per_page=100' --paginate --slurp |
    jq -r --arg name "$name" '[.[][] | select(.name == $name)] | if length > 1 then error("Duplicate rulesets") else .[0].id // empty end')
  if [[ $mode == --apply ]]; then
    if [[ -z $id ]]; then
      id=$(api /rulesets --method POST --input "$file" | jq -er .id)
    else
      api "/rulesets/$id" --method PUT --input "$file" >/dev/null
    fi
  fi
  [[ -n $id ]] || fail "Missing ruleset $name"
  # GitHub adds defaults and metadata. No extra bypass, scope or merge method is safe.
  api "/rulesets/$id" | jq -e --slurpfile expected "$file" '
    $expected[0] as $wanted |
    contains($wanted) and .name == $wanted.name and .target == $wanted.target and
    .enforcement == "active" and .conditions == $wanted.conditions and .bypass_actors == [] and
    ([.rules[].type] | sort) == ([$wanted.rules[].type] | sort) and
    all(.rules[]; .type != "pull_request" or .parameters.allowed_merge_methods == ["squash"]) and
    all(.rules[]; .type != "required_status_checks" or
      .parameters.required_status_checks == ($wanted.rules[] | select(.type == "required_status_checks").parameters.required_status_checks))
  ' >/dev/null || fail "Unexpected rules in $name"
  echo "Verified $name"
done

if [[ $mode == --apply ]]; then
  api '' --method PATCH --input - <<<"$settings" >/dev/null
  api /topics --method PUT --input - <<<"$topics" >/dev/null
  api /private-vulnerability-reporting --method PUT >/dev/null
  api /vulnerability-alerts --method PUT >/dev/null
  tools/github/labels.sh --apply
fi
api '' | jq -e --argjson expected "$settings" 'contains($expected)' >/dev/null || fail "Check repository and security settings"
api /topics | jq -e --argjson expected "$topics" '(.names | sort) == ($expected.names | sort)' >/dev/null || fail "Check topics"
api /private-vulnerability-reporting | jq -e '.enabled == true' >/dev/null || fail "Check private vulnerability reporting"
api /vulnerability-alerts >/dev/null || fail "Check Dependabot alerts"
api '/labels?per_page=100' --paginate --slurp | jq -e --slurpfile expected .github/labels.yml '
  [.[][] | {name, color, description}] as $actual | ($expected[0] - $actual | length) == 0
' >/dev/null || fail "Check labels"
echo "Verified repository settings, security features and labels."
