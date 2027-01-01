// Draws the map: everything is straight lines, filled polygons and circles,
// because those are what the watch draws fast (about 1 ms each, per another
// project that measured it on an Active 2 Round). So we draw only what shows.
import { pointAt } from './route.js'

export const C = {
  // no blue but the route and water: on the real screen greyish blue roads looked just like the route
  ground: 0x131313, water: 0x12405f, park: 0x1b4028,
  // big, middle, small, footpath, stream, railway
  road: [0xc4ae78, 0x8f8a80, 0x5c5954, 0x4f5f4a, 0x12405f, 0x7d5f86],
  route: 0x2f8cff, edge: 0xffffff, done: 0x59616c,
  text: 0xffffff, dim: 0xaab2bd, black: 0x000000,
  watch: 0x35d07f, phone: 0x55a8ff, warn: 0xffb020, bad: 0xff5a4f, line: 0x2b323c, turn: 0xffd60a,
}
const ROAD_M = [14, 9, 6, 3, 5, 2]
const ROAD_MIN = [8, 6, 4, 2, 3, 3]
const FAR_MIN = [5, 3, 2, 1, 3, 2]
const FAR = 0.28 // below this many pixels per metre the map has bigger roads only
const ORDER = [4, 3, 2, 1, 0, 5]
const MAX_LINES = 240 // keeps a picture under about a third of a second
const MOVING_LINES = 70 // while a finger drags the map

// (x, y) is drawn in the middle of the screen, `frac` of the way down the map
export function makeView(L, { x, y, heading, scale, full, frac = 0.68 }) {
  const top = full ? 0 : L.top
  const a = (heading * Math.PI) / 180
  const cos = Math.cos(a)
  const sin = Math.sin(a)
  const cx = L.W / 2
  const cy = Math.round(top + (L.bottom - top) * frac)
  return {
    top, bottom: L.bottom, W: L.W, cx, cy, scale, heading,
    reach: Math.hypot(L.W / 2, Math.max(cy - top, L.bottom - cy)) / scale,
    to(px, py) {
      const dx = px - x
      const dy = py - y
      return {
        x: Math.round(cx + (dx * cos - dy * sin) * scale),
        y: Math.round(cy - (dx * sin + dy * cos) * scale),
      }
    },
    // the other way round: metres for a place on the screen
    back(sx, sy) {
      const a1 = (sx - cx) / scale
      const b1 = (cy - sy) / scale
      return { x: x + a1 * cos + b1 * sin, y: y - a1 * sin + b1 * cos }
    },
    x, y,
  }
}

const outside = (v, a, b, m = 12) =>
  (a.x < -m && b.x < -m) || (a.x > v.W + m && b.x > v.W + m) ||
  (a.y < v.top - m && b.y < v.top - m) || (a.y > v.bottom + m && b.y > v.bottom + m)

// keep only the part of a polygon that is on the map (the watch would fill it all)
function clip(pts, v) {
  const sides = [
    [(p) => p.x >= 0, (a, b) => cross(a, b, 'x', 0)],
    [(p) => p.x <= v.W, (a, b) => cross(a, b, 'x', v.W)],
    [(p) => p.y >= v.top, (a, b) => cross(a, b, 'y', v.top)],
    [(p) => p.y <= v.bottom, (a, b) => cross(a, b, 'y', v.bottom)],
  ]
  let out = pts
  for (const [inside, at] of sides) {
    const next = []
    for (let i = 0; i < out.length; i++) {
      const a = out[(i + out.length - 1) % out.length]
      const b = out[i]
      if (inside(a) !== inside(b)) next.push(at(a, b))
      if (inside(b)) next.push(b)
    }
    out = next
    if (out.length < 3) return []
  }
  return out
}
function cross(a, b, key, edge) {
  const t = (edge - a[key]) / (b[key] - a[key])
  return { x: Math.round(a.x + (b.x - a.x) * t), y: Math.round(a.y + (b.y - a.y) * t) }
}

