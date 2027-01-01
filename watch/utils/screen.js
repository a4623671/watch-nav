import { pauseDropWristScreenOff, resetDropWristScreenOff, resetPageBrightTime, setPageBrightTime } from '@zos/display'

const HOURS = 3 * 3600 * 1000

// The watch stops an app soon after its screen goes dark, and then nothing would
// vibrate before a turn. So the screen stays on while navigating.
export function awake(on) {
  try {
    if (on) {
      setPageBrightTime({ brightTime: HOURS })
      pauseDropWristScreenOff({ duration: HOURS })
    } else {
      resetPageBrightTime()
      resetDropWristScreenOff()
    }
  } catch (e) {}
}
