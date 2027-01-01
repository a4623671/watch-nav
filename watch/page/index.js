// Connects shared/app.js to the real watch.
import { BasePage } from '@zeppos/zml/base-page'
import { getDeviceInfo } from '@zos/device'
import { createWidget, deleteWidget, widget, align, event, prop, text_style, setStatusBarVisible } from '@zos/ui'
import { onGesture, offGesture, onKey, offKey, GESTURE_RIGHT, GESTURE_UP, GESTURE_DOWN, KEY_BACK, KEY_EVENT_CLICK } from '@zos/interaction'
import { createApp } from '../shared/app.js'
import { files } from '../utils/files.js'
import { createCompass, createGps, vibrate } from '../utils/sensors.js'
import { mic } from '../utils/recorder.js'
import { awake } from '../utils/screen.js'

const { width, height } = getDeviceInfo()
const TICK_MS = 300
const TAP_SLOP = 30

Page(
  BasePage({
    build() {
      try {
        setStatusBarVisible(false) // square watches only
      } catch (e) {}
      this.canvas = createWidget(widget.CANVAS, { x: 0, y: 0, w: width, h: height })
      this.texts = {}
      const gps = createGps((lat, lon) => this.nav && this.nav.watchFix(lat, lon))

      this.nav = createApp({
        shape: width === height ? 'round' : 'square',
        canvas: this.canvas,
        show: (texts) => this.showTexts(texts),
        phone: (path, body) => this.askPhone(path, body),
        clock: () => Date.now(),
        files,
        gps,
        compass: createCompass(),
        vibrate,
        mic,
        awake,
      })

      // A tap is a press and release in about the same place; anything longer is a swipe.
      let down = null
      this.canvas.addEventListener(event.CLICK_DOWN, (e) => { down = e })
      this.canvas.addEventListener(event.CLICK_UP, (e) => {
        const from = down || e
        down = null
        if (Math.abs(e.x - from.x) > TAP_SLOP || Math.abs(e.y - from.y) > TAP_SLOP) return
        this.nav.tap(e.x, e.y)
      })
      onGesture({
        callback: (g) => {
          if (g === GESTURE_RIGHT) return this.nav.back()
          if (g === GESTURE_UP || g === GESTURE_DOWN) { this.nav.swipe(g === GESTURE_UP); return true }
          return false
        },
      })
      onKey({ callback: (key, action) => (key === KEY_BACK && action === KEY_EVENT_CLICK ? this.nav.back() : false) })

      this.nav.tick()
      this.timer = setInterval(() => this.nav.tick(), TICK_MS)
    },

    askPhone(path, body) {
      return this.request({ method: 'PHONE', params: { path, body } }, { timeout: 25000 }).then((r) => {
        if (r && r.ok) return r.data
        throw { code: (r && r.code) || 'PHONE' }
      })
    },

    // Text widgets lie over the canvas; only what changed is sent to the screen.
    showTexts(texts) {
      for (const id of Object.keys(this.texts)) {
        if (!texts[id]) {
          deleteWidget(this.texts[id].item)
          delete this.texts[id]
        }
      }
      for (const [id, t] of Object.entries(texts)) {
        const look = `${t.x},${t.y},${t.w},${t.h},${t.size},${t.color},${t.align},${t.text}`
        const old = this.texts[id]
        if (old && old.look === look) continue
        const options = {
          x: t.x, y: t.y, w: t.w, h: t.h, text: t.text, text_size: t.size, color: t.color,
          align_h: t.align === 'left' ? align.LEFT : align.CENTER_H, align_v: align.CENTER_V, text_style: text_style.NONE,
        }
        if (old) {
          old.item.setProperty(prop.MORE, options)
          old.look = look
        } else {
          const item = createWidget(widget.TEXT, options)
          try {
            item.setEnable(false) // let taps through to the canvas
          } catch (e) {}
          this.texts[id] = { item, look }
        }
      }
    },

    onDestroy() {
      clearInterval(this.timer)
      offGesture()
      offKey()
      if (this.nav) this.nav.close()
    },
  }),
)
