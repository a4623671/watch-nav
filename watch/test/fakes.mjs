// Stand-ins for Zepp's own modules, just enough to run page/index.js and app-side/index.js.
export const world = () => globalThis.__watch

export const getDeviceInfo = () => ({ width: world().width, height: world().height })

export const widget = { CANVAS: 'CANVAS', TEXT: 'TEXT' }
export const align = { LEFT: 'left', CENTER_H: 'center', CENTER_V: 'middle' }
export const event = { CLICK_DOWN: 'down', CLICK_UP: 'up', MOVE: 'move' }
export const prop = { MORE: 'MORE' }
export const text_style = { NONE: 'none' }
export const setStatusBarVisible = () => {}
export function createWidget(type, options) {
  const item = { type, options: { ...options }, on: {} }
  item.setProperty = (name, value) => { if (name !== prop.MORE) throw new Error(name); Object.assign(item.options, value) }
  item.setEnable = (on) => (item.enabled = on)
  item.addEventListener = (name, callback) => (item.on[name] = callback)
  for (const n of ['drawLine', 'drawPoly', 'drawCircle', 'setPaint']) item[n] = () => { world().drawn++ }
  world().widgets.push(item)
  return item
}
export function deleteWidget(item) {
  if (!world().widgets.includes(item)) throw new Error('deleted twice')
  world().widgets = world().widgets.filter((w) => w !== item)
}

export const GESTURE_RIGHT = 'right'
export const GESTURE_UP = 'up'
export const GESTURE_DOWN = 'down'
export const KEY_BACK = 'back'
export const KEY_EVENT_CLICK = 'click'
export const onGesture = ({ callback }) => (world().gesture = callback)
export const offGesture = () => (world().gesture = null)
export const onKey = ({ callback }) => (world().key = callback)
export const offKey = () => (world().key = null)

export const readFileSync = ({ path }) => { if (!world().files.has(path)) throw new Error('no file'); return world().files.get(path) }
export const writeFileSync = ({ path, data }) => world().files.set(path, data)
export const rmSync = ({ path }) => { if (!world().files.delete(path.replace('data://', ''))) throw new Error('no file') }
export const statSync = ({ path }) => (world().files.has(path) ? { size: world().files.get(path).byteLength } : undefined)

export class Geolocation {
  constructor() { world().gps = this }
  onChange(cb) { this.cb = cb }
  offChange() { this.cb = null }
  start() { this.on = true }
  stop() { this.on = false }
  getStatus() { return world().fix ? 'A' : 'V' }
  getLatitude() { return world().fix[0] }
  getLongitude() { return world().fix[1] }
}
export class Compass {
  start() {}
  getStatus() { return false }
  getDirectionAngle() { return 'INVALID' }
}
export class Vibrator {
  start(o) { if (o.mode === undefined) throw new Error('no mode'); world().buzz.push(o.mode) }
  stop() {}
}
export const VIBRATOR_SCENE_DURATION = 1
export const VIBRATOR_SCENE_DURATION_LONG = 2
export const VIBRATOR_SCENE_NOTIFICATION = 3
export const VIBRATOR_SCENE_SHORT_STRONG = 4
export const VIBRATOR_SCENE_STRONG_REMINDER = 5

export const setPageBrightTime = ({ brightTime }) => (world().bright = brightTime)
export const resetPageBrightTime = () => (world().bright = 0)
export const pauseDropWristScreenOff = () => {}
export const resetDropWristScreenOff = () => {}

export const queryPermission = () => [2]
export const requestPermission = () => 1
export const codec = { OPUS: 1 }
export const id = { RECORDER: 1 }
export function create() {
  const on = {}
  let file
  return {
    event: { STOP: 'stop' },
    addEventListener: (n, cb) => (on[n] = cb),
    setFormat: (_, o) => (file = o.target_file.replace('data://', '')),
    start() { if (world().files.has(file)) throw new Error('would append') },
    stop() { world().files.set(file, world().speech.slice().buffer); setTimeout(() => on.stop(), 1) },
  }
}

// ZML: messages become JSON on the Bluetooth link
export const BasePage = (page) => ({
  ...page,
  request(message, { timeout } = {}) {
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error('timeout')), timeout)
      if (world().bluetoothOff) { clearTimeout(timer); return setTimeout(() => reject(new Error('ble')), 1) }
      world().bytes += JSON.stringify(message).length
      world().service.onRequest(JSON.parse(JSON.stringify(message)), (e, reply) => {
        clearTimeout(timer)
        if (e) reject(e)
        else resolve(JSON.parse(JSON.stringify(reply)))
      })
    })
  },
})
export const BaseSideService = (s) => s
export const settingsLib = { getItem: (k) => world().settings.get(k), setItem: (k, v) => world().settings.set(k, v) }
