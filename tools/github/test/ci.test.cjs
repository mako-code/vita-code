const test = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')

// The two events run different matrices. A job in one cannot cover a gap in the other.
test('CI runs each suite once, with complete partitions for settings and the full app', () => {
  const workflow = readFileSync('.github/workflows/ci.yml', 'utf8')
  const matrices = [...workflow.matchAll(/'(\["[^']+"\])'/g)].map(match => JSON.parse(match[1]))
  assert.equal(matrices.length, 2)
  const [full, changes] = matrices
  const partitions = (jobs, suite) => {
    const count = jobs.filter(job => job.startsWith(suite + '-')).length
    assert.ok(count > 1, suite)
    return Array.from({ length: count }, (_, i) => suite + '-' + (i + 1) + '/' + count)
  }
  assert.deepEqual(full.toSorted(), partitions(full, 'full').sort())
  assert.deepEqual(changes.toSorted(), [
    'app', 'release', 'data', 'ui', 'home', 'thread', 'composer', 'review',
    ...partitions(changes, 'settings'),
  ].sort())
})
