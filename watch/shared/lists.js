// Screens made of big rows or one message: where to go, speaking, choosing, problems.
import { C, fillBox, drawArrow } from './mapdraw.js'
import { drawSource, roundBox } from './hud.js'
import { formatDist } from './geo.js'

const BLUE = 0x14406e
const SOFT = 0x8ec5ff
const CARD = 0x232a33

function card(c, x, y, w, h, color) {
  const r = 22
  for (const [cx, cy] of [[x + r, y + r], [x + w - r, y + r], [x + r, y + h - r], [x + w - r, y + h - r]]) {
    c.drawCircle({ center_x: cx, center_y: cy, radius: r, color })
  }
  fillBox(c, x + r, y, w - 2 * r, h, color)
  fillBox(c, x, y + r, w, h - 2 * r, color)
}

export function drawMic(c, x, y, size, color) {
  const u = size / 10
  const P = (n) => Math.round(n * u)
  c.drawCircle({ center_x: x, center_y: y - P(5), radius: P(3.4), color })
  fillBox(c, x - P(3.4), y - P(5), P(6.8), P(5), color)
  c.drawCircle({ center_x: x, center_y: y, radius: P(3.4), color })
  c.setPaint({ color, line_width: Math.max(3, P(1.4)) })
  const arc = [[-6, -1], [-5, 3], [-2, 5.4], [2, 5.4], [5, 3], [6, -1]]
  for (let i = 1; i < arc.length; i++) {
    c.drawLine({ x1: x + P(arc[i - 1][0]), y1: y + P(arc[i - 1][1]), x2: x + P(arc[i][0]), y2: y + P(arc[i][1]), color, line_width: Math.max(3, P(1.4)) })
  }
  fillBox(c, x - P(0.8), y + P(5), P(1.6), P(4), color)
  fillBox(c, x - P(3.6), y + P(8.4), P(7.2), P(1.6), color)
}

// shorten so it fits the row; CJK letters take a full size, others about half
export function fit(text, size, width) {
  let w = 0
  let out = ''
  for (const ch of String(text)) {
    w += ch.charCodeAt(0) > 0x2e7f ? size : size * 0.56
    if (w > width - size * 0.6) return `${out}…`
    out += ch
  }
  return out
}

function placeRow(c, L, texts, i, p) {
  const R = L.row
  const y = R.y + i * (R.h + R.gap)
  card(c, R.x, y, R.w, R.h, p.fresh ? BLUE : CARD)
  drawArrow(c, 'END', R.x + 40, y + R.h / 2, 20, p.fresh ? SOFT : C.dim)
  const x = R.x + 74
  const w = R.w - 88
  texts[`row${i}`] = { x, y: y + (p.note ? 6 : 20), w, h: 44, size: R.size, text: fit(p.name, R.size, w), color: C.text, align: 'left' }
  if (p.note) texts[`note${i}`] = { x, y: y + 48, w, h: 30, size: 23, text: fit(p.note, 23, w), color: p.fresh ? SOFT : C.dim, align: 'left' }
}

const title = (L, text, color = C.text) => ({ ...L.title, text, color, align: 'center' })

