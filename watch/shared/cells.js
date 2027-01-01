// The map comes in squares ("cells"). Close up they are web-map zoom 16, about
// 450 m in Sapporo and 550 m in Taipei; zoomed out we use zoom 13 and 10 with only
// the bigger roads. The watch keeps them in files, so a route that was loaded once
// still shows its map when the phone is gone.
import { prepareShapes } from './mapdraw.js'

export const CLOSE = 16
export const UNITS = 1024 // positions inside a cell are 0..1024
const KEEP = 240 // cells kept on the watch
const RETRY_MS = 5000
const READ_MS = 60 // reading stored squares may take this long per call
const AREA = ['water', 'park']

export const levelFor = (scale) => (scale >= 0.28 ? 16 : scale >= 0.09 ? 13 : 10)

export const cellOf = (lat, lon, z = CLOSE) => {
  const r = (lat * Math.PI) / 180
  const N = 2 ** z
  return [
    Math.floor(((lon + 180) / 360) * N),
    Math.floor(((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2) * N),
  ]
}
const corner = (x, y, z) => ({
  lon: (x / 2 ** z) * 360 - 180,
  lat: (Math.atan(Math.sinh(Math.PI * (1 - (2 * y) / 2 ** z))) * 180) / Math.PI,
})
const keyOf = (x, y, z = CLOSE) => (z === CLOSE ? `${x}_${y}` : `${z}_${x}_${y}`)
const NINE = [[0, 0], [0, -1], [1, 0], [0, 1], [-1, 0], [1, -1], [1, 1], [-1, 1], [-1, -1]]
const nine = (lat, lon, z) => { const [x, y] = cellOf(lat, lon, z); return NINE.map(([dx, dy]) => keyOf(x + dx, y + dy, z)) }

// cell from the phone: { r: [[class, x, y, dx, dy...]], a: [[kind, x, y, dx, dy...]], l: [[name, x, y]] }
export function decodeCell(key, cell, frame) {
  const n = key.split('_').map(Number)
  const [z, x, y] = n.length === 3 ? n : [CLOSE, ...n]
  const a = corner(x, y, z)
  const b = corner(x + 1, y + 1, z)
  const p = frame.toLocal(a.lat, a.lon)
  const q = frame.toLocal(b.lat, b.lon)
  const sx = (q.x - p.x) / UNITS
  const sy = (q.y - p.y) / UNITS
  const shape = (list, name) => {
    const out = []
    let u = 0
    let v = 0
    for (let i = 1; i < list.length; i += 2) {
      u += list[i]
      v += list[i + 1]
      out.push(p.x + u * sx, p.y + v * sy)
    }
    return { c: name(list[0]), p: out }
  }
  return {
    roads: prepareShapes((cell.r || []).map((r) => shape(r, (c) => c))),
    areas: prepareShapes((cell.a || []).map((r) => shape(r, (c) => AREA[c]))),
    labels: (cell.l || []).map(([t, u, v]) => ({ t, x: p.x + u * sx, y: p.y + v * sy })),
  }
}

// files: { read(name), write(name, value), remove(name) }; phone(path) resolves to a cell
export function createCells({ files, phone, clock, onChange }) {
  let index = files.read('cells') || [] // oldest first
  const loaded = new Map()
  let frame = null
  let around = []
  let corridor = []
  let busy = false
  let waitUntil = 0
  let map = { roads: [], areas: [], labels: [] }

  const rebuild = () => {
    map = { roads: [], areas: [], labels: [] }
    for (const c of loaded.values()) {
      map.roads.push(...c.roads)
      map.areas.push(...c.areas)
      map.labels.push(...c.labels)
    }
    onChange()
  }
  const remember = (key) => {
    index = index.filter((k) => k !== key)
    index.push(key)
    while (index.length > KEEP) files.remove(`c_${index.shift()}`)
    files.write('cells', index)
  }

  return {
    get map() { return map },
    get waiting() { return corridor.length },
    has: (key) => index.includes(key),
    // call often with the middle of the picture; reads files at once, asks the phone for the rest
    move(lat, lon, newFrame, z = CLOSE) {
      if (newFrame !== frame) { frame = newFrame; loaded.clear() }
      around = nine(lat, lon, z)
      let changed = false
      for (const k of [...loaded.keys()]) if (!around.includes(k)) { loaded.delete(k); changed = true }
      const from = clock()
      for (const k of around) {
        if (loaded.has(k) || !index.includes(k)) continue
        const cell = files.read(`c_${k}`)
        if (cell) { loaded.set(k, decodeCell(k, cell, frame)); changed = true } else index = index.filter((i) => i !== k)
        if (clock() - from > READ_MS) break // the rest next time, so every step stays short
      }
      if (changed) rebuild()
      this.fetchNext()
    },
    // remember the whole way, so the phone can go away; `middle` and `z` are for the picture of the whole way
    along(route, middle, z) {
      const keys = new Set(middle && z !== CLOSE ? nine(middle.lat, middle.lon, z) : [])
      for (let s = 0; s <= route.total; s += 120) {
        let i = 0
        while (i < route.cum.length - 2 && route.cum[i + 1] < s) i++
        const t = (s - route.cum[i]) / (route.cum[i + 1] - route.cum[i] || 1)
        const px = route.xy[i].x + (route.xy[i + 1].x - route.xy[i].x) * t
        const py = route.xy[i].y + (route.xy[i + 1].y - route.xy[i].y) * t
        for (const [dx, dy] of [[0, 0], [220, 220], [220, -220], [-220, 220], [-220, -220]]) {
          const g = route.frame.toGeo(px + dx, py + dy)
          keys.add(keyOf(...cellOf(g.lat, g.lon)))
        }
      }
      corridor = [...keys].filter((k) => !index.includes(k)).slice(0, KEEP - 30)
    },
    fetchNext() {
      if (busy || clock() < waitUntil) return
      const key = around.find((k) => !index.includes(k)) || corridor.shift()
      if (!key) return
      if (index.includes(key)) return
      busy = true
      phone(`/map?k=${key}`).then(
        (cell) => {
          busy = false
          if (!cell || !cell.r) { waitUntil = clock() + RETRY_MS; if (!around.includes(key)) corridor.push(key); return }
          files.write(`c_${key}`, cell)
          remember(key)
          if (around.includes(key) && frame) { loaded.set(key, decodeCell(key, cell, frame)); rebuild() }
          this.fetchNext()
        },
        () => { busy = false; waitUntil = clock() + RETRY_MS; if (!around.includes(key)) corridor.push(key) },
      )
    },
  }
}
