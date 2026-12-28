const { execFileSync } = require('node:child_process')

const shards = (name, count) => Array.from({ length: count }, (_, i) => name + '-' + (i + 1) + '/' + count)
const modules = new Map([
  ['app', ['app']],
  ['protocol', ['data']],
  ['core', ['data', ...shards('ui', 2)]],
  ['feature/home', ['home']],
  ['feature/connect', ['home']],
  ['feature/thread', shards('thread', 2)],
  ['feature/composer', shards('composer', 2)],
  ['feature/settings', shards('settings', 2)],
  ['feature/live', ['review']],
  ['feature/review', ['review']],
])

function jobsFor(event, files) {
  if (event === 'schedule' || event === 'workflow_dispatch') return shards('full', 12)
  const all = [...new Set(['tools', 'release'].concat(...modules.values()))]
  if (event !== 'pull_request' || !files?.length) return all

  const needed = new Set(['tools'])
  for (const file of files) {
    if (/[\r\n]/.test(file)) return all
    if (/^(?:CHANGELOG|CODE_OF_CONDUCT|CONTRIBUTING|README|SECURITY)\.md$/.test(file) ||
        /^docs\/.+\.(?:md|png|jpg|webp)$/.test(file)) continue
    // Only unit tests under a module's own test tree are local to it. Shared fixtures,
    // app code, dependencies, the relay and unfamiliar paths get every check.
    const match = /^(feature\/[^/]+|[^/]+)\/src\/test\/.+/.exec(file)
    const jobs = match && modules.get(match[1])
    if (!jobs) return all
    for (const job of jobs) needed.add(job)
  }
  return all.filter(job => needed.has(job))
}

// Compare the checked-out merge against the exact base. Include both sides of
// moves across modules. A shallow checkout or a changed base calls for all jobs.
function changedFiles(base, head) {
  try {
    const git = (...args) => execFileSync('git', args, { encoding: 'utf8' })
    const [, first, second, extra] = git('rev-list', '--parents', '-1', 'HEAD').trim().split(' ')
    if (!base || !head || base !== first || head !== second || extra) return
    return git('diff', '--name-only', '--no-renames', '-z', 'HEAD^1', 'HEAD', '--').split('\0').filter(Boolean)
  } catch {
    console.warn('Could not compare the merge with its base. Running all jobs.')
  }
}

if (require.main === module) {
  const { GITHUB_EVENT_NAME: event, PR_BASE, PR_HEAD } = process.env
  const files = event === 'pull_request' ? changedFiles(PR_BASE, PR_HEAD) : undefined
  console.log('jobs=' + JSON.stringify(jobsFor(event, files)))
}

module.exports = { jobsFor }
