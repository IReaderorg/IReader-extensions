import { api, button, duration, el, icon, jsonPanel, link, text, urlFor } from './ui.js'

function cover(book, source) {
  const frame = el('span', 'cover', icon('book'))
  const url = urlFor(book.cover, source.baseUrl)
  if (url) {
    const image = new Image()
    image.alt = ''
    image.loading = 'lazy'
    image.referrerPolicy = 'no-referrer'
    image.onerror = () => frame.replaceChildren(icon('book'))
    image.src = url.href
    frame.replaceChildren(image)
  }
  return frame
}

function pager(previous, next, caption) {
  const prev = button('Previous', 'back', () => previous())
  const following = button('Next', 'next', () => next())
  prev.disabled = !previous
  following.disabled = !next
  return el('div', 'pager', prev, el('span', '', caption), following)
}

function searchForm(source, params, submit) {
  const form = el('form', 'search-form')
  const field = el('input')
  field.type = 'search'
  field.maxLength = 512
  field.setAttribute('aria-label', 'Book title')
  field.placeholder = 'Search by book title'
  field.value = params.get('q') || ''
  const listing = el('select')
  listing.setAttribute('aria-label', 'Listing')
  for (const name of source.listings) listing.add(new Option(name, name))
  if (!source.listings.length) listing.add(new Option('Default listing', ''))
  if (source.listings.includes(params.get('listing'))) listing.value = params.get('listing')
  const action = el('button', 'primary')
  action.type = 'submit'
  function label() {
    listing.disabled = Boolean(field.value.trim())
    action.replaceChildren(icon('search'), listing.disabled ? 'Search' : 'Browse')
  }
  label()
  field.addEventListener('input', label)
  form.append(field, listing, action)
  form.onsubmit = event => {
    event.preventDefault()
    const q = field.value.trim()
    submit(q ? { q } : (listing.value ? { listing: listing.value } : {}))
  }
  return form
}

