import test from 'node:test'
import assert from 'node:assert/strict'
import { createWorld, DEST } from './world.mjs'
import { LAYOUTS } from '../shared/layout.js'
import { cellOf, createCells, decodeCell } from '../shared/cells.js'
import { makeFrame } from '../shared/geo.js'

const L = LAYOUTS.round
const SWITCH = [233, 420]
const ROW = [[233, 130], [233, 222], [233, 314]]
const VOICE = [120, 314]
const WALK = ROW[0]
const RIDE = ROW[1]

test('whole trip with the watch GPS: place from phone, route, both cues, arrival, home', async () => {
  const w = createWorld()
  await w.pass(1000)
  assert.match(w.says(), /札幌市時計台/)
  assert.equal(w.gpsOn, true, 'GPS starts early on the home screen')
  await w.tap(...ROW[0])
  assert.match(w.says(), /札幌市時計台.*走路.*上次用這個.*機車/)
  await w.tap(...WALK)
  await w.pass(500)
  assert.match(w.says(), /正在找位置/)
  await w.walk(0, 30)
  assert.match(w.says(), /左轉 · 北1条通/)
  assert.equal(w.awake, true)
  await w.walk(30, w.route.total)
  assert.deepEqual(w.buzz.filter((b) => b !== 'tick'), ['soon', 'now', 'arrive'])
  assert.match(w.says(), /到了.*結束導航/)
  assert.equal(w.calls.filter((c) => c[0] === '/route').length, 1, 'asks for the route once')
  await w.tap(...SWITCH)
  assert.equal(w.app.mode, 'home')
  assert.equal(w.awake, false)
  assert.doesNotMatch(w.says(), /接著走/)
})

test('one tap moves to the phone GPS and back, and only the needed receiver runs', async () => {
  const w = createWorld()
  await w.pass(1000)
  await w.tap(...ROW[0])
  await w.tap(...WALK)
  await w.walk(0, 60, { phone: true })
  await w.tap(...SWITCH)
  assert.match(w.says(), /已改用手機 GPS/)
  await w.walk(60, 120, { phone: true })
  assert.equal(w.gpsOn, false, 'watch GPS is off while the phone gives the position')
  assert.equal(w.app.state.gps.src, 'phone')
  assert.ok(Math.abs(w.app.state.trip.st.s - 120) < 8)
  await w.tap(...SWITCH)
  await w.walk(120, 150)
  assert.equal(w.app.state.gps.src, 'watch')
})

test('phone dies on the way: watch GPS takes over, the stored map stays', async () => {
  const w = createWorld()
  await w.pass(1000)
  await w.tap(...SWITCH)
  await w.tap(...ROW[0])
  await w.tap(...WALK)
  await w.walk(0, 100, { phone: true })
  assert.equal(w.app.state.cells.waiting, 0, 'the whole way is stored')
  w.phone.on = false
  await w.walk(100, 200)
  assert.equal(w.app.state.gps.src, 'watch')
  assert.ok(w.app.state.cells.map.roads.length > 10)
  await w.walk(200, w.route.total)
  assert.equal(w.buzz[w.buzz.length - 1], 'arrive')
})

test('walking the wrong way asks for a new route; with no phone it points back', async () => {
  const w = createWorld()
  await w.pass(1000)
  await w.tap(...ROW[0])
  await w.tap(...WALK)
  await w.walk(0, 250)
  await w.walk(250, 262, { dx: 60 })
  assert.ok(w.buzz.includes('off'))
  assert.equal(w.calls.filter((c) => c[0] === '/route').length, 2)
  w.phone.on = false
  await w.pass(16000)
  await w.walk(262, 275, { dx: 60 })
  if (w.app.state.trip.st.off) assert.match(w.says(), /走偏了/)
})

test('weak GPS says so, and the position is remembered', async () => {
  const w = createWorld()
  await w.pass(1000)
  await w.tap(...ROW[0])
  await w.tap(...WALK)
  await w.walk(0, 100)
  await w.pass(20000)
  assert.match(w.says(), /GPS 訊號弱/)
  await w.walk(100, 130)
  assert.doesNotMatch(w.says(), /訊號弱/)
})

test('no route or no phone: direction and straight distance instead of nothing', async () => {
  const w = createWorld()
  await w.pass(1000)
  w.phone.on = false
  await w.tap(...ROW[0])
  await w.tap(...WALK)
  await w.walk(0, 30)
  assert.match(w.says(), /手機沒連線，直線方向/)
  w.phone.on = true
  await w.walk(30, 60)
  assert.match(w.says(), /左轉/, 'finds the route once the phone is back')
})

test('leaving needs a yes; a closed app offers to go on without the phone', async () => {
  const w = createWorld()
  await w.pass(1000)
  await w.tap(...ROW[0])
  await w.tap(...WALK)
  await w.walk(0, 100)
  assert.equal(w.app.back(), true)
  assert.match(w.says(), /結束導航？/)
  await w.tap(...ROW[0])
  assert.match(w.says(), /左轉/)
  w.app.close()
  assert.equal(w.gpsOn, false)
  const again = createWorld({ store: w.store, t: w.t + 60000 })
  again.phone.on = false
  await again.pass(500)
  assert.match(again.says(), /接著走/)
  await again.tap(...ROW[0])
  await again.walk(100, 130)
  assert.match(again.says(), /左轉/)
  again.app.back()
  await again.tap(...SWITCH)
  assert.equal(again.app.mode, 'home')
  assert.equal(again.app.back(), false, 'on the home screen, back leaves the app')
  assert.doesNotMatch(again.says(), /接著走/)
})