// leaves out points that are too close together to see
function thin(pts, step) {
  const out = []
  pts.forEach((q, i) => {
    const prev = out[out.length - 1]
    if (prev && i + 1 < pts.length && Math.abs(q.x - prev.x) + Math.abs(q.y - prev.y) < step) return
    out.push(q)
  })
  return out
}
const bends = (a, b, d) => {
  const t = Math.abs(Math.atan2(b.y - a.y, b.x - a.x) - Math.atan2(d.y - b.y, d.x - b.x))
  return Math.min(t, 2 * Math.PI - t) > 0.3
}

function strokeLine(c, v, pts, color, width, joints) {
  c.setPaint({ color, line_width: width })
  for (let i = 1; i < pts.length; i++) {
    const a = pts[i - 1]
    const b = pts[i]
    if (outside(v, a, b, width)) continue
    c.drawLine({ x1: a.x, y1: a.y, x2: b.x, y2: b.y, color, line_width: width })
    if (joints && i + 1 < pts.length && b.y > v.top && b.y < v.bottom && bends(a, b, pts[i + 1])) {
      c.drawCircle({ center_x: b.x, center_y: b.y, radius: Math.round(width / 2), color })
    }
  }
}

const near = (shape, v) =>
  shape.box[0] < v.x + v.reach && shape.box[2] > v.x - v.reach && shape.box[1] < v.y + v.reach && shape.box[3] > v.y - v.reach

// shapes come as flat [x0, y0, x1, y1, ...] in metres
export function prepareShapes(list) {
  return list.map((s) => {
    const box = [Infinity, Infinity, -Infinity, -Infinity]
    for (let i = 0; i < s.p.length; i += 2) {
      box[0] = Math.min(box[0], s.p[i])
      box[1] = Math.min(box[1], s.p[i + 1])
      box[2] = Math.max(box[2], s.p[i])
      box[3] = Math.max(box[3], s.p[i + 1])
    }
    return { ...s, box }
  })
}
const tiny = (shape, v, px) => Math.max(shape.box[2] - shape.box[0], shape.box[3] - shape.box[1]) * v.scale < px
function project(shape, v) {
  const step = v.scale < 0.05 ? 10 : 6 // pixels
  const out = []
  for (let i = 0; i < shape.p.length; i += 2) {
    const q = v.to(shape.p[i], shape.p[i + 1])
    const prev = out[out.length - 1]
    if (prev && i + 2 < shape.p.length && Math.abs(q.x - prev.x) + Math.abs(q.y - prev.y) < step) continue
    out.push(q)
  }
  return out
}

export function fillBox(c, x, y, w, h, color) {
  c.drawPoly({ data_array: [{ x, y }, { x: x + w, y }, { x: x + w, y: y + h }, { x, y: y + h }], color })
}

// orange dots from you towards a point, as far as the map shows
function dots(c, v, here, to) {
  const a = v.to(here.x, here.y)
  const b = v.to(to.x, to.y)
  const len = Math.hypot(b.x - a.x, b.y - a.y) || 1
  for (let d = 28; d < Math.min(len, 400); d += 20) {
    const p = { x: Math.round(a.x + ((b.x - a.x) * d) / len), y: Math.round(a.y + ((b.y - a.y) * d) / len) }
    if (p.x < 0 || p.x > v.W || p.y < v.top + 5 || p.y > v.bottom - 5) break
    c.drawCircle({ center_x: p.x, center_y: p.y, radius: 5, color: C.warn })
  }
}