// Keys stay opaque. Only the History API receives human-readable navigation URLs.
export function createBrowser(source, navigate) {
  const id = encodeURIComponent(source.id)
  const base = '/browse/' + id
  let list, currentDetails, chapterList
  const open = (page = '', params = {}) => navigate(base + page, params)
  return async function render(host, location, signal) {
    const params = location.searchParams
    const section = location.pathname.split('/')[3]
    const key = params.get('url')
    const novel = section === 'read' ? params.get('novel') : key
    const page = Math.max(1, parseInt(params.get('page'), 10) || 1)
    const options = Object.fromEntries(['q', 'listing'].filter(k => params.has(k)).map(k => [k, params.get(k)]))
    const returnTo = { ...options, page }
    const showList = args => open(args.q ? '/search' : '', args)
    const showBook = value => open('/novel', { ...returnTo, url: value })
    const showChapter = value => open('/read', { ...returnTo, url: value, novel: novel || '' })
    const request = (path, query) => api('sources/' + id + '/' + path, { query, signal })
    const form = searchForm(source, params, args => {
      list = undefined
      showList(args)
    })
    const area = el('div')
    const panel = el('div', 'panel')
    const renderAgain = () => render(host, location, signal)
    const back = (label, fn) => button(label, 'back', fn, 'quiet')
    if (section === 'read' && novel) panel.append(back('Chapters', () => showBook(novel)))
    else if (section === 'novel' || section === 'read') panel.append(back('Results', () => showList(returnTo)))
    else panel.append(form)
    panel.append(area)
    host.replaceChildren(panel)

    async function fetchChapters() {
      if (chapterList?.url !== novel) chapterList = await request('chapters', { url: novel })
      return chapterList.chapters
    }

    async function results() {
      const listKey = JSON.stringify(returnTo)
      if (list?.key !== listKey) list = { key: listKey, value: await request('search', returnTo) }
      const result = list.value
      const cards = el('div', 'books')
      for (const book of result.results) {
        const card = button('', null, () => showBook(book.key), 'book')
        card.disabled = !book.key?.trim()
        card.append(cover(book, source), el('span', '', text('span', book.title || 'Untitled'),
          book.author ? text('small', book.author) : null))
        cards.append(card)
      }
      area.replaceChildren(el('div', 'result-caption', result.results.length + ' books',
        el('span', '', duration(result.timing))), cards)
      if (!result.results.length) area.append(el('div', 'empty', 'No books found. Try another listing or title.'))
      const change = page => showList({ ...options, page })
      if (page > 1 || result.hasNextPage) area.append(pager(page > 1 ? () => change(page - 1) : null,
        result.hasNextPage ? () => change(page + 1) : null, 'Page ' + page))
      area.append(jsonPanel(result))
    }

    async function details() {
      if (currentDetails?.url !== key) currentDetails = await request('details', { url: key })
      const book = currentDetails.manga
      const info = el('div', 'description', text('h2', book.title || 'Untitled'),
        text('p', [book.author, book.status, ...(book.genres || [])].filter(Boolean).join(' · '), 'subtle'),
        text('p', book.description))
      const linkUrl = urlFor(book.key, source.baseUrl)
      if (linkUrl) info.append(link(linkUrl.href, 'View on site'))
      area.replaceChildren(el('div', 'book-details', cover(book, source), info),
        el('p', 'subtle', 'Details · ' + duration(currentDetails.timing)))
      const section = el('div', 'busy', 'Loading chapters…')
      area.append(section)
      const chapters = await fetchChapters()
      const filter = el('input')
      filter.type = 'search'
      filter.placeholder = 'Filter chapters'
      filter.setAttribute('aria-label', 'Filter chapters')
      const count = el('h3')
      const rows = el('div', 'chapter-list')
      function filterChapters() {
        const query = filter.value.trim().toLowerCase()
        const matching = chapters.filter(c => c.name.toLowerCase().includes(query))
        count.textContent = matching.length + ' chapters'
        rows.replaceChildren()
        const chunk = document.createDocumentFragment()
        for (const chapter of matching) {
          const row = button('', null, () => showChapter(chapter.key))
          row.disabled = !chapter.key?.trim()
          row.append(text('span', chapter.name || chapter.key))
          if (chapter.dateUpload > 0) row.append(el('time', '', new Date(chapter.dateUpload).toLocaleDateString()))
          chunk.append(row)
        }
        rows.append(chunk)
        if (!matching.length) rows.append(el('p', 'empty', query ? 'No matching chapters.' : 'No chapters returned.'))
      }
      filter.oninput = filterChapters
      filterChapters()
      section.className = 'chapters'
      section.replaceChildren(el('div', 'result-caption', count, el('span', '', duration(chapterList.timing))),
        filter, rows, jsonPanel({ details: currentDetails, chapters: chapterList }))
    }

    async function read() {
      const response = await request('content', { url: key })
      const { content, images, embeddedImages } = response.content
      const article = el('article', 'reader')
      const title = text('h2', response.content.title || 'Chapter')
      const chars = content.reduce((n, line) => n + line.length, 0)
      article.append(title, el('p', 'subtle', [chars + ' characters', duration(response.timing)].join(' · ')))
      for (const line of content) article.append(text('p', line))
      for (const [index, path] of images.entries()) {
        const url = urlFor(path, source.baseUrl)
        if (!url) continue
        const img = new Image()
        img.alt = 'Page ' + (index + 1)
        img.loading = 'lazy'
        img.referrerPolicy = 'no-referrer'
        img.src = url.href
        article.append(img)
      }
      if (embeddedImages) {
        article.append(el('p', 'subtle', embeddedImages + ' embedded images. Open this chapter in IReader to view them.'))
      } else if (!chars && !images.length) {
        article.append(el('p', 'warning', 'No readable content returned. Check the chapter in IReader with WebView.'))
      }
      area.replaceChildren(article)
      if (novel) {
        try {
          const chapters = await fetchChapters()
          const index = chapters.findIndex(chapter => chapter.key === key)
          if (index >= 0) {
            title.textContent = chapters[index].name || title.textContent
            const move = n => chapters[n]?.key ? () => showChapter(chapters[n].key) : null
            area.append(pager(move(index - 1), move(index + 1), (index + 1) + ' / ' + chapters.length))
          }
        } catch (error) {
          if (!signal.aborted) area.append(text('p', 'Could not load chapter navigation. ' + error.message, 'warning'))
        }
      }
      area.append(jsonPanel(response))
    }

    if (location.pathname === '/browse' || location.pathname === '/browse/') {
      area.append(el('p', 'empty', 'Choose a listing or enter a book title to browse this source.'))
      return
    }
    area.append(el('div', 'busy', 'Contacting ' + source.name + '…'))
    try {
      if (section === 'read' && key) await read()
      else if (section === 'novel' && key) await details()
      else await results()
    } catch (error) {
      if (signal.aborted) return
      area.querySelector('.busy')?.remove()
      area.append(text('p', error.message, 'warning'), button('Retry', 'retry', renderAgain))
    }
  }
}
