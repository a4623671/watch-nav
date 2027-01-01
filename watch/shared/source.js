// Which GPS drives the map. Both can report; only the chosen one is used.
// If the chosen one goes quiet and the other is alive, we switch by ourselves
// and say so, and we go back when the chosen one returns.
export const WATCH = 'watch'
export const PHONE = 'phone'
export const SOURCE_NAME = { watch: '手錶 GPS', phone: '手機 GPS' }

const QUIET_MS = 12000
const BACK_MS = 4000 // the chosen one must report for this long before we go back

export function createSources(chosen = WATCH, now = 0) {
  const last = { watch: null, phone: null }
  const since = { watch: null, phone: null }
  let wanted = chosen
  let active = chosen
  let askedAt = now

  const alive = (src, t) => !!last[src] && t - last[src].t <= QUIET_MS
  const other = (src) => (src === WATCH ? PHONE : WATCH)

  return {
    get wanted() { return wanted },
    get active() { return active },
    // a position arrived: { lat, lon, acc?, t }
    report(src, fix) {
      if (!alive(src, fix.t)) since[src] = fix.t
      last[src] = fix
    },
    toggle(t) {
      wanted = other(wanted)
      active = wanted
      askedAt = t
      return wanted
    },
    // which receivers should run now: the spare one only when the chosen one is quiet
    needs(t) {
      const spare = t - askedAt > 4000 && !alive(wanted, t)
      return { watch: wanted === WATCH || spare, phone: wanted === PHONE || spare }
    },
    // state: 'ok' | 'search' (no position yet) | 'lost' ; switched: text to show once
    read(t) {
      let switched = null
      if (active === wanted) {
        if (!alive(wanted, t) && t - askedAt > QUIET_MS && alive(other(wanted), t)) {
          active = other(wanted)
          switched = active
        }
      } else if (alive(wanted, t) && t - since[wanted] >= BACK_MS) {
        active = wanted
        askedAt = t
        switched = active
      }
      const fix = alive(active, t) ? last[active] : null
      const state = fix ? 'ok' : last[active] ? 'lost' : 'search'
      return { src: active, fix, state, switched, lastFix: last[active] }
    },
  }
}
