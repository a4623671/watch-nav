import { makeFrame, dist, bearing, turnBy } from './geo.js'

// packet from the phone: { pts: [[lat, lon]...], steps: [{ i, k, name }], dist, time }
//   i = index in pts where the step happens; k = kind (see KIND_TEXT); name = street after it
export const KIND_TEXT = {
  S: '直走',
  L: '左轉',
  R: '右轉',
  SL: '靠左',
  SR: '靠右',
  HL: '左後方轉',
  HR: '右後方轉',
  U: '迴轉',
  X: '過馬路',
  UP: '上樓梯',
  DOWN: '下樓梯',
  END: '抵達',
}

export function prepareRoute(packet, frame = makeFrame(packet.pts[0][0], packet.pts[0][1])) {
  const xy = packet.pts.map(([lat, lon]) => frame.toLocal(lat, lon))
  const cum = [0]
  for (let i = 1; i < xy.length; i++) cum.push(cum[i - 1] + dist(xy[i - 1], xy[i]))
  const steps = packet.steps.map((s) => ({ ...s, s: cum[s.i] }))
  return { frame, xy, cum, steps, total: cum[cum.length - 1], time: packet.time, packet }
}

export function pointAt(route, s) {
  const { xy, cum } = route
  let i = 0
  while (i < xy.length - 2 && cum[i + 1] <= s) i++
  const len = cum[i + 1] - cum[i] || 1
  const t = Math.max(0, Math.min(1, (s - cum[i]) / len))
  return {
    x: xy[i].x + (xy[i + 1].x - xy[i].x) * t,
    y: xy[i].y + (xy[i + 1].y - xy[i].y) * t,
    seg: i,
    heading: bearing(xy[i], xy[i + 1]),
  }
}

// Nearest place on the route. Parts far from where we were cost extra, so a
// route that passes the same corner twice doesn't make us jump ahead.
export function snap(route, p, lastS) {
  let best = null
  for (let i = 0; i + 1 < route.xy.length; i++) {
    const a = route.xy[i]
    const b = route.xy[i + 1]
    const dx = b.x - a.x
    const dy = b.y - a.y
    const len2 = dx * dx + dy * dy
    if (!len2) continue
    const t = Math.max(0, Math.min(1, ((p.x - a.x) * dx + (p.y - a.y) * dy) / len2))
    const d = Math.hypot(p.x - a.x - dx * t, p.y - a.y - dy * t)
    const s = route.cum[i] + Math.sqrt(len2) * t
    const jump = lastS === null ? 0 : Math.max(0, Math.abs(s - lastS) - 60) * 0.3
    if (!best || d + jump < best.cost) best = { d, s, cost: d + jump }
  }
  return best
}

const SOON_M = 40
const NOW_M = 12
const ARRIVE_M = 15
const OFF_M = 30
const OFF_FIXES = 3

// Follows a walker along a route. Call with every position; `cue` is set once
// per event: soon, now, off, back, arrive.
export function createNav(route) {
  let s = null
  let offCount = 0
  let off = false
  let arrived = false
  const told = {}

  return {
    route,
    update(pos) {
      const p = route.frame.toLocal(pos.lat, pos.lon)
      const hit = snap(route, p, s)
      offCount = hit.d > OFF_M ? offCount + 1 : 0
      const wasOff = off
      off = offCount >= OFF_FIXES
      if (!offCount) s = s === null || hit.s > s - 20 || wasOff ? hit.s : s
      if (s === null) s = hit.s

      let k = 0
      while (k < route.steps.length - 1 && route.steps[k].s <= s + 2) k++
      const next = route.steps[k]
      const toNext = Math.max(0, next.s - s)
      const remaining = Math.max(0, route.total - s)

      let cue = null
      if (off && !wasOff) cue = 'off'
      else if (wasOff && !off) cue = 'back'
      else if (!off && !arrived && remaining < ARRIVE_M) {
        arrived = true
        cue = 'arrive'
      } else if (!off && !arrived && next.k !== 'S' && next.k !== 'END') {
        const stage = toNext <= NOW_M ? 'now' : toNext <= SOON_M ? 'soon' : null
        if (stage && told[k] !== 'now' && told[k] !== stage) {
          told[k] = stage
          cue = stage
        }
      }
      return {
        s, p, off, arrived, offBy: hit.d, next, toNext, remaining, cue,
        secsLeft: route.total ? (route.time * remaining) / route.total : 0,
        soon: !off && !arrived && toNext <= SOON_M && next.k !== 'END',
      }
    },
  }
}

export { bearing, turnBy }
