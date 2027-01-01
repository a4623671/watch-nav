// The real page and the real phone relay together, with a pretend watch system and
// a pretend phone app behind fetch().
import './hooks.mjs'
import test from 'node:test'
import assert from 'node:assert/strict'
import { packet } from './sample.js'

const wait = (ms) => new Promise((r) => setTimeout(r, ms))
const w = (globalThis.__watch = {
  width: 466, height: 466, widgets: [], drawn: 0, files: new Map(), buzz: [], settings: new Map(), bytes: 0, speech: new Uint8Array(5000).fill(9), fix: null,
})
let page
globalThis.Page = (p) => (page = p)
globalThis.AppSideService = (s) => (w.service = s)
await import('../app-side/index.js')
await import('../page/index.js')
const says = () => w.widgets.filter((x) => x.type === 'TEXT').map((x) => x.options.text).join(' | ')
const canvas = () => w.widgets.find((x) => x.type === 'CANVAS')
const tap = async (x, y) => { canvas().on.down({ x, y }); canvas().on.up({ x: x + 4, y }); await wait(40) }

test('page, relay and phone app talk to each other', async () => {
  const asked = []
  globalThis.fetch = async (o) => {
    asked.push(o)
    const path = o.url.replace('http://127.0.0.1:18466', '')
    if (o.headers['X-Watch'].length !== 32) return { status: 403, body: '{}' }
    const body = path.startsWith('/sync') ? { v: 2, rev: 5 }
      : path === '/places' ? { places: [{ name: '札幌市時計台', note: '剛從手機送來', fresh: true, lat: packet.pts[5][0], lon: packet.pts[5][1] }] }
      : path === '/route' ? packet
      : path === '/voice' ? { ok: true }
      : path === '/voice/find' ? { heard: '時計台', matches: [{ name: '札幌市時計台', area: '札幌市', lat: packet.pts[5][0], lon: packet.pts[5][1], m: 700 }] }
      : { r: [[2, 0, 0, 1000, 1000]], a: [], l: [] }
    return { status: 200, body: JSON.stringify(body) } // some phones give text
  }
  page.build()
  await wait(700)
  assert.match(says(), /札幌市時計台/)
  assert.ok(w.widgets.filter((x) => x.type === 'TEXT').every((x) => x.enabled === false), 'taps reach the canvas')
  assert.equal(new Set(asked.map((o) => o.headers['X-Watch'])).size, 1, 'one name tag')
  assert.ok(w.gps.on)
  await tap(233, 130)
  assert.match(says(), /走路.*機車/)
  await tap(233, 130)
  w.fix = packet.pts[0]
  w.gps.cb()
  await wait(700)
  assert.match(says(), /左轉 · 北1条通/)
  assert.ok(w.bright > 1e6)

  canvas().on.down({ x: 100, y: 250 }); canvas().on.up({ x: 300, y: 250 })
  assert.doesNotMatch(says(), /結束導航？/, 'a swipe is not a tap')
  // full screen: a finger moves the map, and the same swipe to the right no longer leaves
  await tap(233, 300)
  canvas().on.down({ x: 100, y: 250 })
  for (let x = 110; x <= 300; x += 10) canvas().on.move({ x, y: 250 })
  assert.equal(w.gesture('right'), true)
  canvas().on.up({ x: 300, y: 250 })
  assert.match(says(), /回到我的位置/)
  assert.doesNotMatch(says(), /結束導航？/)
  await tap(233, 400)
  assert.doesNotMatch(says(), /回到我的位置/)
  canvas().on.down({ x: 300, y: 200 }); canvas().on.up({ x: 200, y: 200 })
  assert.match(says(), /回到我的位置/, 'also on a watch that never reports the moving')
  await tap(233, 400)
  await tap(233, 200)
  assert.equal(w.gesture('right'), true)
  assert.match(says(), /結束導航？/)
  await tap(233, 420)
  assert.match(says(), /要去哪裡？/)
  assert.equal(w.key('back', 'click'), false)

  await tap(120, 314)
  assert.match(says(), /說出地點/)
  await wait(30)
  await tap(233, 200)
  await wait(900)
  assert.match(says(), /「時計台」是哪個？/)
  const parts = asked.filter((o) => o.url.endsWith('/voice')).map((o) => JSON.parse(o.body))
  assert.deepEqual(Buffer.concat(parts.map((p) => Buffer.from(p.data, 'base64'))), Buffer.from(w.speech))
  assert.equal(w.files.has('place.opus'), false, 'the recording is gone afterwards')

  globalThis.fetch = async () => ({ status: 403, body: '{}' })
  await tap(233, 420)
  await wait(30)
  await tap(233, 200)
  await wait(900)
  assert.match(says(), /還沒配對/)
  globalThis.fetch = async () => { throw new Error('refused') }
  await tap(233, 314)
  await wait(30)
  await tap(233, 200)
  await wait(900)
  assert.match(says(), /手機沒連線/)
  page.onDestroy()
  assert.equal(w.gesture, null)
  assert.equal(w.bright, 0)
})
