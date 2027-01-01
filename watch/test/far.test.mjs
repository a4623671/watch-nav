// Long trips: zooming out, scooters, and moving the map with a finger.
import test from 'node:test'
import assert from 'node:assert/strict'
import { createWorld } from './world.mjs'
import { LAYOUTS } from '../shared/layout.js'
import { longRoute, packet } from './sample.js'
import { makeView } from '../shared/mapdraw.js'
import { levelFor } from '../shared/cells.js'

const L = LAYOUTS.round
const BOTTOM = [233, 400]
const ROW = [[233, 130], [233, 222], [233, 314]]
const OUT = [L.minus.x, L.minus.y]
const IN = [L.plus.x, L.plus.y]
const MIDDLE = [233, 200]
const TOP = [233, 60]

async function ride(way = 1, route = longRoute(), wait = 8000) {
  const w = createWorld()
  w.phone.route = route
  await w.pass(1000)
  await w.tap(...ROW[0])
  await w.tap(...ROW[way])
  const g = { lat: route.pts[0][0], lon: route.pts[0][1] }
  w.stay = (ms) => w.pass(ms, () => w.app.watchFix(g.lat, g.lon))
  await w.stay(wait)
  return w
}

test('zooming out ends with the whole route on the screen, quickly drawn', async () => {
  const w = await ride(0)
  let presses = 0
  while (!w.app.state.all && presses < 12) { await w.tap(...OUT); presses++; assert.ok(w.lastOps.length < 420, `${w.lastOps.length} shapes`) }
  assert.ok(w.app.state.all && presses <= 7, `${presses} presses`)
  await w.stay(1000)
  const lines = w.lastOps.filter(([n, p]) => n === 'drawLine' && p.color === 0x2f8cff)
  const xs = lines.flatMap(([, p]) => [p.x1, p.x2])
  const ys = lines.flatMap(([, p]) => [p.y1, p.y2])
  assert.ok(Math.min(...xs) > 70 && Math.max(...xs) < 396, 'between the two buttons')
  assert.ok(Math.min(...ys) > L.top && Math.max(...ys) < L.bottom, `${Math.min(...ys)}..${Math.max(...ys)}`)
  assert.ok(Math.max(...ys) - Math.min(...ys) > 110, 'and large enough to read')
  assert.ok(w.calls.some((c) => /k=1[03]_/.test(c[1])), 'asks for the map with big roads only')
  await w.tap(...OUT)
  assert.ok(w.app.state.all, 'further out there is nothing more to see')
  await w.tap(...IN)
  assert.equal(w.app.state.all, false)
})

test('a tap on the top panel shows the whole route, another one goes back', async () => {
  const w = await ride(0)
  const before = w.app.state.scale
  await w.tap(...TOP)
  assert.ok(w.app.state.all)
  await w.stay(30000)
  assert.ok(w.app.state.all, 'it stays as long as you like')
  await w.tap(...TOP)
  assert.equal(w.app.state.scale, before)
})

test('the picture zooms in for a turn, but not after you chose a zoom yourself', async () => {
  for (const chose of [false, true]) {
    const w = createWorld()
    await w.pass(1000)
    await w.tap(...ROW[0])
    await w.tap(...ROW[0])
    await w.walk(0, 300)
    if (chose) { await w.tap(...OUT); await w.tap(...OUT) }
    const before = w.app.state.scale
    await w.walk(300, 480)
    assert.equal(w.app.state.trip.st.soon, true)
    assert.equal(w.app.state.scale, chose ? before : 1.4)
  }
})

test('the way is asked before the trip, sent to the phone, and remembered', async () => {
  const w = await ride(1, packet, 3000)
  assert.equal(w.calls.find((c) => c[0] === '/route')[2].way, 'ride')
  assert.match(w.says(), /機車路線，以路標為準/)
  const again = createWorld({ store: w.store, t: w.t + 1000 })
  await again.pass(1000)
  await again.tap(...ROW[1])
  assert.match(again.says(), /走路.*機車.*上次用這個/)
  await again.tap(...BOTTOM)
  assert.equal(again.app.mode, 'home')
  await again.tap(...ROW[0])
  assert.equal(again.app.state.trip.way, 'ride', 'going on with the trip keeps its way')
})

test('changing between walking and riding on the way finds a new route at once', async () => {
  const w = await ride(0, packet)
  w.app.back()
  assert.match(w.says(), /改成機車/)
  await w.tap(...ROW[1])
  await w.stay(1000)
  assert.deepEqual(w.calls.filter((c) => c[0] === '/route').map((c) => c[2].way), ['walk', 'ride'])
  assert.match(w.says(), /左轉/)
})