// moving = a finger is dragging the map, so draw only the main things
// map: { roads: [{ c, p, box }], areas: [{ c: 'water'|'park', p, box }] }; nav may be null (map only)
export function drawMap(c, v, { map, route, nav, here, heading = v.heading, weak, goal, moving }) {
  fillBox(c, 0, v.top, v.W, v.bottom - v.top, C.ground)
  for (const a of map.areas) {
    if (moving || !near(a, v) || tiny(a, v, 8)) continue
    const poly = clip(project(a, v), v)
    if (poly.length > 2) c.drawPoly({ data_array: poly, color: C[a.c] })
  }
  const lines = [[], [], [], [], [], []]
  const count = [0, 0, 0, 0, 0, 0]
  for (const r of map.roads) {
    if (r.c === 3 && v.scale < 0.8) continue
    if (moving && r.c > 1) continue
    if (!near(r, v) || (v.scale < FAR && tiny(r, v, 7))) continue
    const pts = project(r, v)
    let shown = 0
    for (let i = 1; i < pts.length; i++) if (!outside(v, pts[i - 1], pts[i])) shown++
    if (!shown) continue
    lines[r.c].push(pts)
    count[r.c] += shown
  }
  // too much for one picture: first the footpaths go, then the small streets
  let total = count.reduce((a, b) => a + b, 0)
  const far = v.scale < FAR
  const most = moving ? MOVING_LINES : MAX_LINES
  for (const cls of [3, 2, 5, 4, 1]) {
    if (total <= most || (cls !== 3 && v.scale >= 0.8 && !moving)) break
    lines[cls] = []
    total -= count[cls]
  }
  // from very far away even the big roads are too many; the longest say the most
  if (far && total > most) {
    const size = (pts) => pts.reduce((sum, q, i) => (i ? sum + Math.hypot(q.x - pts[i - 1].x, q.y - pts[i - 1].y) : 0), 0) / pts.length
    const kept = lines[0].map((pts) => [size(pts), pts]).sort((a, b) => b[0] - a[0])
    lines[0] = []
    for (let n = 0, i = 0; i < kept.length && n < most; i++) { lines[0].push(kept[i][1]); n += kept[i][1].length - 1 }
  }
  for (const cls of ORDER) {
    const width = Math.max(far ? FAR_MIN[cls] : ROAD_MIN[cls], Math.round(ROAD_M[cls] * v.scale))
    for (const pts of lines[cls]) strokeLine(c, v, pts, C.road[cls], width, false)
  }

  if (route) {
    const part = (s0, s1) => {
      const a = pointAt(route, s0)
      const b = pointAt(route, s1)
      return thin([a, ...route.xy.slice(a.seg + 1, b.seg + 1), b].map((p) => v.to(p.x, p.y)), 7)
    }
    const w = Math.max(far ? 8 : 12, Math.round(8 * v.scale))
    const s = nav ? nav.s : 0
    // how much of the route can be in the picture, also when its middle isn't you
    const away = here ? Math.hypot(here.x - v.x, here.y - v.y) : 0
    const span = away > v.reach / 2 || far ? route.total : v.reach * 2.5
    if (s > 1) strokeLine(c, v, part(Math.max(0, s - span), s), C.done, w - 2, !far)
    const ahead = part(s, Math.min(route.total, s + span))
    if (!moving) strokeLine(c, v, ahead, C.edge, w + (far ? 4 : 6), !far)
    strokeLine(c, v, ahead, C.route, w, true)
    if (nav && nav.next.k !== 'END' && nav.next.k !== 'S') {
      const t = pointAt(route, nav.next.s)
      const q = v.to(t.x, t.y)
      if (q.y > v.top + 14 && q.y < v.bottom - 14) {
        c.drawCircle({ center_x: q.x, center_y: q.y, radius: Math.round(w * 0.8), color: C.edge })
        c.drawCircle({ center_x: q.x, center_y: q.y, radius: Math.round(w * 0.45), color: C.route })
      }
    }
    const end = route.xy[route.xy.length - 1]
    const e = v.to(end.x, end.y)
    if (e.y > v.top + 40 && e.y < v.bottom - 6 && e.x > 20 && e.x < v.W - 20) {
      c.drawPoly({ data_array: [{ x: e.x, y: e.y }, { x: e.x - 15, y: e.y - 25 }, { x: e.x + 15, y: e.y - 25 }], color: C.bad })
      c.drawCircle({ center_x: e.x, center_y: e.y - 30, radius: 17, color: C.bad })
      c.drawCircle({ center_x: e.x, center_y: e.y - 30, radius: 7, color: C.edge })
    }
    if (nav && nav.off) dots(c, v, here, pointAt(route, nav.s))
  } else if (goal && here) dots(c, v, here, goal)

  // you, pointing where you face
  const q = here ? v.to(here.x, here.y) : { x: v.cx, y: v.cy }
  if (q.x < -25 || q.x > v.W + 25 || q.y < v.top + 4 || q.y > v.bottom - 4) return
  const a = ((heading - v.heading) * Math.PI) / 180
  const P = (dx, dy) => ({ x: Math.round(q.x + dx * Math.cos(a) - dy * Math.sin(a)), y: Math.round(q.y + dx * Math.sin(a) + dy * Math.cos(a)) })
  const me = weak ? 0x8a939e : 0xffffff
  c.drawCircle({ center_x: q.x, center_y: q.y, radius: 23, color: me })
  c.drawCircle({ center_x: q.x, center_y: q.y, radius: 19, color: weak ? 0x59616c : 0x1668d8 })
  c.drawPoly({ data_array: [P(0, -14), P(10, 10), P(0, 4), P(-10, 10)], color: me })
}

