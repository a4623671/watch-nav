// A made-up copy of central Sapporo's street grid (positions are approximate,
// only for pictures and tests). Nothing here is anyone's real location.
import { makeFrame } from '../shared/geo.js'
import { prepareShapes } from '../shared/mapdraw.js'

const O = { lat: 43.0672, lon: 141.3508 } // public landmark: Sapporo Station, south side
export const frame = makeFrame(O.lat, O.lon)
const roads = []
const areas = []
const X = (n) => (4 - n) * 121 // west-n avenue, west 4 = the station avenue
const Y = (n) => -45 - (5 - n) * 113 // north-n street
for (let n = 9; n >= -3; n--) roads.push({ c: n === 4 ? 0 : n === 1 || n === 8 ? 1 : 2, p: [X(n), 30, X(n), -1400] })
for (let n = 5; n >= 1; n--) roads.push({ c: n === 5 || n === 1 ? 0 : 2, p: [X(9), Y(n), X(-3), Y(n)] })
roads.push({ c: 1, p: [X(9), -590, X(-3), -590] }, { c: 1, p: [X(9), -712, X(-3), -712] })
for (let n = 1; n <= 5; n++) roads.push({ c: 2, p: [X(9), -712 - n * 113, X(-3), -712 - n * 113] })
for (let n = 9; n > 1; n--) areas.push({ c: 'park', p: [X(n) + 12, -600, X(n - 1) - 12, -600, X(n - 1) - 12, -702, X(n) + 12, -702] })
roads.push({ c: 3, p: [X(8), -651, X(4), -640, X(1), -651] })
areas.push({ c: 'park', p: [X(4) - 105, -160, X(4) - 16, -160, X(4) - 16, -260, X(4) - 105, -260] })
areas.push({ c: 'water', p: [X(1) + 46, 40, X(1) + 62, 40, X(1) + 70, -1400, X(1) + 52, -1400] })
export const map = { roads: prepareShapes(roads), areas: prepareShapes(areas),
  labels: [{ x: X(4) - 60, y: -210, t: '紅磚廳舍' }, { x: X(4) + 60, y: -651, t: '大通公園' }, { x: X(2) - 30, y: -460, t: '時計台' }, { x: X(4), y: -10, t: '札幌駅' }] }

const at = (x, y) => { const g = frame.toGeo(x, y); return [g.lat, g.lon] }
// station -> south on the station avenue -> left on Kita 1-jo -> clock tower
export const packet = {
  pts: [at(0, 0), at(0, -45), at(0, -271), at(0, Y(1)), at(121, Y(1)), at(X(2) - 30, Y(1))],
  steps: [
    { i: 3, k: 'L', name: '北1条通' },
    { i: 5, k: 'END', name: '札幌市時計台' },
  ],
  dist: 708, time: 540,
}
export const geoAt = (x, y) => frame.toGeo(x, y)

// a made-up winding road of about 14 km
export function longRoute() {
  const pts = []
  for (let i = 0; i <= 700; i++) { const g = frame.toGeo(Math.sin(i / 25) * 400 + i * 4, -i * 18); pts.push([g.lat, g.lon]) }
  return { pts, steps: [{ i: 300, k: 'R', name: '測試路' }, { i: 700, k: 'END', name: '' }], dist: 14000, time: 1900 }
}
