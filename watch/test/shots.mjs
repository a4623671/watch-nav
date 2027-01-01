// Plays scenes with the real app code and a pretend canvas, and saves what was
// drawn as JSON; design/render.py turns that into pictures.
// usage: node test/shots.mjs out.json
import { writeFileSync } from 'node:fs'
import { createWorld, DEST } from './world.mjs'
import { LAYOUTS } from '../shared/layout.js'
import { longRoute } from './sample.js'

async function scene(shape, name, play) {
  const w = createWorld({ shape })
  const L = LAYOUTS[shape]
  w.tapRow = (i, side = 0.5) => w.tap(L.W * side, L.row.y + i * (L.row.h + L.row.gap) + 40)
  w.L = L
  await w.pass(1000)
  await play(w)
  return { shape, name, W: L.W, H: L.H, ops: w.lastOps, texts: w.texts }
}
const go = async (w, to, o = {}) => { await w.tapRow(0); await w.tapRow(o.ride ? 1 : 0); await w.walk(0, to, o) }
const MATCHES = [
  { name: '札幌市時計台', area: '札幌市 北海道', lat: DEST.lat, lon: DEST.lon, m: 708 },
  { name: '時計台ビル', area: '札幌市 北海道', lat: 43.06, lon: 141.36, m: 760 },
  { name: '時計台記念病院', area: '札幌市 北海道', lat: 43.05, lon: 141.36, m: 1480 },
]
const speak = async (w, find) => { w.phone.find = find; await w.tapRow(2, 0.25); await w.pass(2000) }

const longTrip = async (w) => { w.phone.route = longRoute(); await w.tapRow(0); await w.tapRow(1); await w.pass(9000, () => { const g = w.phone.route.pts[0]; w.app.watchFix(g[0], g[1]) }) }
const SCENES = [
  ['1-選目的地', async () => {}],
  ['2-走路或機車', async (w) => { await w.tapRow(0) }],
  ['3-導航中', (w) => go(w, 250)],
  ['4-快轉彎', (w) => go(w, 468)],
  ['5-看整條路線', async (w) => { await longTrip(w); await w.tap(w.L.W / 2, 60) }],
  ['6-全螢幕地圖', async (w) => { await go(w, 330); await w.tap(w.L.W / 2, w.L.top + 40); await w.tap(w.L.minus.x, w.L.minus.y) }],
  ['7-拖動看前面', async (w) => { await go(w, 330); await w.tap(w.L.W / 2, w.L.top + 40); await w.tap(w.L.minus.x, w.L.minus.y); await w.pan(-60, -90) }],
  ['8-換走法或結束', async (w) => { await go(w, 250); w.app.back() }],
  ['9-說地點', (w) => speak(w, null)],
  ['10-三選一', async (w) => { await speak(w, { heard: '時計台', matches: MATCHES }); await w.tap(w.L.W / 2, 200); await w.pass(500) }],
  ['11-找不到', async (w) => { await speak(w, { heard: '十記台', matches: [] }); await w.tap(w.L.W / 2, 200); await w.pass(500) }],
  ['12-抵達', (w) => go(w, 715)],
]
const all = []
for (const shape of ['round', 'square']) for (const [name, play] of SCENES) all.push(await scene(shape, name, play))
writeFileSync(process.argv[2], JSON.stringify(all))
for (const a of all) console.log(a.shape, a.name, 'shapes', a.ops.length)
