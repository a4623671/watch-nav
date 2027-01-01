import {
  Compass,
  Geolocation,
  Vibrator,
  VIBRATOR_SCENE_DURATION,
  VIBRATOR_SCENE_DURATION_LONG,
  VIBRATOR_SCENE_NOTIFICATION,
  VIBRATOR_SCENE_SHORT_STRONG,
  VIBRATOR_SCENE_STRONG_REMINDER,
} from '@zos/sensor'

export function createGps(onFix) {
  let sensor = null
  const read = () => {
    if (!sensor || sensor.getStatus() !== 'A') return
    const lat = sensor.getLatitude()
    const lon = sensor.getLongitude()
    if (typeof lat === 'number' && typeof lon === 'number' && (lat || lon)) onFix(lat, lon)
  }
  return {
    start() {
      try {
        sensor = new Geolocation()
        sensor.onChange(read)
        sensor.start()
      } catch (e) {
        console.log('gps start failed', e)
        sensor = null
      }
    },
    stop() {
      if (!sensor) return
      try {
        sensor.offChange(read)
        sensor.stop()
      } catch (e) {}
      sensor = null
    },
  }
}

export function createCompass() {
  let sensor = null
  try {
    sensor = new Compass()
    sensor.start()
  } catch (e) {
    console.log('no compass', e)
  }
  return {
    // degrees from north to the watch's 12 o'clock, or null when it needs calibrating
    read() {
      try {
        if (!sensor || !sensor.getStatus()) return null
        const a = sensor.getDirectionAngle()
        return typeof a === 'number' ? a : null
      } catch (e) {
        return null
      }
    },
  }
}

const PATTERN = {
  tick: VIBRATOR_SCENE_SHORT_STRONG,
  soon: VIBRATOR_SCENE_DURATION,
  now: VIBRATOR_SCENE_STRONG_REMINDER,
  off: VIBRATOR_SCENE_DURATION_LONG,
  back: VIBRATOR_SCENE_SHORT_STRONG,
  arrive: VIBRATOR_SCENE_NOTIFICATION,
}
let motor = null
export function vibrate(kind) {
  try {
    if (!motor) motor = new Vibrator()
    motor.stop()
    motor.start({ mode: PATTERN[kind] })
  } catch (e) {
    console.log('vibrate failed', e)
  }
}
