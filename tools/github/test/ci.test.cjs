const test = require('node:test')
const assert = require('node:assert/strict')
const { chmodSync, copyFileSync, existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } = require('node:fs')
const { tmpdir } = require('node:os')
const { join } = require('node:path')
const { execFileSync, spawnSync } = require('node:child_process')

const workflow = readFileSync('.github/workflows/ci.yml', 'utf8')
const { jobsFor } = require('../ci-jobs.cjs')
const full = jobsFor('schedule')
const changes = jobsFor('push').filter(job => job !== 'tools')

// Run the real script in an empty checkout with a controllable Gradle stub.
function run(t, job, { cpus = 4, memory = 16e9, mac = false, exit = 0, script = '' } = {}) {
  const dir = mkdtempSync(join(tmpdir(), 'ci-'))
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  mkdirSync(join(dir, 'tools/github'), { recursive: true })
  mkdirSync(join(dir, 'bin'))
  mkdirSync(join(dir, 'jdk/include'), { recursive: true })
  writeFileSync(join(dir, 'bin/c++'), `#!/bin/sh
case "$*" in *feature/live/src/main/cpp/loopback.cpp*) ;; *) exit 2 ;; esac
while [ "$#" -gt 1 ]; do
  if [ "$1" = -o ]; then printf 'JNI' > "$2"; exit; fi
  shift
done
exit 2
`, { mode: 0o755 })
  copyFileSync('tools/github/ci.sh', join(dir, 'tools/github/ci.sh'))
  chmodSync(join(dir, 'tools/github/ci.sh'), 0o755)
  writeFileSync(join(dir, 'gradlew'), `#!/bin/sh\nprintf '%s\\n' "$@"\n${script}\nexit ${exit}\n`, { mode: 0o755 })
  writeFileSync(join(dir, 'bin/sleep'), '#!/bin/sh\nexit 0\n', { mode: 0o755 })
  writeFileSync(join(dir, 'bin/getconf'), `#!/bin/sh
case "$1" in
  _NPROCESSORS_ONLN) echo ${cpus} ;;
  _PHYS_PAGES) ${memory && !mac ? 'echo ' + Math.floor(memory / 4096) : 'exit 1'} ;;
  PAGE_SIZE) echo 4096 ;;
  *) exit 1 ;;
esac
`, { mode: 0o755 })
  writeFileSync(join(dir, 'bin/sysctl'), `#!/bin/sh
[ "$*" = '-n hw.memsize' ] && ${mac ? 'echo ' + memory : 'exit 1'}
`, { mode: 0o755 })
  const result = spawnSync(join(dir, 'tools/github/ci.sh'), [job], {
    encoding: 'utf8', env: {
      ...process.env, GITHUB_ACTIONS: 'true', PATH: join(dir, 'bin') + ':' + process.env.PATH,
      JAVA_HOME: join(dir, 'jdk'), VITA_TERMINAL_LIB: '', VITA_LOOPBACK_LIB: '',
    },
  })
  return { ...result, args: result.stdout.trim().split('\n') }
}

test('review supplies the host loopback library to Gradle and removes it afterwards', t => {
  const result = run(t, 'review', { script: 'test -s "$VITA_LOOPBACK_LIB" || exit 1; echo "$VITA_LOOPBACK_LIB"' })
  assert.equal(result.status, 0, result.stderr)
  const library = result.args.at(-1)
  assert.match(library, /loopback\.so$/)
  assert.ok(!existsSync(library))
})

// The two events run different matrices. A job in one cannot cover a gap in the other.
test('CI runs each suite once, with complete partitions for every sharded suite', () => {
  assert.deepEqual(jobsFor('workflow_dispatch'), full)
  assert.deepEqual(jobsFor('push'), ['tools', ...changes])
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
    // Gradle then compares the JUnit reports with the compiled tests.
    assert.ok(args.includes('-PverifyTests'), job)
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
  assert.equal(workers({ cpus: 64, memory: 256e9 }), '--max-workers=5')
  assert.equal(workers({ cpus: 8, memory: 16e9 }), '--max-workers=4')
  assert.equal(workers({ cpus: 4, memory: 32e9 }), '--max-workers=4')
  assert.equal(workers({ cpus: 2, memory: 8e9 }), '--max-workers=2')
  assert.equal(workers({ cpus: 4, memory: 8e9 }), '--max-workers=2')
  assert.equal(workers({ cpus: 2, memory: 16e9 }), '--max-workers=2')
  // macOS reports bytes through sysctl instead of physical pages.
  assert.equal(workers({ cpus: 12, memory: 34359738368, mac: true }), '--max-workers=5')
  assert.equal(workers({ cpus: 8, memory: 17179869184, mac: true }), '--max-workers=4')
  assert.equal(workers({ cpus: 8, memory: 8589934592, mac: true }), '--max-workers=2')
  // Nothing is assumed about a machine that reports neither.
  assert.equal(workers({ cpus: 12, memory: 0 }), '--max-workers=2')
})

