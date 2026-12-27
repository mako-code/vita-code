#!/bin/sh
# Puts the relay up at Cloudflare and prints the address to enter in the app. Safe to run again: the relay keeps its key.
#   sh publish.sh service-account.json google-services.json
#   some-command-that-prints-the-service-account | sh publish.sh - google-services.json
# The first time it asks for a password, which every phone needs. With --password it asks for a new one.
# Without a file it publishes new code and leaves what the relay was given as it is.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
command -v node >/dev/null || { echo "Node 22 or newer is needed: https://nodejs.org" >&2; exit 1; }
(cd "$here" && node --test --test-reporter=dot test/*.test.js) || { echo "The tests fail, so nothing was published." >&2; exit 1; }
exec node "$here/tools/publish.js" "$@"
