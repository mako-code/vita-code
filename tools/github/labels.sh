#!/usr/bin/env bash
# The label file uses the JSON subset of YAML. Never delete unlisted labels.
set -euo pipefail
cd "$(dirname "$0")/../.."
repo=mako-code/vita-code
case "${1:---dry-run}" in
  --apply|--dry-run) ;;
  *) echo "Usage: $0 [--dry-run|--apply]" >&2; exit 2 ;;
esac
jq -e 'length > 0 and all(.[]; .name and (.color | test("^[a-fA-F0-9]{6}$")) and .description)' .github/labels.yml >/dev/null
jq -r '.[] | [.name, .color, .description] | @tsv' .github/labels.yml |
while IFS=$'\t' read -r name color description; do
  printf '%-22s %s  %s\n' "$name" "$color" "$description"
  if [[ ${1:-} == --apply ]]; then
    gh label create "$name" --repo "$repo" --color "$color" --description "$description" --force
  fi
done