test('no allowed scooter route: says why, points nowhere, and does not ask all the time', async () => {
  const w = createWorld()
  w.phone.route = null
  w.phone.noRoute = 'UNSAFE'
  await w.pass(1000)
  await w.tap(...ROW[0])
  await w.tap(...ROW[1])
  await w.walk(0, 40)
  assert.match(w.says(), /沒有機車路線.*避不開國道或快速道路/)
  assert.equal(w.lastOps.some(([, p]) => p.color === 0xffb020), false, 'no dots straight to the goal')
  assert.ok(w.calls.filter((c) => c[0] === '/route').length <= 1)
})

test('a riding person off the route is not sent back where they came from', async () => {
  const w = await ride(1, packet)
  await w.walk(0, 200, { speed: 10 })
  await w.walk(200, 260, { speed: 10, dx: 90 })
  const asked = w.calls.filter((c) => c[0] === '/route')
  assert.equal(asked.length, 2)
  assert.ok(Math.abs(asked[1][2].heading - 180) < 50, `heading ${asked[1][2].heading}`)
})

test('dragging: only in full screen, the map follows the finger and stays there', async () => {
  const w = await ride(0)
  w.app.drag(50, 0, true)
  assert.equal(w.app.state.look, null, 'not with the panels showing')
  await w.tap(...MIDDLE)
  const was = w.app.state
  const before = makeView(L, { x: was.pos.x, y: was.pos.y, heading: was.heading, scale: was.scale, full: true })
  const place = before.back(200, 150)
  await w.pan(60, 45)
  const now = w.app.state
  const after = makeView(L, { ...now.look, full: true, frac: 0.5 })
  const q = after.to(place.x, place.y)
  assert.ok(Math.abs(q.x - 260) < 2 && Math.abs(q.y - 195) < 2, `the place under the finger went to ${q.x}, ${q.y}`)
  await w.stay(15000)
  assert.equal(w.app.state.look.x, now.look.x, 'stays while you are somewhere else')
  assert.match(w.says(), /回到我的位置/)
  const src = w.app.state.gps.src
  await w.tap(...BOTTOM)
  assert.equal(w.app.state.look, null)
  assert.equal(w.app.state.gps.src, src, 'that button does not change the GPS')
  await w.tap(...BOTTOM)
  await w.stay(1500)
  assert.match(w.says(), /手機 GPS/)
})

test('a dragged map returns by itself, and can be dragged along the whole route', async () => {
  const w = await ride(0)
  await w.tap(...MIDDLE)
  for (let i = 0; i < 4; i++) await w.tap(...OUT)
  for (let i = 0; i < 12; i++) await w.pan(0, 250) // what lies ahead is up, so pull it down
  const s = w.app.state
  const end = s.trip.route.xy[700]
  assert.ok(Math.abs(s.look.y - end.y) < 300 / s.look.scale, 'reaches the end')
  for (let i = 0; i < 30; i++) await w.pan(0, 250)
  assert.ok(Math.abs(w.app.state.look.y - end.y) <= 251 / s.look.scale, 'but not into nowhere')
  await w.stay(1000)
  assert.ok(w.calls.some((c) => new RegExp(`k=${levelFor(s.look.scale)}_`).test(c[1])))
  await w.tap(...IN)
  assert.ok(w.app.state.look, 'zooming keeps the place you looked at')
  await w.stay(21000)
  assert.equal(w.app.state.look, null)
})

test('turn warnings go on while the map is dragged', async () => {
  const w = createWorld()
  await w.pass(1000)
  await w.tap(...ROW[0])
  await w.tap(...ROW[0])
  await w.walk(0, 440)
  await w.tap(...MIDDLE)
  await w.pan(80, 80)
  assert.doesNotMatch(w.says(), /左轉/)
  await w.walk(440, 462)
  assert.ok(w.buzz.includes('soon'))
  assert.ok(w.app.state.look, 'the map stays where you left it')
  assert.match(w.says(), /左轉 · 北1条通/)
  assert.match(w.says(), /回到我的位置/)
})

test('while the finger moves, pictures are light; a slow watch skips some', async () => {
  const w = await ride(0)
  await w.tap(...MIDDLE)
  const full = w.lastOps.length
  let drawn = 0
  w.lastOps = null
  for (let i = 0; i < 20; i++) { w.t += 20; w.app.drag(5, 2, false); if (w.lastOps) { drawn++; assert.ok(w.lastOps.length <= Math.max(full, 260)); w.lastOps = null } }
  assert.ok(drawn >= 4 && drawn <= 8, `${drawn} pictures in 0.4 s`)
  await w.stay(1000)
  assert.equal(w.app.state.look.moving, false, 'the full picture comes back even if the finger left unnoticed')
})

test('an old phone app: says so once, walking still works', async () => {
  const w = createWorld()
  w.phone.v = undefined
  await w.pass(1000)
  assert.match(w.says(), /手機 App 太舊/)
  await w.tap(...ROW[2])
  await w.pass(5000)
  assert.equal(w.app.mode, 'home')
  await w.tap(...ROW[0])
  await w.tap(...ROW[0])
  await w.walk(0, 30)
  assert.match(w.says(), /左轉/)
})
