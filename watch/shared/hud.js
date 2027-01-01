// The map screen's panels. Shapes go on the canvas; words are returned as
// { id: { x, y, w, h, size, color, text, align } } for the page's text widgets.
import { formatDist } from './geo.js'
import { KIND_TEXT } from './route.js'
import { C, fillBox, drawArrow } from './mapdraw.js'

const clock = (ms) => {
  const d = new Date(ms)
  return `${d.getHours()}:${String(d.getMinutes()).padStart(2, '0')}`
}

export function roundBox(c, x, y, w, h, color) {
  const r = Math.round(h / 2)
  c.drawCircle({ center_x: x + r, center_y: y + r, radius: r, color })
  c.drawCircle({ center_x: x + w - r, center_y: y + r, radius: r, color })
  fillBox(c, x + r, y, w - 2 * r, h, color)
}

// Both choices always show; the lit one is in use. Returns the words.
export function drawSource(c, L, gps) {
  const P = L.pill
  const lit = gps.state && gps.state !== 'ok' ? C.warn : C[gps.src]
  const wide = Math.round(P.w * 0.62)
  const first = gps.src === 'watch'
  roundBox(c, P.x, P.y, P.w, P.h, 0x2c343e)
  roundBox(c, first ? P.x : P.x + P.w - wide, P.y, wide, P.h, lit)
  const left = { ...P, w: first ? wide : P.w - wide, align: 'center' }
  const right = { ...P, x: P.x + left.w, w: P.w - left.w, align: 'center' }
  return {
    srcWatch: { ...left, text: first ? '手錶 GPS' : '手錶', color: first ? C.black : C.dim },
    srcPhone: { ...right, text: first ? '手機' : '手機 GPS', color: first ? C.dim : C.black },
  }
}

// rough width of a distance number, to centre arrow + number + unit as one group
const numWidth = (n, size) => [...n].reduce((sum, ch) => sum + (ch === '.' ? 0.3 : 0.6) * size, 0)

// st: { nav, gps: { src, state }, full, toast, rerouting, noPhone, loading, dest, plan, straight, now }
export function drawHud(c, L, st) {
  const { nav, gps } = st
  const texts = {}
  const put = (id, box, text, color = C.text, align = 'center') => { texts[id] = { ...box, text, color, align } }
  const weak = gps.state !== 'ok'

  if (!st.full || st.peek) {
    fillBox(c, 0, 0, L.W, L.top, C.black)
    const T = L.turn
    const wide = { x: L.street.x, y: T.y - 36, w: L.street.w, h: 72, size: 42 }
    const group = (kind, number, unit, color) => {
      const size = unit ? T.num : 44
      const nw = Math.round(unit ? numWidth(number, size) : number.length * size) + 6
      const uw = unit ? unit.length * T.unit + 6 : 0
      const x = Math.round(T.cx - (T.arrow * 1.7 + 14 + nw + uw) / 2)
      drawArrow(c, kind, x + Math.round(T.arrow * 0.85), T.y, T.arrow, color)
      const tx = x + Math.round(T.arrow * 1.7) + 14
      put('big', { x: tx, y: T.y - 36, w: nw, h: 72, size }, number, color, 'left')
      if (unit) put('unit', { x: tx + nw, y: T.y - 20, w: uw, h: 50, size: T.unit }, unit, color, 'left')
    }
    if (weak) {
      put('big', wide, gps.state === 'search' ? '正在找位置' : 'GPS 訊號弱', C.warn)
      put('small', L.street, gps.state === 'search' ? '到看得到天空的地方比較快' : '先照最後的位置走', C.dim)
    } else if (!nav) {
      if (!st.dest) {
        put('big', wide, '附近地圖')
        put('small', L.street, st.noPhone ? '手機沒連線' : st.loading ? '地圖下載中' : '', C.dim)
      } else if (st.plan === 'unsafe') {
        put('big', wide, '沒有機車路線', C.warn)
        put('small', L.street, '避不開國道或快速道路')
      } else if (st.plan === 'finding') {
        put('big', wide, '正在找路')
        put('small', L.street, st.dest, C.dim)
      } else {
        const [n, unit] = formatDist(st.straight)
        group('S', n, unit, C.warn)
        put('small', L.street, st.noPhone ? '手機沒連線，直線方向' : '找不到路線，直線方向', C.dim)
      }
    } else if (nav.arrived) {
      group('END', '到了', '', C.watch)
      put('small', L.street, st.dest)
    } else if (nav.off) {
      group('U', '走偏了', '', C.bad)
      put('small', L.street, st.noPhone ? '跟著橘點走回路線' : st.rerouting ? '正在重新找路' : '跟著橘點走回路線')
    } else {
      const hot = nav.soon ? C.turn : C.text
      const [n, unit] = formatDist(nav.toNext)
      group(nav.next.k, n, unit, hot)
      const name = nav.next.k === 'END' ? st.dest : nav.next.name
      put('small', L.street, name ? `${KIND_TEXT[nav.next.k]} · ${name}` : KIND_TEXT[nav.next.k])
    }
  }

  // zoom
  for (const [side, at] of [['-', L.minus], ['+', L.plus]]) {
    c.drawCircle({ center_x: at.x, center_y: at.y, radius: 30, color: C.black })
    fillBox(c, at.x - 13, at.y - 3, 26, 6, C.text)
    if (side === '+') fillBox(c, at.x - 3, at.y - 13, 6, 26, C.text)
  }

  // bottom: what is left, and the GPS switch. The whole panel is one button.
  fillBox(c, 0, L.bottom, L.W, L.H - L.bottom, C.black)
  if (st.look) {
    const w = Math.min(270, L.W - 60)
    roundBox(c, Math.round((L.W - w) / 2), L.bottom + 10, w, 60, C.phone)
    put('end', { x: Math.round((L.W - w) / 2), y: L.bottom + 10, w, h: 60, size: 32 }, '回到我的位置', C.black)
    return texts
  }
  if (st.toast) put('rest', L.rest, st.toast, C.warn)
  else if (nav && !nav.arrived) {
    const [n, unit] = formatDist(nav.remaining)
    const min = Math.max(1, Math.round(nav.secsLeft / 60))
    put('rest', L.rest, `剩 ${n} ${unit} · ${clock(st.now + nav.secsLeft * 1000)} 到`, C.text)
    texts.rest.min = min
  }
  if (nav && nav.arrived) {
    roundBox(c, L.pill.x, L.pill.y, L.pill.w, L.pill.h, C.text)
    put('end', L.pill, '結束導航', C.black)
  } else Object.assign(texts, drawSource(c, L, gps))
  return texts
}