test('only Maven Central rate limits get bounded retries, with the original shard', t => {
  const limited = "Could not GET 'https://repo.maven.apache.org/maven2/group/module.pom'.\nReceived status code 429 from server: Too Many Requests"
  const first = `if [ ! -f attempted ]; then touch attempted; echo "${limited}"; exit 1; fi`
  const recovered = run(t, 'settings-1/2', { script: first })
  assert.equal(recovered.status, 0)
  assert.equal(recovered.args.filter(arg => arg === '-PtestShard=1/2').length, 2)
  const twice = first + `\nif [ ! -f retried ]; then touch retried; echo "${limited}"; exit 1; fi`
  const cold = run(t, 'composer-2/2', { script: twice })
  assert.equal(cold.status, 0)
  assert.equal(cold.args.filter(arg => arg === '-PtestShard=2/2').length, 3)
  const regression = run(t, 'data', { script: first + '\necho "There were failing tests"', exit: 5 })
  assert.equal(regression.status, 5)
  assert.equal(regression.args.filter(arg => arg === '-PcoreSuite=data').length, 2)
  const persistent = run(t, 'home', { script: `echo "${limited}"`, exit: 7 })
  assert.equal(persistent.status, 7)
  assert.equal(persistent.args.filter(arg => arg === ':feature:connect:testDebugUnitTest').length, 3)
  for (const error of [limited + '\n10 tests completed, 1 failed', limited.replace('429', '404'),
    limited.replace('repo.maven.apache.org', 'example.org'), 'There were failing tests']) {
    const failed = run(t, 'app', { script: `echo "${error}"`, exit: 1 })
    assert.equal(failed.status, 1)
    assert.equal(failed.args.filter(arg => arg === '-PappSmoke').length, 1)
  }
})

test('a failing build and an unknown job fail the script', t => {
  assert.equal(run(t, 'thread-1/2', { exit: 1 }).status, 1)
  for (const job of ['nothing', 'home-1/2', 'ui-0/2', 'ui-1']) assert.equal(run(t, job).status, 2, job)
})

test('the required check needs every job, and only pushes to main write the Gradle cache', () => {
  const result = workflow.slice(workflow.indexOf('\n  result:'))
  assert.match(result, /name: CI passed\n/)
  assert.match(result, /if: always\(\)/)
  assert.match(result, /needs: \[select, android\]/)
  assert.match(result, /needs\.select\.result \}\}" = success && test "\$\{\{ needs\.android\.result \}\}" = success/)
  assert.ok(workflow.includes('fromJSON(needs.select.outputs.jobs)'))
  assert.match(workflow, /fail-fast: false/)
  assert.doesNotMatch(workflow, /continue-on-error/)
  assert.match(workflow, /cache-read-only: \$\{\{ github\.event_name != 'push' \}\}/)
})

test('only documentation and tests local to a module narrow a pull request', () => {
  const pr = files => jobsFor('pull_request', files)
  assert.deepEqual(pr(['README.md', 'docs/demo.png']), ['tools'])
  assert.deepEqual(pr(['feature/thread/src/test/kotlin/ReplyTest.kt', 'docs/DESIGN.md']),
    ['tools', 'thread-1/2', 'thread-2/2'])
  assert.deepEqual(pr(['protocol/src/test/kotlin/A.kt', 'core/src/test/kotlin/B.kt']),
    ['tools', 'data', 'ui-1/2', 'ui-2/2'])
  assert.deepEqual(pr(['feature/connect/src/test/kotlin/C.kt', 'feature/live/src/test/kotlin/D.kt']),
    ['tools', 'home', 'review'])
  const all = jobsFor('push')
  for (const file of ['app/src/main/Main.kt', 'feature/thread/build.gradle.kts', 'licenses/README.md',
    'testing/ui/Shared.kt', 'relay/test/address.json', 'future/src/test/One.kt', 'docs/demo.md\nx', '.github/workflows/ci.yml']) {
    assert.deepEqual(pr(['README.md', file]), all, file)
  }
  assert.deepEqual(pr([]), all)
  assert.deepEqual(pr(undefined), all)
  assert.deepEqual(jobsFor('push', ['README.md']), all)
})

test('a move from production into a test directory still runs every job', t => {
  const dir = mkdtempSync(join(tmpdir(), 'ci-diff-'))
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  const sandbox = { PATH: process.env.PATH, HOME: dir, GIT_CONFIG_NOSYSTEM: '1' }
  const git = (...args) => execFileSync('git', ['-c', 'user.name=CI', '-c', 'user.email=ci@example.invalid',
    ...args], { cwd: dir, env: sandbox, encoding: 'utf8' }).trim()
  git('init', '-q')
  mkdirSync(join(dir, 'core/src/main'), { recursive: true })
  mkdirSync(join(dir, 'core/src/test'), { recursive: true })
  writeFileSync(join(dir, 'core/src/main/A.kt'), 'class A')
  git('add', '.')
  git('commit', '-qm', 'base')
  const base = git('rev-parse', 'HEAD')
  const select = (head, expectedBase = base) => {
    const env = { ...sandbox, GITHUB_EVENT_NAME: 'pull_request', PR_BASE: expectedBase, PR_HEAD: head }
    const result = execFileSync(process.execPath, [join(__dirname, '../ci-jobs.cjs')], { cwd: dir, env, encoding: 'utf8' })
    assert.match(result, /^jobs=/)
    return JSON.parse(result.slice('jobs='.length))
  }
  writeFileSync(join(dir, 'README.md'), 'Intro')
  git('add', '.')
  git('commit', '-qm', 'docs')
  const docs = git('rev-parse', 'HEAD')
  const merge = head => git('update-ref', 'HEAD', git('commit-tree', head + '^{tree}', '-p', base, '-p', head, '-m', 'test merge'))
  merge(docs)
  assert.deepEqual(select(docs), ['tools'])
  assert.deepEqual(select(docs, docs), jobsFor('push'))
  git('mv', 'core/src/main/A.kt', 'core/src/test/A.kt')
  git('commit', '-qm', 'move')
  const moved = git('rev-parse', 'HEAD')
  merge(moved)
  assert.deepEqual(select(moved), jobsFor('push'))
})
