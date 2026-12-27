const test = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { changes, plan, run, areas, kinds } = require('../pull-request.cjs')
const opened = require('./opened.json')
const edited = require('./edited.json')
const events = require('./events.json')
const files = ['README.md', 'feature/home/src/Home.kt', 'feature/home/src/test/HomeTest.kt'].map(filename => ({ filename }))

async function replay(payload, permission, current = payload.pull_request) {
  const writes = []
  const record = method => async args => writes.push([method, args.labels || args.name || args.assignees])
  const github = {
    rest: {
      pulls: { get: async () => ({ data: current }), listFiles: 'files' },
      issues: { listEvents: 'events', addLabels: record('label'), removeLabel: record('remove'), addAssignees: record('assign') },
      repos: { getCollaboratorPermissionLevel: async () => ({ data: { permission } }) },
    },
    paginate: async method => ({ events, files })[method],
  }
  await run(github, { payload, repo: { owner: 'mako-code', repo: 'vita-code' } })
  return writes
}

test('multiple boxes, one area and only writers assigned', async () => {
  const labels = [['label', ['design', 'tests', 'area: home']]]
  for (const permission of ['admin', 'maintain', 'write']) {
    assert.deepEqual(await replay(opened, permission), [...labels, ['assign', ['mako-code']]])
  }
  for (const permission of ['none', 'read', 'triage']) assert.deepEqual(await replay(opened, permission), labels)
})

test('an edit keeps labels added or reapplied by hand and never reassigns', async () => {
  assert.deepEqual(await replay(edited, 'admin'), [
    ['label', ['bug', 'area: home']], ['remove', 'design'], ['remove', 'area: core'],
  ])
})

test('a human area takes precedence, unknown provenance is preserved', () => {
  assert.deepEqual(plan(edited.pull_request, files, []), { add: ['bug'], remove: [] })
})

test('the current state wins over a queued payload', async () => {
  assert.deepEqual(await replay(edited, 'write', opened.pull_request), [['label', ['design', 'tests', 'area: home']]])
  assert.deepEqual(await replay(opened, 'admin', { ...opened.pull_request, state: 'closed' }), [])
})

test('fallback uses branch, then title, then chore and never arbitrary labels', () => {
  const pr = { ...opened.pull_request, body: '- [x] administrator' }
  assert.deepEqual(changes(pr), ['enhancement'])
  for (const [prefix, label] of [['fix', 'bug'], ['docs', 'documentation'], ['perf', 'performance'], ['dependabot', 'dependencies']]) {
    assert.deepEqual(changes({ ...pr, head: { ref: prefix + '/x' } }), [label])
  }
  assert.deepEqual(changes({ ...pr, head: { ref: 'topic' }, body: null }), ['bug'])
  assert.deepEqual(changes({ ...pr, head: { ref: 'topic' }, title: 'Update text' }), ['chore'])
})

test('label catalog and form match the automation', () => {
  const labels = JSON.parse(readFileSync('.github/labels.yml', 'utf8')).map(l => l.name)
  const template = readFileSync('.github/pull_request_template.md', 'utf8')
  assert.deepEqual(new Set(changes({ body: template.replaceAll('[ ]', '[x]') })), kinds)
  for (const name of [...kinds, ...areas.map(a => 'area: ' + a), 'question']) assert.ok(labels.includes(name), name)
  assert.equal(labels.length, new Set(labels).size)
})
