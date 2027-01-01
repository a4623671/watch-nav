// Sizes for the two Active 2 shapes, in real pixels.
// A finger needs about 90 px (6 mm) on this screen, so every press zone is at least that.
export const LAYOUTS = {
  round: {
    shape: 'round', W: 466, H: 466,
    top: 138, bottom: 358,
    turn: { cx: 233, y: 64, arrow: 30, num: 56, unit: 32 },
    street: { x: 64, y: 96, w: 338, h: 38, size: 30 },
    rest: { x: 73, y: 362, w: 320, h: 36, size: 27 },
    pill: { x: 128, y: 402, w: 210, h: 42, size: 25 },
    minus: { x: 42, y: 248 }, plus: { x: 424, y: 248 },
    title: { x: 83, y: 34, w: 300, h: 44, size: 32 },
    row: { x: 43, w: 380, h: 84, gap: 8, y: 88, size: 34 }, homeSwitch: 366,
  },
  square: {
    shape: 'square', W: 390, H: 450,
    top: 128, bottom: 352,
    turn: { cx: 195, y: 54, arrow: 32, num: 60, unit: 34 },
    street: { x: 20, y: 86, w: 350, h: 38, size: 30 },
    rest: { x: 20, y: 356, w: 350, h: 36, size: 27 },
    pill: { x: 85, y: 396, w: 220, h: 42, size: 26 },
    minus: { x: 42, y: 240 }, plus: { x: 348, y: 240 },
    title: { x: 20, y: 20, w: 350, h: 44, size: 32 },
    row: { x: 15, w: 360, h: 84, gap: 8, y: 74, size: 34 }, homeSwitch: 354,
  },
}

// Home and list screens: 'title' | 'row0' | 'row1' | 'row2' | 'left' | 'right' | 'bottom'
export function hitRows(L, x, y, split) {
  const R = L.row
  if (y < R.y - 4) return 'title'
  if (y >= L.homeSwitch) return 'bottom'
  const i = Math.floor((y - R.y + R.gap / 2) / (R.h + R.gap))
  if (i > 2) return 'bottom'
  if (i === 2 && split) return x < L.W / 2 ? 'left' : 'right'
  return `row${Math.max(0, i)}`
}

// What a tap at (x, y) means on the map screen.
export function hitMap(L, x, y, full) {
  const mapTop = full ? 0 : L.top
  if (y >= L.bottom) return 'bottom'
  if (y < mapTop) return 'top'
  if (y > mapTop && Math.abs(y - L.minus.y) < 75) {
    if (x < 100) return 'out'
    if (x > L.W - 100) return 'in'
  }
  return 'full'
}
