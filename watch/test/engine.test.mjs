import test from 'node:test'
import assert from 'node:assert/strict'
import { prepareRoute, createNav, pointAt } from '../shared/route.js'
import { createSources } from '../shared/source.js'
import { formatDist } from '../shared/geo.js'
import { LAYOUTS, hitMap } from '../shared/layout.js'
import { packet, geoAt } from './sample.js'

const route = prepareRoute(packet)
const at = (s, dx = 0, dy = 0) => { const p = pointAt(route, s); return geoAt(p.x + dx, p.y + dy) }

test('a whole walk: one early cue, one at the corner, then arrival', () => {
  const nav = createNav(route)
  const cues = []
  for (let s = 0; s <= route.total; s += 1.3) {
    const wobble = Math.sin(s) * 6 // GPS noise of up to 6 m
    const st = nav.update(at(s, wobble, -wobble))
    if (st.cue) cues.push([st.cue, Math.round(s)])
  }
  assert.deepEqual(cues.map((c) => c[0]), ['soon', 'now', 'arrive'])
  assert.ok(Math.abs(cues[1][1] - 497) < 25, `corner cue at ${cues[1][1]}`)
})

test('a scooter is told much earlier than a walker', () => {
  const ride = prepareRoute({ ...packet, way: 'ride' })
  const nav = createNav(ride)
  const cues = []
  for (let s = 0; s <= ride.total; s += 12) { const st = nav.update(at(s)); if (st.cue) cues.push([st.cue, Math.round(497 - s)]) }
  assert.deepEqual(cues.map((c) => c[0]), ['soon', 'now', 'arrive'])
  assert.ok(cues[0][1] > 180 && cues[0][1] <= 200, `first at ${cues[0][1]} m`)
  assert.ok(cues[1][1] > 36 && cues[1][1] <= 50, `second at ${cues[1][1]} m`)
})

test('one bad position is ignored, three in a row mean off route, coming back is noticed', () => {
  const nav = createNav(route)
  for (let s = 0; s < 200; s += 5) nav.update(at(s))
  assert.equal(nav.update(at(200, 80)).off, false)
  assert.equal(nav.update(at(205)).off, false)
  const cues = [1, 2, 3].map(() => nav.update(at(210, 80)).cue)
  assert.deepEqual(cues, [null, null, 'off'])
  const back = nav.update(at(215))
  assert.equal(back.cue, 'back')
  assert.ok(Math.abs(back.s - 215) < 3)
})

test('GPS source: tap switches, a silent one falls back and returns', () => {
  const src = createSources('watch', 0)
  assert.equal(src.read(100).state, 'search')
  const both = (t) => { src.report('watch', { lat: 1, lon: 1, t }); src.report('phone', { lat: 2, lon: 2, t }) }
  both(1000)
  assert.equal(src.read(1000).fix.lat, 1)
  src.toggle(1500)
  assert.equal(src.read(1500).fix.lat, 2)
  // phone goes silent, watch keeps reporting
  let switched = []
  for (let t = 2000; t < 40000; t += 1000) { src.report('watch', { lat: 1, lon: 1, t }); const r = src.read(t); if (r.switched) switched.push([r.switched, t]) }
  assert.equal(switched.length, 1)
  assert.equal(switched[0][0], 'watch')
  assert.equal(src.wanted, 'phone')
  switched = []
  for (let t = 40000; t < 50000; t += 1000) { both(t); const r = src.read(t); if (r.switched) switched.push(r.switched) }
  assert.deepEqual(switched, ['phone'])
})

test('no GPS at all says so instead of switching', () => {
  const src = createSources('watch', 0)
  src.report('watch', { lat: 1, lon: 1, t: 1000 })
  const r = src.read(60000)
  assert.equal(r.state, 'lost')
  assert.equal(r.switched, null)
  assert.equal(r.lastFix.lat, 1)
})

test('distances read naturally', () => {
  assert.deepEqual(formatDist(252), ['250', '公尺'])
  assert.deepEqual(formatDist(996), ['1.0', '公里'])
  assert.deepEqual(formatDist(33), ['35', '公尺'])
  assert.deepEqual(formatDist(12300), ['12', '公里'])
})

test('tap zones on both shapes', () => {
  for (const L of Object.values(LAYOUTS)) {
    assert.equal(hitMap(L, L.W / 2, L.H - 20), 'bottom')
    assert.equal(hitMap(L, L.plus.x, L.plus.y), 'in')
    assert.equal(hitMap(L, L.minus.x, L.minus.y), 'out')
    assert.equal(hitMap(L, L.W / 2, L.top + 60), 'full')
    assert.equal(hitMap(L, L.W / 2, 60), 'top')
    assert.equal(hitMap(L, L.W / 2, 60, true), 'full')
    assert.ok(L.H - L.bottom >= 90)
  }
})
