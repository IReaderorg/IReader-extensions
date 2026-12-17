const paths = {
  menu: 'M4 6h16M4 12h16M4 18h16',
  close: 'M6 6l12 12M6 18L18 6',
  search: 'M18 10a7 7 0 1 1-14 0 7 7 0 1 1 14 0zm-2 5 5 6',
  refresh: 'M20 10a8 8 0 1 0-1.5 7M20 4v6h-6',
  watch: 'M3 12c5-10 13-10 18 0-5 10-13 10-18 0ZM15 12a3 3 0 1 1-6 0 3 3 0 1 1 6 0Z',
  moon: 'M21 13A9 9 0 0 1 11 3a9 9 0 1 0 10 10Z',
  sun: 'M16 12a4 4 0 1 1-8 0 4 4 0 1 1 8 0ZM12 2v2m0 16v2M2 12h2m16 0h2M5 5l1 1m12 12 1 1M5 19l1-1M18 6l1-1',
  build: 'm4 20 9-9m-5-5 3-3 7 4 3 4-3 3-5-5-2 1-3-4Z',
  play: 'M6 4v16l13-8L6 4Z',
  test: 'M9 3H5v18h14V3h-4M9 2h6v4H9zM8 13l3 3 5-6',
  books: 'M3 4h4v16H3zM7 4h5v16H7zM13 5l4-1 4 15-4 1z',
  page: 'M5 3h9l5 5v13H5zM14 3v6h5M9 13h6M9 17h4',
  list: 'M8 6h13M8 12h13M8 18h13M3 6h.1M3 12h.1M3 18h.1',
  book: 'M12 6c-3-3-6-3-10-2v15c4-1 7-1 10 2 3-3 6-3 10-2V4c-4-1-7-1-10 2Zm0 0v15',
  log: 'M4 6l6 6-6 6m8 0h8',
  copy: 'M9 9h11v12H9zM5 15H3V3h11v2',
  external: 'M14 3h7v7M21 3 11 13M10 5H4v15h15v-6',
  check: 'm4 12 5 5L20 6',
  back: 'M20 12H4m6-6-6 6 6 6',
  next: 'M4 12h16m-6-6 6 6-6 6',
  down: 'm6 9 6 6 6-6',
  retry: 'M4 4v6h6M4 10a8 8 0 1 1 1.5 7',
  clock: 'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0ZM12 7v5l3 2',
  alert: 'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0ZM12 7v6m0 3v.1',
  download: 'M12 3v12m-5-5 5 5 5-5M4 16v4h16v-4'
}

export const $ = selector => document.querySelector(selector)

// Values returned by an extension are text, including error messages and book titles.
export function el(tag, cls, ...children) {
  const node = document.createElement(tag)
  if (cls) node.className = cls
  node.append(...children.filter(child => child !== null && child !== undefined))
  return node
}

export function icon(name) {
  const ns = 'http://www.w3.org/2000/svg'
  const svg = document.createElementNS(ns, 'svg')
  svg.setAttribute('viewBox', '0 0 24 24')
  svg.setAttribute('aria-hidden', 'true')
  const path = document.createElementNS(ns, 'path')
  path.setAttribute('d', paths[name])
  svg.append(path)
  return svg
}

export function button(label, symbol, fn, cls = '') {
  const node = el('button', cls, symbol ? icon(symbol) : null, label)
  node.type = 'button'
  node.addEventListener('click', fn)
  return node
}

export function text(tag, content, cls = '') {
  const node = el(tag, cls, content || '')
  node.dir = 'auto'
  return node
}

export function urlFor(value, base) {
  if (!value) return null
  try {
    const url = new URL(value, base || undefined)
    if (['http:', 'https:'].includes(url.protocol) && !url.username && !url.password) return url
  } catch { /* An opaque source key need not be a web URL. */ }
  return null
}

export function link(value, label) {
  const url = urlFor(value)
  if (!url) return text('span', value || 'Unavailable')
  const node = el('a', 'out', label || url.host, icon('external'))
  node.href = url.href
  node.target = '_blank'
  node.rel = 'noopener noreferrer'
  return node
}

export function duration(ms) {
  return ms < 1000 ? ms + ' ms' : (ms / 1000).toFixed(1) + ' s'
}

export async function api(path, { method = 'GET', signal, query } = {}) {
  const params = new URLSearchParams(query).toString()
  const response = await fetch('/api/' + path + (params ? '?' + params : ''), {
    method, signal, cache: 'no-store', redirect: 'error'
  })
  const data = await response.json().catch(() => null)
  if (!response.ok) throw new Error(data?.message || 'Request failed (HTTP ' + response.status + ')')
  if (data === null) throw new Error('The tester returned an invalid response.')
  return data
}

let noticeTimer
export function notify(message, error = false) {
  const node = $('#notice')
  clearTimeout(noticeTimer)
  node.textContent = message
  node.classList.toggle('problem', error)
  node.hidden = false
  noticeTimer = setTimeout(() => { node.hidden = true }, error ? 8000 : 3500)
}

export async function copy(value) {
  try {
    await navigator.clipboard.writeText(value)
    notify('Copied to clipboard')
  } catch {
    notify('Clipboard unavailable. Select and copy the text directly.', true)
  }
}

export function jsonPanel(value) {
  const node = el('details', 'json')
  const raw = JSON.stringify(value, null, 2)
  node.append(el('summary', '', 'Response JSON'), button('Copy JSON', 'copy', () => copy(raw)),
    el('pre', '', raw))
  return node
}
