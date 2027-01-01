// Everything the watch app does, without touching the watch itself: the page
// passes in the screen, GPS, files, phone link and so on, and the tests pass in
// pretend ones.
import { LAYOUTS, hitMap, hitRows } from './layout.js'
import { makeFrame, dist, bearing, turnBy } from './geo.js'
import { prepareRoute, createNav, pointAt } from './route.js'
import { makeView, drawMap, pickLabels } from './mapdraw.js'
import { drawHud } from './hud.js'
import { drawHome, drawSpeak, drawMatches, drawNotice } from './lists.js'
import { createSources, SOURCE_NAME } from './source.js'
import { createCells } from './cells.js'
import { toBase64 } from './base64.js'

const ZOOM = [0.3, 0.45, 0.65, 0.95, 1.4, 2.1]
const SPEAK_S = 8
const PART = 3072 // divisible by 3, so each part is valid base64 alone
const TOAST_MS = 3000
const REROUTE_MS = 15000
const RESUME_MS = 3 * 3600 * 1000
const MIN_SPEECH_BYTES = 600

const PROBLEM = {
  PHONE: { head: '手機沒連線', lines: ['請打開手機上的', '「手錶導航」App'] },
  PAIR: { head: '還沒配對', lines: ['請在手機打開', '「手錶導航」App 一次'] },
  MIC: { head: '不能用麥克風', lines: ['請到手錶設定', '允許這個 App 錄音'] },
  QUIET: { head: '沒聽到聲音', lines: ['靠近手錶一點', '再說一次'] },
  NO_KEY: { head: '還沒有金鑰', lines: ['請在手機 App 的設定', '貼上 Gemini 金鑰'] },
  BAD_KEY: { head: '金鑰不能用', lines: ['請在手機 App', '檢查 Gemini 金鑰'] },
  QUOTA: { head: '今天問太多次了', lines: ['晚點再試，或用', '手機分享地點'] },
  NET: { head: '手機沒有網路', lines: ['連上網路後', '再說一次'] },
  OTHER: { head: '這次沒成功', lines: ['再說一次，或用', '手機分享地點'] },
}

