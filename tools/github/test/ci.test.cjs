const test = require('node:test')
const assert = require('node:assert/strict')
const { chmodSync, copyFileSync, existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } = require('node:fs')
const { tmpdir } = require('node:os')
const { join } = require('node:path')
const { spawnSync } = require('node:child_process')

const workflow = readFileSync('.github/workflows/ci.yml', 'utf8')
const matrices = [...workflow.matchAll(/'(\["[^']+"\])'/g)].map(match => JSON.parse(match[1]))
const [full, changes] = matrices

// Run the real script in an empty checkout whose Gradle only prints its arguments.
function run(t, job, { cpus = 4, memory = 16e9, exit = 0 } = {}) {
  const dir = mkdtempSync(join(tmpdir(), 'ci-'))
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  mkdirSync(join(dir, 'tools/github'), { recursive: true })
  mkdirSync(join(dir, 'bin'))
  copyFileSync('tools/github/ci.sh', join(dir, 'tools/github/ci.sh'))
  chmodSync(join(dir, 'tools/github/ci.sh'), 0o755)
  writeFileSync(join(dir, 'gradlew'), `#!/bin/sh\nprintf '%s\\n' "$@"\nexit ${exit}\n`, { mode: 0o755 })
  writeFileSync(join(dir, 'bin/getconf'), `#!/bin/sh
case "$1" in
  _NPROCESSORS_ONLN) echo ${cpus} ;;
  _PHYS_PAGES) ${memory ? 'echo ' + Math.floor(memory / 4096) : 'exit 1'} ;;
  PAGE_SIZE) echo 4096 ;;
  *) exit 1 ;;
esac
`, { mode: 0o755 })
  const result = spawnSync(join(dir, 'tools/github/ci.sh'), [job], {
    encoding: 'utf8', env: { ...process.env, PATH: join(dir, 'bin') + ':' + process.env.PATH },
  })
  return { ...result, args: result.stdout.trim().split('\n') }
}

// The two events run different matrices. A job in one cannot cover a gap in the other.
test('CI runs each suite once, with complete partitions for every sharded suite', () => {
  assert.equal(matrices.length, 2)
  const partitions = (jobs, suite) => {
    const count = jobs.filter(job => job.startsWith(suite + '-')).length
    assert.ok(count > 1, suite)
    return Array.from({ length: count }, (_, i) => suite + '-' + (i + 1) + '/' + count)
  }
  assert.deepEqual(full.toSorted(), partitions(full, 'full').sort())
  assert.deepEqual(changes.toSorted(), [
    'app', 'release', 'data', 'home', 'review',
    ...['ui', 'thread', 'composer', 'settings'].flatMap(suite => partitions(changes, suite)),
  ].sort())
})

test('every module with unit tests runs, and a shard reaches Gradle unchanged', t => {
  const tasks = new Set()
  for (const job of [...changes, ...full]) {
    if (job === 'release') continue
    const { status, stderr, args } = run(t, job)
    assert.equal(status, 0, stderr)
    assert.deepEqual(args.filter(arg => arg.startsWith('-PtestShard')),
      job.includes('-') ? ['-PtestShard=' + job.split('-')[1]] : [], job)
    for (const arg of args) if (/:test(DebugUnitTest)?$/.test(arg)) tasks.add(arg)
    // Only the core module is split by package. A filter elsewhere would drop tests.
    assert.ok(!args.includes('--tests'), job)
    const filters = args.filter(arg => arg.startsWith('-PcoreSuite='))
    const suite = job.split('-')[0]
    assert.deepEqual(filters, ['data', 'ui'].includes(suite) ? [`-PcoreSuite=${suite}`] : [], job)
    assert.equal(args.includes('-PfullAppTests'), suite === 'full', job)
    assert.equal(args.includes('-PappSmoke'), suite === 'app', job)
  }
  const modules = ['protocol', 'core', 'app', ...readdirSync('feature').map(name => 'feature/' + name)]
    .filter(module => existsSync(module + '/src/test'))
  assert.deepEqual([...tasks].sort(), modules
    .map(module => ':' + module.replace('/', ':') + (module === 'protocol' ? ':test' : ':testDebugUnitTest')).sort())
})

test('core tests all belong to one of the two filtered suites', () => {
  const root = 'core/src/test/kotlin/'
  for (const file of readdirSync(root, { recursive: true }).filter(name => name.endsWith('.kt'))) {
    const text = readFileSync(root + file, 'utf8')
    if (/^\s*@Test\b/m.test(text)) assert.match(text, /^package dev\.mako\.vita\.code\.(data|ui)\b/m, file)
  }
})

test('workers follow the CPUs and memory of the runner', t => {
  const workers = options => run(t, 'home', options).args[0]
  assert.equal(workers({ cpus: 4, memory: 16e9 }), '--max-workers=4')
  assert.equal(workers({ cpus: 64, memory: 256e9 }), '--max-workers=4')
  assert.equal(workers({ cpus: 2, memory: 8e9 }), '--max-workers=2')
  assert.equal(workers({ cpus: 4, memory: 8e9 }), '--max-workers=2')
  assert.equal(workers({ cpus: 2, memory: 16e9 }), '--max-workers=2')
  // macOS does not report its physical pages.
  assert.equal(workers({ cpus: 12, memory: 0 }), '--max-workers=2')
})

test('a failing build and an unknown job fail the script', t => {
  assert.equal(run(t, 'thread-1/2', { exit: 1 }).status, 1)
  for (const job of ['nothing', 'home-1/2', 'ui-0/2', 'ui-1']) assert.equal(run(t, job).status, 2, job)
})

test('the required check needs every job, and only pushes to main write the Gradle cache', () => {
  const result = workflow.slice(workflow.indexOf('\n  result:'))
  assert.match(result, /name: CI passed\n/)
  assert.match(result, /if: always\(\)/)
  assert.match(result, /needs: \[checks, android\]/)
  assert.match(result, /needs\.checks\.result \}\}" = success && test "\$\{\{ needs\.android\.result \}\}" = success/)
  assert.match(workflow, /fail-fast: false/)
  assert.doesNotMatch(workflow, /continue-on-error/)
  assert.match(workflow, /cache-read-only: \$\{\{ github\.event_name != 'push' \}\}/)
})
