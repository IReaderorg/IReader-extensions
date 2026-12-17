import { $, api, button, copy, duration, el, icon, jsonPanel, text } from './ui.js'

const steps = [
  ['Browse', 'books', 'Load the first listing'],
  ['Search', 'search', 'Find a book by title'],
  ['Details', 'page', 'Read the title and metadata'],
  ['Chapters', 'list', 'Find the available chapters'],
  ['Content', 'book', 'Fetch a readable chapter']
]

const labels = {
  passed: 'Passed', failed: 'Failed', skipped: 'Skipped', unsupported: 'Unsupported',
  rate_limited: 'Rate limited', blocked: 'Blocked', login_required: 'Login needed',
  network: 'Network', timeout: 'Timed out', webview: 'WebView', empty: 'Empty', pending: 'Pending'
}
const reports = new Map()
let active

function fact(name, value, copyable = false) {
  const display = copyable ? el('code') : text('span', value)
  const detail = el('dd', 'row', display)
  if (copyable) {
    for (const part of value.split(/(?=[:/])/)) display.append(el('wbr'), part)
    const action = button('', 'copy', () => copy(value), 'square')
    action.setAttribute('aria-label', 'Copy ' + name)
    action.title = 'Copy ' + name
    detail.append(action)
  }
  return el('div', 'fact', el('dt', '', name), detail)
}

function renderFacts(entry, source) {
  const { target } = entry
  const list = el('dl', '',
    fact('Source ID', source?.id || target.registeredId, true),
    fact('Module', 'sources/' + target.key.split('/').slice(0, 2).join('/'), true),
    fact('Flavor', target.key.split('/').at(-1)),
    fact('Build task', entry.task, true))
  $('#facts').replaceChildren(list)
  if (source) {
    const listingNames = source.listings.join(', ') || 'Default listing'
    const names = source.filters.map(f => f.name || f.type).join(', ') || 'None'
    const details = el('details', '', el('summary', '', 'Listings and filters'),
      text('p', 'Listings · ' + listingNames), text('p', 'Filters · ' + names))
    $('#facts').append(details, jsonPanel(source))
  }
}

function showReport(state) {
  const results = state?.tests || []
  const rows = steps.map(([title, symbol, hint], i) => {
    const result = results[i]
    const status = result?.status
    const tone = !status || ['skipped', 'unsupported'].includes(status) ? ''
      : ['failed', 'passed'].includes(status) ? status : 'caution'
    const outcome = el('div', 'step-result')
    if (result) {
      outcome.append(el('span', 'badge ' + tone, labels[status] || status))
      if (!['skipped', 'unsupported'].includes(status)) outcome.append(el('time', '', duration(result.timing)))
    }
    return el('li', 'step',
      el('div', 'step-symbol ' + tone, icon(status === 'passed' ? 'check' : symbol)),
      el('div', '', el('strong', '', title), text('p', result?.data || hint)), outcome)
  })
  $('#steps').replaceChildren(...rows)
  const passed = results.filter(test => test.success).length
  const performed = results.filter(test => !['skipped', 'unsupported'].includes(test.status)).length
  $('#summary').textContent = results.length ? passed + ' / ' + performed + ' passed' : ''
  const report = $('#report')
  report.replaceChildren()
  if (state?.loading) report.append(el('div', 'busy', 'Running live checks…'))
  else if (state?.error) report.append(text('p', state.error, 'warning'))
  else if (state) report.append(jsonPanel(state))
}

export function checks(entry, source) {
  active = entry.target.key
  const key = active
  const saved = reports.get(key)
  renderFacts(entry, source)
  showReport(saved)
  $('#check-hint').textContent = source
    ? 'Check this site live, from its first listing to a chapter. Leave the title blank to use the first book.'
    : 'Build and load this source to run checks. Building does not contact the site.'
  $('#check-form').hidden = !source
  $('#check-query').value = saved?.query || ''
  $('#run').disabled = Boolean(saved?.loading)
  $('#check-form').onsubmit = async event => {
    event.preventDefault()
    if (!source || reports.get(key)?.loading) return
    const query = $('#check-query').value.trim()
    const pending = { loading: true, query }
    reports.set(key, pending)
    $('#run').disabled = true
    showReport(pending)
    let next
    try {
      const result = await api('sources/' + encodeURIComponent(source.id) + '/test', { query: { q: query } })
      next = { ...result, query }
    } catch (error) {
      next = { error: error.message, query }
    }
    if (reports.get(key) !== pending) return
    reports.set(key, next)
    if (active === key) {
      $('#run').disabled = false
      showReport(next)
    }
  }
}

export function forgetReport(key) {
  reports.delete(key)
}