test('voice: speak, pick one of three, go', async () => {
  const w = createWorld()
  await w.pass(1000)
  w.phone.find = { heard: '時計台', matches: [
    { name: '札幌市時計台', area: '札幌市中央区', lat: DEST.lat, lon: DEST.lon, m: 708 },
    { name: '時計台通', area: '札幌市', lat: 43.05, lon: 141.36, m: 1500 }] }
  await w.tap(...VOICE)
  assert.match(w.says(), /說出地點.*8 秒/)
  await w.pass(3000)
  await w.tap(233, 200)
  await w.pass(500)
  assert.match(w.says(), /「時計台」是哪個？/)
  assert.match(w.says(), /710 公尺 · 札幌市中央区/)
  assert.equal(w.app.state.trip, null, 'nothing starts by itself')
  assert.equal(w.phone.parts, 2)
  await w.tap(...ROW[0])
  await w.tap(...WALK)
  await w.walk(0, 30)
  assert.match(w.says(), /左轉/)
})

test('voice stops by itself after 8 seconds; cancel sends nothing', async () => {
  const w = createWorld()
  await w.pass(1000)
  w.phone.find = { heard: 'x', matches: [] }
  await w.tap(...VOICE)
  await w.pass(9000)
  assert.match(w.says(), /找不到地點.*我聽到「x」/)
  await w.tap(...ROW[2]) // again
  await w.pass(1000)
  const parts = w.phone.parts
  await w.tap(...SWITCH) // cancel
  await w.pass(9000)
  assert.equal(w.phone.parts, parts)
  assert.equal(w.app.mode, 'home')
})

test('voice problems each say what to do', async () => {
  const cases = [
    [(w) => { w.micOk = false }, /不能用麥克風/],
    [(w) => { w.recorded = null }, /沒聽到聲音/],
    [(w) => { w.phone.on = false }, /手機沒連線/],
    [(w) => { w.phone.paired = false }, /還沒配對/],
    [(w) => { w.phone.find = { code: 'NO_KEY' } }, /還沒有金鑰/],
    [(w) => { w.phone.find = { code: 'WHATEVER' } }, /這次沒成功/],
  ]
  for (const [spoil, says] of cases) {
    const w = createWorld()
    await w.pass(1000)
    spoil(w)
    await w.tap(...VOICE)
    await w.pass(10000)
    assert.match(w.says(), says)
  }
})

test('more than two places: pages by tapping the title or swiping', async () => {
  const w = createWorld()
  for (let i = 0; i < 3; i++) w.phone.places.push({ id: 9 + i, name: `地點${i}`, note: '', lat: 43 + i / 100, lon: 141.3 })
  await w.pass(1000)
  assert.match(w.says(), /1\/3/)
  await w.tap(233, 50)
  assert.match(w.says(), /地點0 .*地點1|地點1/)
  w.app.swipe(true)
  assert.match(w.says(), /3\/3.*地點2/)
})

test('looking at the map only works without a destination', async () => {
  const w = createWorld()
  await w.pass(1000)
  await w.tap(350, 314)
  w.compass = 90
  await w.walk(0, 3)
  await w.pass(5000, () => { const g = w.at(3); w.app.watchFix(g.lat, g.lon) })
  assert.ok(Math.abs(w.app.state.heading - 90) < 5, 'standing still, the compass turns the map')
  assert.equal(w.calls.some((c) => c[0] === '/route'), false)
  await w.tap(...[L.plus.x, L.plus.y])
  assert.equal(w.app.state.zoom, 1.4)
})

test('frames stay small enough to draw quickly', async () => {
  const w = createWorld()
  await w.pass(1000)
  await w.tap(...ROW[0])
  await w.tap(...WALK)
  let most = 0
  await w.walk(0, 300)
  for (let i = 0; i < 4; i++) { await w.tap(L.minus.x, L.minus.y); await w.walk(300 + i * 5, 305 + i * 5); most = Math.max(most, w.lastOps.length) }
  assert.ok(most < 220, `${most} shapes`)
})

test('stored map squares: the oldest go first, files never pile up', async () => {
  const store = new Map()
  const files = {
    read: (n) => (store.has(n) ? JSON.parse(store.get(n)) : null),
    write: (n, v) => store.set(n, JSON.stringify(v)),
    remove: (n) => store.delete(n),
  }
  const cells = createCells({ files, clock: () => 0, onChange() {}, phone: async () => ({ r: [[2, 0, 0, 500, 500]], a: [], l: [] }) })
  const frame = makeFrame(43, 141)
  for (let i = 0; i < 60; i++) {
    cells.move(43 + i * 0.02, 141, frame)
    for (let k = 0; k < 40; k++) await null
    await new Promise((r) => setImmediate(r))
  }
  assert.ok(store.size <= 241, `${store.size} files`)
  const [x, y] = cellOf(43 + 59 * 0.02, 141)
  assert.ok(cells.has(`${x}_${y}`))
  const [ox, oy] = cellOf(43, 141)
  assert.equal(cells.has(`${ox}_${oy}`), false)
})

test('a map square lands in the right place', () => {
  const [x, y] = cellOf(43.0672, 141.3508)
  const frame = makeFrame(43.0672, 141.3508)
  const cell = decodeCell(`${x}_${y}`, { r: [[0, 0, 0, 1024, 1024]], a: [], l: [['站', 512, 512]] }, frame)
  const [x0, y0, x1, y1] = cell.roads[0].p
  assert.ok(x0 <= 0 && x1 >= 0 && y0 >= 0 && y1 <= 0, 'the square contains its own point')
  assert.ok(Math.abs(x1 - x0 - 446) < 8 && Math.abs(y0 - y1 - 446) < 8, `${x1 - x0} x ${y0 - y1} m`)
})
