import { $, api, el, notify, text } from './ui.js'

let timer, request
let messages = []
let visible = false

function filtered() {
  const search = $('#log-filter').value.trim().toLowerCase()
  return messages.filter(entry => [entry.tag, entry.message, entry.throwable].join(' ').toLowerCase().includes(search))
}

function render() {
  const rows = filtered().map(entry => el('div', 'entry',
    el('time', '', entry.timestamp), ' ', text('strong', entry.level, entry.level), ' ', text('span', entry.tag),
    text('p', entry.message), entry.throwable ? text('p', entry.throwable, 'subtle') : null))
  $('#entries').replaceChildren(...(rows.length ? rows : [
    el('p', 'empty', messages.length ? 'No matching messages.' : 'No messages at this level yet.')
  ]))
}

async function refresh() {
  clearTimeout(timer)
  request?.abort()
  const controller = new AbortController()
  request = controller
  try {
    messages = await api('logs', {
      signal: controller.signal, query: { limit: 500, level: $('#log-level').value }
    })
    render()
  } catch (error) {
    if (!controller.signal.aborted) notify(error.message, true)
  } finally {
    if (visible && !controller.signal.aborted && $('#auto-logs').checked) timer = setTimeout(refresh, 3000)
  }
}

export function showLogs(show) {
  visible = show
  clearTimeout(timer)
  request?.abort()
  if (visible) refresh()
}

$('#auto-logs').onchange = refresh
$('#log-filter').oninput = render
$('#log-level').onchange = refresh
$('#refresh-logs').onclick = refresh
$('#clear-logs').onclick = async () => {
  try {
    await api('logs/clear', { method: 'POST' })
    await refresh()
  } catch (error) {
    notify(error.message, true)
  }
}
$('#save-logs').onclick = () => {
  const selected = filtered()
  if (!selected.length) return notify('No matching messages to save.')
  const url = URL.createObjectURL(new Blob([JSON.stringify(selected, null, 2)], { type: 'application/json' }))
  const anchor = el('a')
  anchor.href = url
  anchor.download = 'ireader-logs.json'
  anchor.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
