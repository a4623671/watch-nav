// Distances on a small flat map: metres east (x) and north (y) of an origin.
const M_PER_DEG = 111320

export function makeFrame(lat0, lon0) {
  const kx = M_PER_DEG * Math.cos((lat0 * Math.PI) / 180)
  return {
    lat0,
    lon0,
    toLocal: (lat, lon) => ({ x: (lon - lon0) * kx, y: (lat - lat0) * M_PER_DEG }),
    toGeo: (x, y) => ({ lat: lat0 + y / M_PER_DEG, lon: lon0 + x / kx }),
  }
}

export const dist = (a, b) => Math.hypot(a.x - b.x, a.y - b.y)

// 0 = north, 90 = east
export const bearing = (a, b) => ((Math.atan2(b.x - a.x, b.y - a.y) * 180) / Math.PI + 360) % 360

// signed turn from one bearing to another, -180..180
export const turnBy = (from, to) => ((((to - from) % 360) + 540) % 360) - 180

export function formatDist(m) {
  if (m >= 9950) return [String(Math.round(m / 1000)), '公里']
  if (m >= 995) return [(m / 1000).toFixed(1), '公里']
  if (m >= 100) return [String(Math.round(m / 10) * 10), '公尺']
  return [String(Math.max(0, Math.round(m / 5) * 5)), '公尺']
}