// env: { shape, canvas, show(texts), phone(path, body), clock, files, gps, compass, vibrate(kind),
//        mic: { ready(ok, no), start(), stop() }, awake(on), exit() }
export function createApp(env) {
  const L = LAYOUTS[env.shape]
  const { files, clock } = env
  const saved = files.read('state') || {}
  const sources = createSources(saved.source === 'phone' ? 'phone' : 'watch', clock())
  let places = files.read('places') || []
  let placesRev = null
  let mode = 'home'
  let page = 0
  let notice = null
  let speak = null
  let found = null
  let trip = null // { dest, route, nav, st, plan, askedAt, startedAt }
  let frame = null
  let pos = null // { lat, lon, x, y, t }
  let moved = null // where we were when the walking direction was last worked out
  let course = null
  let courseAt = -1e9
  let heading = 0
  let zoom = 3
  let zoomedAt = -1e9
  let full = false
  let asking = false // "end navigation?"
  let toast = null
  let phoneOk = true
  let phoneAt = -1e9
  let polling = false
  let running = { watch: false, phone: false }
  let dirty = true
  let closed = false

  const cells = createCells({ files, clock, phone: (p) => call(p), onChange: () => { dirty = true } })

  function call(path, body) {
    return env.phone(path, body).then(
      (r) => { phoneOk = true; return r },
      (e) => { phoneOk = false; dirty = true; throw e },
    )
  }
  const save = () => files.write('state', {
    source: sources.wanted,
    trip: trip && trip.route && !(trip.st && trip.st.arrived)
      ? { dest: trip.dest, packet: trip.route.packet, at: clock() } : null,
  })
  const say = (text) => { toast = { text, until: clock() + TOAST_MS }; dirty = true }
  const gpsState = (r) => ({ src: r.src, state: r.state })

  // ---- home ---------------------------------------------------------------
  function homeRows() {
    const old = files.read('state')
    const t = old && old.trip
    const rows = places.map((p) => ({ ...p }))
    if (t && clock() - t.at < RESUME_MS && clock() >= t.at) {
      return [{ ...t.dest, note: '接著走', fresh: true, packet: t.packet }, ...rows.filter((p) => p.lat !== t.dest.lat || p.lon !== t.dest.lon)]
    }
    return rows
  }
  function pages() {
    const rows = homeRows()
    const all = Math.max(1, Math.ceil(rows.length / 2))
    page = Math.min(page, all - 1)
    return { all, rows: rows.slice(page * 2, page * 2 + 2) }
  }
  function goHome() {
    mode = 'home'
    page = 0
    trip = null
    asking = false
    full = false
    env.awake(false)
    dirty = true
  }

  // ---- trip ---------------------------------------------------------------
  function start(dest, packet) {
    mode = 'map'
    asking = false
    full = !dest
    trip = { dest: dest || null, route: null, nav: null, st: null, plan: dest ? 'finding' : null, askedAt: -1e9, startedAt: clock() }
    env.awake(true)
    if (packet) useRoute(packet)
    dirty = true
    if (pos) step(pos)
  }
  function useRoute(packet) {
    if (!frame) frame = makeFrame(packet.pts[0][0], packet.pts[0][1])
    trip.route = prepareRoute(packet, frame)
    trip.nav = createNav(trip.route)
    trip.plan = null
    trip.st = pos ? trip.nav.update(pos) : null
    cells.along(trip.route)
    cells.fetchNext()
    save()
    dirty = true
  }
  function findRoute() {
    const mine = trip
    if (!mine || !mine.dest || !pos || mine.finding || clock() - mine.askedAt < REROUTE_MS) return
    mine.finding = true
    mine.askedAt = clock()
    call('/route', { from: [pos.lat, pos.lon], to: [mine.dest.lat, mine.dest.lon], name: mine.dest.name }).then(
      (packet) => {
        mine.finding = false
        if (trip !== mine) return
        if (packet && packet.pts && packet.pts.length > 1) useRoute(packet)
        else if (!mine.route) mine.plan = 'none'
        dirty = true
      },
      () => { mine.finding = false; if (!mine.route) mine.plan = 'none'; dirty = true },
    )
  }

  function onPosition(fix) {
    if (!frame) frame = makeFrame(fix.lat, fix.lon)
    const p = frame.toLocal(fix.lat, fix.lon)
    pos = { ...fix, ...p }
    if (!moved || dist(moved, p) > 6) {
      if (moved) { course = bearing(moved, p); courseAt = fix.t }
      moved = p
    }
    if (mode === 'map') step(pos)
    dirty = true
  }
  function step(p) {
    cells.move(p.lat, p.lon, frame)
    if (!trip || !trip.dest) return
    if (!trip.route) return findRoute()
    if (trip.st && trip.st.arrived) return
    const st = trip.nav.update(p)
    trip.st = st
    if (st.cue) env.vibrate(st.cue)
    if (st.cue === 'arrive') { full = false; files.write('state', { source: sources.wanted, trip: null }) }
    if (st.cue === 'off' || st.cue === 'soon') full = false
    if (st.off) findRoute()
  }

  // which way is up: where you walk; standing still, where the watch points
  function wantedHeading() {
    const walking = clock() - courseAt < 8000
    const st = trip && trip.st
    if (walking && st && !st.off && course !== null) {
      const ahead = pointAt(trip.route, Math.min(trip.route.total, st.s + 6)).heading
      if (Math.abs(turnBy(course, ahead)) < 60) return ahead
    }
    if (walking && course !== null) return course
    const c = env.compass.read()
    if (c !== null) return c
    if (course !== null) return course
    return st && !st.off ? pointAt(trip.route, st.s).heading : 0
  }

  // ---- speaking -----------------------------------------------------------
  function startSpeaking() {
    const mine = { from: clock(), left: SPEAK_S, state: 'ask', part: 0 }
    speak = mine
    env.mic.ready(
      () => {
        if (speak !== mine) return
        if (!env.mic.start()) return problem('MIC')
        mine.from = clock()
        mine.state = 'rec'
        mode = 'speak'
        env.awake(true)
        env.vibrate('tick')
        dirty = true
      },
      () => { if (speak === mine) problem('MIC') },
    )
  }
  function stopSpeaking(use) {
    const mine = speak
    if (!mine || mine.state !== 'rec') { speak = null; return }
    mine.state = 'send'
    dirty = true
    env.mic.stop().then((bytes) => {
      if (!use || speak !== mine) return
      if (!bytes || bytes.length < MIN_SPEECH_BYTES) return problem('QUIET')
      send(mine, bytes)
    })
  }
  async function send(mine, bytes) {
    const id = String(Math.floor(clock()) % 1e9)
    const total = Math.ceil(bytes.length / PART)
    try {
      for (let seq = 0; seq < total; seq++) {
        const r = await call('/voice', { id, seq, total, data: toBase64(bytes.subarray(seq * PART, (seq + 1) * PART)) })
        if (speak !== mine) return
        if (!r || !r.ok) return problem('OTHER')
        mine.part = (seq + 1) / total
        dirty = true
      }
      const r = await call('/voice/find', { id, at: pos ? [pos.lat, pos.lon] : null })
      if (speak !== mine) return
      if (!r || r.code) return problem((r && r.code) || 'OTHER')
      speak = null
      if (!r.matches || !r.matches.length) {
        return show({ head: '找不到地點', color: 0xffb020, lines: [`我聽到「${r.heard || '…'}」`, '換個說法試試'], main: '再說一次', second: '回首頁', act: startSpeaking })
      }
      found = { heard: r.heard, matches: r.matches.slice(0, 3) }
      mode = 'pick'
      dirty = true
    } catch (e) {
      if (speak === mine) problem(e && e.code === 'PAIR' ? 'PAIR' : 'PHONE')
    }
  }
  function problem(code) {
    speak = null
    const p = PROBLEM[code] || PROBLEM.OTHER
    show({ ...p, main: '再試一次', second: '回首頁', act: startSpeaking })
  }
  function show(n) { notice = n; mode = 'notice'; env.awake(false); dirty = true }

  // ---- phone --------------------------------------------------------------
  function poll() {
    const t = clock()
    const need = mode === 'map' && sources.needs(t).phone
    const every = need ? 1000 : mode === 'home' ? 3000 : 10000
    if (polling || t - phoneAt < every) return
    polling = true
    phoneAt = t
    call(`/sync?gps=${need ? 1 : 0}`).then(
      (r) => {
        polling = false
        if (r && r.gps && r.gps.age < 10000) {
          sources.report('phone', { lat: r.gps.lat, lon: r.gps.lon, acc: r.gps.acc, t: clock() - r.gps.age })
        }
        if (r && r.rev !== placesRev) loadPlaces(r.rev)
      },
      () => { polling = false },
    )
  }
  function loadPlaces(rev) {
    call('/places').then((r) => {
      if (!r || !r.places) return
      placesRev = rev
      const before = places[0] && places[0].fresh ? `${places[0].lat},${places[0].lon}` : ''
      places = r.places
      files.write('places', places)
      const first = places[0]
      if (mode === 'home' && first && first.fresh && `${first.lat},${first.lon}` !== before) { page = 0; env.vibrate('tick') }
      dirty = true
    }, () => {})
  }

  // ---- drawing ------------------------------------------------------------
  function draw() {
    const now = clock()
    const r = sources.read(now)
    const gps = gpsState(r)
    if (mode === 'home') {
      const p = pages()
      return drawHome(env.canvas, L, {
        places: p.rows, pages: [page + 1, p.all], gps: { src: sources.wanted },
        hint: ['在手機分享地點到這裡', '或按「用說的」'],
      })
    }
    if (mode === 'speak') return drawSpeak(env.canvas, L, { left: speak && speak.state === 'rec' ? speak.left : null, part: speak ? speak.part : 0 })
    if (mode === 'pick') return drawMatches(env.canvas, L, found)
    if (mode === 'notice') return drawNotice(env.canvas, L, notice)
    if (asking) {
      return drawNotice(env.canvas, L, { head: trip.dest ? '結束導航？' : '離開地圖？', color: 0xffffff, lines: trip.dest ? [trip.dest.name] : [], main: '繼續看地圖', second: '結束' })
    }
    const here = pos || { x: 0, y: 0 }
    const st = trip.st
    const near = st && st.soon && now - zoomedAt > 10000
    const scale = near ? Math.max(ZOOM[zoom], 1.4) : ZOOM[zoom]
    const view = makeView(L, { ...here, heading, scale, full, off: st && st.off })
    const goal = trip.dest && frame ? frame.toLocal(trip.dest.lat, trip.dest.lon) : null
    const weak = gps.state !== 'ok'
    drawMap(env.canvas, view, { map: cells.map, route: trip.route, nav: st, here, weak, goal: pos && !trip.route ? goal : null })
    const texts = drawHud(env.canvas, L, {
      nav: st, gps, full, now, plan: trip.plan, noPhone: !phoneOk, rerouting: trip.finding, loading: !cells.map.roads.length,
      toast: toast && toast.until > now ? toast.text : null,
      dest: trip.dest && trip.dest.name, straight: goal && pos ? dist(pos, goal) : 0,
    })
    pickLabels(view, cells.map.labels).forEach((l, i) => { texts[`label${i}`] = { ...l, size: 22, color: 0xd5dae1, align: 'center' } })
    return texts
  }

  function changeSource() {
    sources.toggle(clock())
    say(`已改用${SOURCE_NAME[sources.wanted]}`)
    files.write('state', { ...(files.read('state') || {}), source: sources.wanted })
    env.vibrate('tick')
    phoneAt = -1e9
  }

  let lastRead = null
  const api = {
    get mode() { return mode },
    get state() { return { trip, pos, heading, gps: lastRead, full, asking, notice, found, places, zoom: ZOOM[zoom], phoneOk, cells, running: { ...running } } },

    watchFix(lat, lon) { sources.report('watch', { lat, lon, t: clock() }) },

    // call a few times a second
    tick() {
      if (closed) return
      const now = clock()
      // run only the receivers we need
      const needs = mode === 'map' ? sources.needs(now) : { watch: false, phone: false }
      if (mode === 'home' && sources.wanted === 'watch') needs.watch = true // a head start on the first position
      if (mode === 'speak' || mode === 'pick') needs.watch = sources.wanted === 'watch'
      if (needs.watch !== running.watch) { running.watch = needs.watch; needs.watch ? env.gps.start() : env.gps.stop() }
      running.phone = needs.phone
      poll()

      const r = sources.read(now)
      if (r.switched) { say(`已改用${SOURCE_NAME[r.switched]}`); env.vibrate('tick') }
      if (!lastRead || r.state !== lastRead.state || r.src !== lastRead.src) dirty = true
      if (r.fix && (!lastRead || r.fix !== lastRead.fix)) onPosition(r.fix)
      else if (mode === 'map') {
        cells.fetchNext()
        if (trip.dest && !trip.route && pos) findRoute()
      }
      lastRead = r
      if (toast && toast.until <= now) { toast = null; dirty = true }

      if (mode === 'speak' && speak && speak.state === 'rec') {
        const left = Math.max(0, SPEAK_S - Math.floor((now - speak.from) / 1000))
        if (left !== speak.left) { speak.left = left; dirty = true }
        if (!left) stopSpeaking(true)
      }
      if (mode === 'map') {
        const turn = turnBy(heading, wantedHeading())
        if (Math.abs(turn) > 4) { heading = (heading + (Math.abs(turn) > 90 ? turn : turn * 0.6) + 360) % 360; dirty = true }
      }
      if (dirty) { dirty = false; env.show(draw()) }
    },

    tap(x, y) {
      dirty = true
      if (mode === 'home') {
        const hit = hitRows(L, x, y, true)
        const p = pages()
        if (hit === 'bottom') changeSource()
        else if (hit === 'title') page = (page + 1) % p.all
        else if (hit === 'left') startSpeaking()
        else if (hit === 'right') start(null)
        else {
          const row = p.rows[hit === 'row0' ? 0 : 1]
          if (row) start({ name: row.name, lat: row.lat, lon: row.lon }, row.packet)
        }
      } else if (mode === 'speak') {
        if (hitRows(L, x, y, false) === 'bottom') { stopSpeaking(false); speak = null; goHome() } else if (speak && speak.state === 'rec') stopSpeaking(true)
      } else if (mode === 'pick') {
        const hit = hitRows(L, x, y, false)
        if (hit === 'bottom') startSpeaking()
        else if (hit !== 'title') {
          const m = found.matches[Number(hit.slice(3))]
          if (m) start({ name: m.name, lat: m.lat, lon: m.lon })
        }
      } else if (mode === 'notice') {
        const hit = hitRows(L, x, y, false)
        if (hit === 'row2') notice.act()
        else if (hit === 'bottom') goHome()
      } else if (asking) {
        const hit = hitRows(L, x, y, false)
        if (hit === 'row2') asking = false
        else if (hit === 'bottom') { files.write('state', { source: sources.wanted, trip: null }); goHome() }
      } else if (trip.st && trip.st.arrived && y >= L.bottom) goHome()
      else {
        const hit = hitMap(L, x, y, full)
        if (hit === 'source') changeSource()
        else if (hit === 'in' || hit === 'out') { zoom = Math.max(0, Math.min(ZOOM.length - 1, zoom + (hit === 'in' ? 1 : -1))); zoomedAt = clock() }
        else full = !full
      }
      api.tick()
    },

    // swipe back or the side button: true = we handled it, false = leave the app
    back() {
      if (mode === 'home') return false
      if (mode === 'map') { asking = !asking; dirty = true } else { if (speak) stopSpeaking(false); speak = null; goHome() }
      api.tick()
      return true
    },
    swipe(up) {
      if (mode !== 'home') return
      const { all } = pages()
      page = (page + (up ? 1 : all - 1)) % all
      dirty = true
      api.tick()
    },

    close() {
      closed = true
      if (speak && speak.state === 'rec') stopSpeaking(false)
      if (running.watch) env.gps.stop()
      env.awake(false)
    },
  }
  return api
}
