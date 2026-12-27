const aliases = new Map([
  ['feature', 'enhancement'], ['feat', 'enhancement'], ['add', 'enhancement'],
  ['fix', 'bug'], ['bugfix', 'bug'], ['hotfix', 'bug'], ['docs', 'documentation'],
  ['doc', 'documentation'], ['ui', 'design'], ['perf', 'performance'],
  ['deps', 'dependencies'], ['dependabot', 'dependencies'], ['bump', 'dependencies'],
  ['test', 'tests'], ['ci', 'chore'], ['build', 'chore'], ['refactor', 'chore'],
])
const kinds = new Set(aliases.values())
const areas = ['app', 'core', 'protocol', 'composer', 'connect', 'home', 'live', 'review', 'settings', 'thread', 'relay', 'docs', 'build']

function kind(text) {
  const word = text.trim().toLowerCase().match(/^[a-z]+/)?.[0]
  return kinds.has(word) ? word : aliases.get(word)
}

function changes(pr) {
  const checked = new Set()
  for (const match of (pr.body || '').matchAll(/^\s*[-*] \[x\]\s+([a-z]+)[ \t]*$/gim)) {
    const label = kind(match[1])
    if (label) checked.add(label)
  }
  return checked.size ? [...checked] : [kind(pr.head.ref) || kind(pr.title) || 'chore']
}

function areaOf(path) {
  const [root, feature] = path.split('/')
  if (root === '.github' || root === 'tools' || root === 'gradle') return 'build'
  if (root === 'docs' || root === 'licenses' || /^(LICENSE|[^/]+\.md)$/.test(path)) return 'docs'
  if (root === 'testing' || root === 'benchmark') return 'app'
  const area = root === 'feature' ? feature : root
  return areas.includes(area) ? area : 'build'
}

// A tie goes to the first path in GitHub's file list.
function plan(pr, files, events) {
  const current = new Set(pr.labels.map(label => label.name))
  const last = new Map()
  for (const event of events) {
    if (['labeled', 'unlabeled'].includes(event.event)) last.set(event.label.name, event)
  }
  function automatic(name) {
    const event = last.get(name)
    return event?.event === 'labeled' && event.actor?.login === 'github-actions[bot]'
  }

  const counts = new Map()
  for (const file of files) {
    const area = areaOf(file.filename)
    counts.set(area, (counts.get(area) || 0) + 1)
  }
  const wanted = changes(pr)
  const manualArea = [...current].some(name => name.startsWith('area:') && !automatic(name))
  if (!manualArea && counts.size) {
    wanted.push('area: ' + [...counts].sort((a, b) => b[1] - a[1])[0][0])
  }
  const managed = new Set([...kinds, ...areas.map(area => 'area: ' + area)])
  return {
    add: wanted.filter(name => !current.has(name)),
    remove: [...current].filter(name => managed.has(name) && automatic(name) && !wanted.includes(name)),
  }
}

async function run(github, context) {
  const { pulls, issues, repos } = github.rest
  const repo = context.repo
  const number = context.payload.number
  const pull = { ...repo, pull_number: number }
  const issue = { ...repo, issue_number: number }
  // An edit may have arrived while this run was queued.
  const { data: pr } = await pulls.get(pull)
  if (pr.state !== 'open' || pr.base.ref !== 'main') return
  const files = await github.paginate(pulls.listFiles, { ...pull, per_page: 100 })
  const events = await github.paginate(issues.listEvents, { ...issue, per_page: 100 })
  const { add, remove } = plan(pr, files, events)
  if (add.length) await issues.addLabels({ ...issue, labels: add })
  for (const name of remove) await issues.removeLabel({ ...issue, name })

  if (context.payload.action !== 'opened' || pr.user.type !== 'User') return
  const username = pr.user.login
  const { data } = await repos.getCollaboratorPermissionLevel({ ...repo, username })
  if (['admin', 'maintain', 'write'].includes(data.permission)) {
    await issues.addAssignees({ ...issue, assignees: [username] })
  }
}

module.exports = { run, changes, plan, areas, kinds }
