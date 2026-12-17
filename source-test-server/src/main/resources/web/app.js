import { $, api, button, el, icon, link, notify, text } from './ui.js'
import { checks, forgetReport } from './checks.js'
import { createBrowser } from './reader.js'
import { showLogs } from './logs.js'

let inventory = [], sources = new Map(), selected, currentJob
let reader, lastRequest, refreshId = 0, watcher = false, polling
let previousFocus
const jobs = new Map()
const mobile = matchMedia('(max-width: 820px)')
const pending = job => ['queued', 'building', 'reloading'].includes(job?.state)
const statusName = { ready: 'Ready', issue: 'Error', built: 'Built', build: 'Unbuilt' }
const state = item => item.error ? 'issue' : item.sourceId ? 'ready' : item.built ? 'built' : 'build'
const stored = {
  get(key) { try { return localStorage.getItem('ireader.' + key) } catch { return null } },
  set(key, value) { try { localStorage.setItem('ireader.' + key, value) } catch { /* optional */ } }
}

document.querySelectorAll('[data-icon]').forEach(node => node.prepend(icon(node.dataset.icon)))
function theme(name) {
  document.documentElement.dataset.theme = name
  $('#theme').replaceChildren(icon(name === 'dark' ? 'sun' : 'moon'))
}
theme(stored.get('theme') || (matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'))
$('#theme').onclick = () => {
  const name = document.documentElement.dataset.theme === 'dark' ? 'light' : 'dark'
  stored.set('theme', name)
  theme(name)
}

function picker(open) {
  open = open && mobile.matches
  $('#picker').classList.toggle('open', open)
  $('#open-picker').setAttribute('aria-expanded', String(open))
  $('#shade').hidden = !open
  $('#main').inert = open
  $('.top').inert = open
  if (open) {
    previousFocus = $('#open-picker')
    $('#filter').focus()
  } else {
    if (mobile.matches) previousFocus?.focus()
    previousFocus = null
  }
}
$('#open-picker').onclick = () => picker(true)
$('#close-picker').onclick = $('#shade').onclick = () => picker(false)
mobile.onchange = () => picker(false)
window.addEventListener('keydown', event => {
  if (event.key === 'Escape' && !$('#shade').hidden) picker(false)
  if (event.key === '/' && !event.ctrlKey && !event.metaKey && !event.altKey &&
      !event.target.matches('input,textarea,select,[contenteditable]')) {
    event.preventDefault()
    if (mobile.matches) picker(true)
    $('#filter').focus()
    $('#filter').select()
  }
})

function renderList() {
  const q = $('#filter').value.trim().toLowerCase()
  const lang = $('#lang').value
  const status = $('#status').value
  const filtered = inventory.filter(item => {
    const target = item.target
    return (!lang || target.lang === lang) && (!status || state(item) === status) &&
      [target.name, target.key, target.registeredId, sources.get(item.sourceId)?.baseUrl]
        .some(value => value?.toLowerCase().includes(q))
  })
  const list = $('#sources')
  const fragment = document.createDocumentFragment()
  for (const entry of filtered) {
    const { target } = entry
    const row = button('', null, () => {
      picker(false)
      navigate('/', { target: target.key })
    })
    const name = state(entry)
    const dot = el('span', 'dot ' + name)
    dot.title = statusName[name]
    row.append(dot, text('span', target.name), el('span', 'code', target.lang))
    row.setAttribute('aria-label', [target.name, target.lang, statusName[name]].join(' · '))
    row.title = target.key + ' · ' + statusName[name]
    if (entry.target.key === selected?.target.key) row.setAttribute('aria-current', 'true')
    fragment.append(row)
  }
  list.replaceChildren(fragment)
  $('#count').textContent = filtered.length + (inventory.length === filtered.length ? '' : ' / ' + inventory.length)
  if (!filtered.length) list.append(el('div', 'empty', 'No matching sources.', button('Clear filters', null, () => {
    for (const id of ['#filter', '#lang', '#status']) $(id).value = ''
    renderList()
  })))
}

$('#filter').oninput = $('#lang').onchange = $('#status').onchange = renderList
function navigate(path, query = {}) {
  const url = new URL(path, location.href)
  url.search = new URLSearchParams(query)
  history.pushState(null, '', url)
  showLocation()
  scrollTo(0, 0)
}

function selectSource(entry) {
  selected = entry
  const source = sources.get(entry.sourceId)
  const { target } = entry
  stored.set('target', target.key)
  document.title = target.name + ' · IReader Source Lab'
  $('#name').textContent = target.name
  const key = state(entry)
  $('#state').className = 'badge ' + key
  $('#state').replaceChildren(el('span', 'dot ' + key), statusName[key])
  $('#subtitle').replaceChildren(
    el('span', '', target.lang.toUpperCase()),
    el('span', '', 'v' + target.version)
  )
  if (source?.baseUrl) $('#subtitle').append(el('span', '', link(source.baseUrl)))
  $('#load-error').hidden = !entry.error
  $('#load-error').textContent = entry.error ? entry.error + (source ? ' The last working build is still loaded.' : '') : ''
  checks(entry, source)
  reader = source ? createBrowser(source, navigate) : null
  renderList()
  const row = $('#sources [aria-current=true]')
  const list = $('#sources').getBoundingClientRect()
  const bounds = row?.getBoundingClientRect()
  if (bounds && (bounds.top < list.top || bounds.bottom > list.bottom)) row.scrollIntoView({ block: 'center' })
  renderJob()
}

function showLocation(force = false) {
  if (!inventory.length) return
  const url = new URL(location.href)
  const [, area, id] = url.pathname.split('/')
  const targetKey = url.searchParams.get('target')
  const entry = area === 'browse' && id ? inventory.find(item => item.sourceId === id) ||
    inventory.find(item => item.target.registeredId === id)
    : inventory.find(item => item.target.key === (targetKey || stored.get('target')))
  const unknown = !entry && (id || targetKey)
  lastRequest?.abort()
  showLogs(false)
  if (unknown) {
    $('#workspace').hidden = true
    $('#startup').hidden = false
    $('#startup').replaceChildren(el('h2', '', 'Source unavailable'),
      el('p', 'hint', 'This link refers to a source outside the registered catalog.'),
      button('Show sources', 'back', () => navigate('/')))
    return
  }
  const item = entry || inventory.find(i => i.sourceId) || inventory[0]
  $('#startup').hidden = true
  $('#workspace').hidden = false
  if (force || selected?.target.key !== item.target.key) selectSource(item)
  const tab = area === 'browse' ? 'browse' : url.searchParams.get('tab') === 'logs' ? 'logs' : 'checks'
  document.querySelectorAll('[data-tab]').forEach(button => {
    const current = tab === button.dataset.tab
    if (current) button.setAttribute('aria-current', 'page')
    else button.removeAttribute('aria-current')
    $('#' + button.dataset.tab).hidden = !current
  })
  if (tab === 'logs') showLogs(true)
  if (tab === 'browse') {
    lastRequest = new AbortController()
    if (reader) reader($('#browse'), url, lastRequest.signal)
    else $('#browse').replaceChildren(el('div', 'panel empty', 'Build and load this source to browse books.'))
  }
}

window.onpopstate = () => showLocation()
document.querySelectorAll('[data-tab]').forEach(button => {
  button.onclick = () => {
    if (!selected) return
    const tab = button.dataset.tab
    const params = { target: selected.target.key }
    if (tab === 'logs') params.tab = tab
    navigate(tab === 'browse' ? '/browse' : '/', params)
  }
})

function watchStatus(value) {
  watcher = value
  $('#watch').setAttribute('aria-pressed', String(value))
  $('#watch span').textContent = value ? 'Watching' : 'Watch files'
  $('#watch').title = value ? 'Stop watching files' : 'Rebuild on file changes'
  $('#watch').setAttribute('aria-label', $('#watch').title)
}

function renderJob() {
  if (!selected) return
  const job = jobs.get(selected.target.key)
  currentJob = job
  $('#build').disabled = pending(job)
  $('#build').classList.toggle('primary', !selected.sourceId)
  $('#reload').disabled = !selected.built || pending(job)
  const box = $('#job')
  box.hidden = !job
  if (!job) return
  const running = pending(job)
  box.className = running ? 'progress' : job.state === 'succeeded' ? 'success' : 'problem'
  const title = { queued: 'Queued', building: 'Building', reloading: 'Loading', failed: 'Build failed' }[job.state]
  const label = title ? title + ' · ' + job.message : job.message
  const action = running ? button('Cancel build', 'close', async () => {
    try {
      await api('builds/' + job.id + '/cancel', { method: 'POST' })
      poll()
    } catch (error) { notify(error.message, true) }
  }) : button('Dismiss', null, () => {
    jobs.delete(job.target)
    renderJob()
  })
  box.replaceChildren(text('span', label), action)
}

function schedulePoll() {
  clearTimeout(polling)
  if ([...jobs.values()].some(pending) || watcher) polling = setTimeout(poll, watcher && !pending(currentJob) ? 2600 : 1000)
}

let pollId = 0
const observed = new Map()
async function poll() {
  const token = ++pollId
  clearTimeout(polling)
  try {
    const reports = await api('builds')
    if (token !== pollId) return
    const considered = new Set()
    const changed = new Set()
    for (const job of reports) {
      if (considered.has(job.target)) continue
      considered.add(job.target)
      const key = job.id + job.state
      if (observed.get(job.target) === key) continue
      observed.set(job.target, key)
      jobs.set(job.target, job)
      if (job.state === 'succeeded') {
        changed.add(job.target)
        forgetReport(job.target)
      }
    }
    if (changed.size) await refresh(changed)
    else if (currentJob !== jobs.get(selected?.target.key)) renderJob()
  } catch (error) {
    notify(error.message, true)
  } finally {
    if (token === pollId) schedulePoll()
  }
}

async function refresh(changed) {
  const token = ++refreshId
  try {
    const [targets, loaded, watch] = await Promise.all([api('targets'), api('sources'), api('watch/status')])
    if (token !== refreshId) return
    sources = new Map(loaded.map(source => [source.id, source]))
    inventory = targets.sort((a, b) => a.target.name.localeCompare(b.target.name, 'en', { sensitivity: 'base' }) ||
      a.target.lang.localeCompare(b.target.lang))
    const languages = [...new Set(inventory.map(item => item.target.lang))].sort()
    const lang = $('#lang')
    const before = lang.value
    lang.replaceChildren(new Option('All languages', ''))
    for (const value of languages) lang.add(new Option(value.toUpperCase(), value))
    if (languages.includes(before)) lang.value = before
    watchStatus(watch.watching)
    $('#connection').className = 'dot ready'
    $('#connection-text').textContent = loaded.length + ' of ' + targets.length + ' loaded'
    if (!inventory.length) throw new Error('No sources registered. Rebuild the server with the desired source modules.')
    const current = inventory.find(entry => entry.target.key === selected?.target.key)
    if (current && changed instanceof Set && !changed.has(current.target.key) && current.sourceId === selected.sourceId) {
      // A watched build of another flavor must not reissue the user's open page or reset a form.
      renderList()
      renderJob()
    } else if (current && current.sourceId === selected.sourceId && !$('#browse').hidden && !$('#workspace').hidden) {
      selectSource(current)
    } else {
      showLocation(true)
    }
  } catch (error) {
    if (token !== refreshId) return
    $('#connection').className = 'dot issue'
    $('#connection-text').textContent = 'Refresh failed'
    if (selected) notify(error.message, true)
    else $('#startup').replaceChildren(el('h2', '', 'Cannot load sources'), text('p', error.message, 'hint'),
      button('Retry', 'retry', async () => { await refresh(); poll() }))
  }
}

async function action(control, path, query) {
  control.disabled = true
  try {
    return await api(path, { method: 'POST', query })
  } catch (error) {
    notify(error.message, true)
    return null
  } finally {
    control.disabled = false
  }
}

$('#watch').onclick = async () => {
  const result = await action($('#watch'), 'watch/' + (watcher ? 'stop' : 'start'))
  if (!result) return
  watchStatus(result.watching)
  schedulePoll()
}
$('#scan').onclick = async () => {
  const result = await action($('#scan'), 'reload')
  if (!result) return
  if (result.loaded) {
    for (const entry of inventory) forgetReport(entry.target.key)
  }
  await refresh()
  notify(result.total + ' loaded · ' + result.failures.length + ' errors', Boolean(result.failures.length))
}
$('#reload').onclick = async () => {
  const { name, key } = selected.target
  const result = await action($('#reload'), 'reload/' + encodeURIComponent(name), { target: key })
  if (result) {
    forgetReport(key)
    jobs.delete(key)
    notify(result.message)
  }
  await refresh()
}
$('#build').onclick = async () => {
  const { name, key } = selected.target
  const job = await action($('#build'), 'build/' + encodeURIComponent(name), { target: key })
  if (!job) return
  jobs.set(key, job)
  renderJob()
  poll()
}

await refresh()
if (inventory.length) poll()
