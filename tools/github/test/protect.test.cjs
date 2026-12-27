const test = require('node:test')
const assert = require('node:assert/strict')
const { mkdtempSync, writeFileSync, readFileSync, existsSync, rmSync } = require('node:fs')
const { tmpdir } = require('node:os')
const { join } = require('node:path')
const { spawnSync } = require('node:child_process')

// Only this executable can receive the calls to gh. Save the API bodies for
// the read-back checks and return a page for each paginated request.
function simulated(t, mode, options = {}) {
  const dir = mkdtempSync(join(tmpdir(), 'protection-'))
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  writeFileSync(join(dir, 'gh'), `#!/bin/bash
set -eu
echo "$*" >>"$state/log"
if [[ $1 == label ]]; then exit; fi
path=\${2#repos/mako-code/vita-code}
case "$path" in
  "")
    if [[ \${3:-} == --method ]]; then cat >"$state/settings"
    elif [[ -s "$state/settings" ]]; then cat "$state/settings"
    else printf '{"visibility":"%s","permissions":{"admin":true},"default_branch":"main"}' "$visibility"; fi ;;
  '/rulesets?'*) echo '[[{"id":2,"name":"Protect release tags"}]]' ;;
  /rulesets) cp "$6" "$state/1"; echo '{"id":1}' ;;
  /rulesets/2) if [[ \${3:-} == --method ]]; then cp "$6" "$state/2"; else cat "$state/2"; fi ;;
  /rulesets/1) jq --arg mode "$enforcement" '.enforcement=$mode' "$state/1" ;;
  /topics) if [[ \${3:-} == --method ]]; then cat >"$state/topics"; else cat "$state/topics"; fi ;;
  /labels*) jq -s . .github/labels.yml ;;
  /private-vulnerability-reporting) echo '{"enabled":true}' ;;
  /vulnerability-alerts) exit 0 ;;
  *) exit 2 ;;
esac
`, { mode: 0o755 })
  const result = spawnSync('tools/github/protect.sh', mode ? [mode] : [], {
    encoding: 'utf8',
    env: { PATH: dir + ':' + process.env.PATH, state: dir, visibility: 'public', enforcement: 'active', ...options },
  })
  const log = join(dir, 'log')
  return { ...result, requests: existsSync(log) ? readFileSync(log, 'utf8') : '' }
}

test('protection defaults to an offline dry run', t => {
  const result = simulated(t)
  assert.equal(result.status, 0, result.stderr)
  assert.equal(result.requests, '')
})

test('apply refuses a private repository before any write', t => {
  const result = simulated(t, '--apply', { visibility: 'private' })
  assert.notEqual(result.status, 0)
  assert.doesNotMatch(result.requests, /--method|label create/)
})

test('apply creates, updates and verifies both rulesets and the repository', t => {
  const result = simulated(t, '--apply')
  assert.equal(result.status, 0, result.stderr)
  assert.match(result.requests, /rulesets --method POST/)
  assert.match(result.requests, /rulesets\/2 --method PUT/)
  assert.match(result.requests, /vulnerability-alerts --method PUT/)
  assert.match(result.requests, /label create area: app/)
  assert.doesNotMatch(result.requests, /visibility|DELETE/)
})

test('unexpected enforcement stops configuration', t => {
  const result = simulated(t, '--apply', { enforcement: 'disabled' })
  assert.notEqual(result.status, 0)
  assert.match(result.stderr, /Unexpected rules/)
})
