// A pretend watch, phone and person for shared/app.js. Time only moves when told to.
import { createApp } from '../shared/app.js'
import { prepareRoute, pointAt } from '../shared/route.js'
import { cellOf } from '../shared/cells.js'
import { packet, geoAt, frame, map } from './sample.js'

export function fakeCanvas() {
  const c = { ops: [], setPaint() {} }
  for (const name of ['drawLine', 'drawPoly', 'drawCircle']) c[name] = (p) => {
    for (const v of Object.values(p)) if (typeof v === 'number' && !Number.isFinite(v)) throw new Error(`${name} got ${JSON.stringify(p)}`)
    c.ops.push([name, p])
  }
  return c
}

// the sample streets, cut into cells the way the phone app sends them
function sampleCell(key) {
  const n = key.split('_').map(Number)
  const [z, cx, cy] = n.length === 3 ? n : [16, ...n]
  const N = 2 ** z
  const lon = (x) => (x / N) * 360 - 180
  const lat = (y) => (Math.atan(Math.sinh(Math.PI * (1 - (2 * y) / N))) * 180) / Math.PI
  const a = frame.toLocal(lat(cy), lon(cx))
  const b = frame.toLocal(lat(cy + 1), lon(cx + 1))
  const hit = (s) => s.box[0] < b.x && s.box[2] > a.x && s.box[1] < a.y && s.box[3] > b.y
  const enc = (s, c) => {
    const out = [c]
    let px = 0
    let py = 0
    for (let i = 0; i < s.p.length; i += 2) {
      const u = Math.round(((s.p[i] - a.x) / (b.x - a.x)) * 1024)
      const v = Math.round(((s.p[i + 1] - a.y) / (b.y - a.y)) * 1024)
      out.push(u - px, v - py)
      px = u
      py = v
    }
    return out
  }
  return {
    r: map.roads.filter(hit).filter((r) => z === 16 || r.c < 2).map((r) => enc(r, r.c)),
    a: map.areas.filter(hit).map((r) => enc(r, r.c === 'water' ? 0 : 1)),
    l: map.labels.filter((l) => l.x >= a.x && l.x < b.x && l.y <= a.y && l.y > b.y).map((l) => [l.t, Math.round(((l.x - a.x) / (b.x - a.x)) * 1024), Math.round(((l.y - a.y) / (b.y - a.y)) * 1024)]),
  }
}

export const DEST = { name: '札幌市時計台', lat: packet.pts[5][0], lon: packet.pts[5][1] }

export function createWorld({ shape = 'round', store = new Map(), t = new Date(2026, 5, 1, 14, 20).getTime() } = {}) {
  const w = {
    t,
    store, calls: [], buzz: [], gpsOn: false, awake: false, micOk: true, recorded: new Uint8Array(4000).fill(7),
    phone: {
      on: true, paired: true, gpsFix: null, rev: 1, v: 2,
      places: [{ id: 1, ...DEST, note: '剛從手機送來', fresh: true }, { id: 2, name: '飯店', note: '常用地點', lat: 43.06, lon: 141.35 }],
      route: packet, find: null, parts: 0,
    },
    compass: null,
    texts: {},
    canvas: fakeCanvas(),
  }
  async function answer(path, body) {
    const p = w.phone
    if (path.startsWith('/sync')) return { v: p.v, rev: p.rev, gps: path.endsWith('gps=1') && p.gpsFix ? { ...p.gpsFix, acc: 8, age: 200 } : null }
    if (path === '/places') return { places: p.places }
    if (path === '/route') return p.route ? { ...JSON.parse(JSON.stringify(p.route)), way: body.way } : { err: p.noRoute || 'NONE' }
    if (path.startsWith('/map?k=')) return sampleCell(path.slice(7))
    if (path === '/voice') { p.parts++; return { ok: true } }
    if (path === '/voice/find') return p.find
    throw new Error(`unknown ${path}`)
  }
  w.app = createApp({
    shape,
    canvas: w.canvas,
    show: (texts) => { w.texts = texts; w.lastOps = w.canvas.ops; w.canvas.ops = [] },
    phone: async (path, body) => {
      w.calls.push([path.split('?')[0], path, body && JSON.parse(JSON.stringify(body))])
      await null
      if (!w.phone.on) throw { code: 'PHONE' }
      if (!w.phone.paired) throw { code: 'PAIR' }
      return JSON.parse(JSON.stringify(await answer(path, body)))
    },
    clock: () => w.t,
    files: {
      read: (n) => (store.has(n) ? JSON.parse(store.get(n)) : null),
      write: (n, v) => store.set(n, JSON.stringify(v)),
      remove: (n) => store.delete(n),
    },
    gps: { start: () => (w.gpsOn = true), stop: () => (w.gpsOn = false) },
    compass: { read: () => w.compass },
    vibrate: (k) => w.buzz.push(k),
    mic: { ready: (ok, no) => (w.micOk ? ok() : no()), start: () => true, stop: async () => w.recorded },
    awake: (on) => (w.awake = on),
  })
  const settle = () => new Promise((r) => setImmediate(r))
  w.pass = async (ms, each) => {
    for (let end = w.t + ms; w.t < end;) { w.t += 250; if (each) each(w.t); w.app.tick(); await settle() }
  }
  w.tap = async (x, y) => { w.app.tap(x, y); await settle(); await settle() }
  w.pan = async (dx, dy, steps = 8) => {
    for (let i = 0; i < steps; i++) { w.t += 40; w.app.drag(dx / steps, dy / steps, i === steps - 1); await settle() }
  }
  w.says = () => Object.values(w.texts).map((t) => t.text).join(' | ')
  const route = prepareRoute(packet, frame)
  w.at = (s, dx = 0, dy = 0) => { const p = pointAt(route, s); return geoAt(p.x + dx, p.y + dy) }
  w.route = route
  // walk along the route at 1.3 m/s; who: which receivers can see the sky
  w.walk = async (from, to, { watch = true, phone = false, dx = 0, dy = 0, speed = 1.3 } = {}) => {
    const t0 = w.t
    let last = -1
    await w.pass(((to - from) / speed) * 1000, (t) => {
      const sec = Math.floor((t - t0) / 1000)
      if (sec === last) return
      last = sec
      const g = w.at(from + sec * speed, dx, dy)
      if (watch && w.gpsOn) w.app.watchFix(g.lat, g.lon)
      w.phone.gpsFix = phone ? g : null
    })
  }
  return w
}