// places: this page's two; pages: [now, all]
export function drawHome(c, L, { places, pages, gps, hint }) {
  const texts = {}
  fillBox(c, 0, 0, L.W, L.H, C.black)
  const more = pages && pages[1] > 1
  texts.title = title(L, more ? `要去哪裡？ ${pages[0]}/${pages[1]}` : '要去哪裡？')
  if (more) {
    const x = L.W / 2
    c.drawPoly({ data_array: [{ x: x - 12, y: 16 }, { x: x + 12, y: 16 }, { x, y: 28 }], color: C.dim })
  }
  places.forEach((p, i) => placeRow(c, L, texts, i, p))
  const R = L.row
  if (!places.length) {
    texts.row0 = { x: R.x, y: R.y + 14, w: R.w, h: 50, size: 30, text: hint[0], color: C.text, align: 'center' }
    texts.note0 = { x: R.x, y: R.y + 70, w: R.w, h: 70, size: 26, text: hint[1], color: C.dim, align: 'center' }
  }
  const y = R.y + 2 * (R.h + R.gap)
  const half = (R.w - R.gap) / 2
  card(c, R.x, y, half, R.h, CARD)
  card(c, R.x + half + R.gap, y, half, R.h, CARD)
  drawMic(c, R.x + 38, y + R.h / 2 - 2, 22, SOFT)
  texts.left = { x: R.x + 62, y: y + 20, w: half - 68, h: 44, size: 30, text: '用說的', color: C.text, align: 'left' }
  drawArrow(c, 'S', R.x + half + R.gap + 36, y + R.h / 2, 20, SOFT)
  texts.right = { x: R.x + half + R.gap + 62, y: y + 20, w: half - 68, h: 44, size: 30, text: '看地圖', color: C.text, align: 'left' }
  return Object.assign(texts, drawSource(c, L, gps))
}

function bottomButton(c, L, texts, text, color = C.text) {
  roundBox(c, L.pill.x, L.pill.y, L.pill.w, L.pill.h, color)
  texts.pill = { ...L.pill, text, color: C.black, align: 'center' }
}

// left: seconds left while recording, or null while the phone is working on it
export function drawSpeak(c, L, { left, part }) {
  const texts = {}
  const y = Math.round(L.H * 0.46)
  fillBox(c, 0, 0, L.W, L.H, C.black)
  texts.title = title(L, left === null ? '正在找地點' : '說出地點')
  c.drawCircle({ center_x: L.W / 2, center_y: y, radius: 88, color: left === null ? CARD : 0xc4372c })
  drawMic(c, L.W / 2, y - 4, 52, C.text)
  texts.big = { x: 40, y: y + 98, w: L.W - 80, h: 40, size: 28, text: left === null ? (part < 1 ? `傳到手機 ${Math.round(part * 100)}%` : '聽懂後給你選') : `說完按一下 · ${left} 秒`, color: C.dim, align: 'center' }
  bottomButton(c, L, texts, '取消', 0xaab2bd)
  return texts
}

// matches: up to 3 of { name, area, m } ; m = metres away or null
export function drawMatches(c, L, { heard, matches }) {
  const texts = {}
  fillBox(c, 0, 0, L.W, L.H, C.black)
  texts.title = title(L, fit(`「${heard}」是哪個？`, L.title.size - 2, L.title.w))
  texts.title.size = L.title.size - 2
  matches.forEach((p, i) => {
    const d = p.m === null || p.m === undefined ? '' : formatDist(p.m).join(' ')
    placeRow(c, L, texts, i, { name: p.name, note: [d, p.area].filter(Boolean).join(' · ') })
  })
  bottomButton(c, L, texts, '再說一次')
  return texts
}

// One message, what to do about it, and one or two buttons (rows 2 and bottom).
export function drawNotice(c, L, { head, lines, color = C.warn, main, second }) {
  const texts = {}
  fillBox(c, 0, 0, L.W, L.H, C.black)
  const R = L.row
  texts.big = { x: R.x, y: R.y - 8, w: R.w, h: 54, size: 38, text: fit(head, 38, R.w), color, align: 'center' }
  lines.forEach((t, i) => { texts[`note${i}`] = { x: R.x, y: R.y + 60 + i * 42, w: R.w, h: 40, size: 28, text: t, color: C.text, align: 'center' } })
  const y = R.y + 2 * (R.h + R.gap)
  card(c, R.x + 30, y, R.w - 60, R.h, BLUE)
  texts.row2 = { x: R.x + 30, y: y + 20, w: R.w - 60, h: 44, size: R.size, text: main, color: C.text, align: 'center' }
  if (second) bottomButton(c, L, texts, second, 0xaab2bd)
  return texts
}