// Up to three place names, where they don't cover you, each other or the zoom buttons.
export function pickLabels(v, labels = [], here) {
  const out = []
  const me = here ? v.to(here.x, here.y) : { x: v.cx, y: v.cy }
  for (const l of labels) {
    const q = v.to(l.x, l.y)
    const w = l.t.length * 22 + 6
    const box = { x: Math.round(q.x - w / 2), y: q.y - 14, w, h: 28 }
    if (box.x < 80 || box.x + w > v.W - 80 || box.y < v.top + 22 || box.y + 28 > v.bottom - 4) continue
    const hit = (o) => box.x < o.x + o.w && o.x < box.x + w && box.y < o.y + o.h && o.y < box.y + 28
    if (hit({ x: me.x - 26, y: me.y - 26, w: 52, h: 52 }) || out.some(hit)) continue
    out.push({ ...box, text: l.t })
    if (out.length === 3) break
  }
  return out
}

// Turn arrows, as thick lines with a triangle head. size = half the height.
export function drawArrow(c, kind, x, y, size, color) {
  const u = size / 10
  const P = (ax, ay) => ({ x: Math.round(x + ax * u), y: Math.round(y + ay * u) })
  const w = Math.round(size * 0.34)
  const line = (pts) => {
    c.setPaint({ color, line_width: w })
    for (let i = 1; i < pts.length; i++) {
      c.drawLine({ x1: pts[i - 1].x, y1: pts[i - 1].y, x2: pts[i].x, y2: pts[i].y, color, line_width: w })
      if (i + 1 < pts.length) c.drawCircle({ center_x: pts[i].x, center_y: pts[i].y, radius: Math.round(w / 2), color })
    }
  }
  const head = (tip, dir) => {
    const a = (dir * Math.PI) / 180
    const f = (along, side) => P(tip[0] + Math.sin(a) * along + Math.cos(a) * side, tip[1] - Math.cos(a) * along + Math.sin(a) * side)
    c.drawPoly({ data_array: [f(5, 0), f(-1, 5.6), f(-1, -5.6)], color })
  }
  const m = kind[kind.length - 1] === 'L' ? -1 : 1
  if (kind === 'L' || kind === 'R') {
    line([P(-4 * m, 10), P(-4 * m, -3), P(4 * m, -3)])
    head([5 * m, -3], 90 * m)
  } else if (kind === 'SL' || kind === 'SR') {
    line([P(-3 * m, 10), P(-3 * m, 1), P(3 * m, -5)])
    head([3.4 * m, -5.4], 45 * m)
  } else if (kind === 'HL' || kind === 'HR') {
    line([P(-4 * m, 10), P(-4 * m, -7), P(3 * m, 1)])
    head([3.4 * m, 1.4], 135 * m)
  } else if (kind === 'U') {
    line([P(5, 10), P(5, -6), P(-5, -6), P(-5, 3)])
    head([-5, 3.5], 180)
  } else if (kind === 'O') {
    c.drawCircle({ center_x: P(0, -2).x, center_y: P(0, -2).y, radius: Math.round(7.5 * u), color })
    c.drawCircle({ center_x: P(0, -2).x, center_y: P(0, -2).y, radius: Math.round(4 * u), color: C.black })
    line([P(0, 11), P(0, 5)])
  } else if (kind === 'END') {
    c.drawPoly({ data_array: [P(0, 10), P(-6, -1), P(6, -1)], color })
    c.drawCircle({ center_x: P(0, -3).x, center_y: P(0, -3).y, radius: Math.round(7 * u), color })
    c.drawCircle({ center_x: P(0, -3).x, center_y: P(0, -3).y, radius: Math.round(2.8 * u), color: C.black })
  } else {
    line([P(0, 10), P(0, -4)])
    head([0, -5], 0)
  }
}
