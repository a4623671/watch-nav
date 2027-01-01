// Runs inside the Zepp App on the phone. It only passes the watch's questions to
// our own Android app on the same phone, and the answers back.
import { BaseSideService, settingsLib } from '@zeppos/zml/base-side'

const PHONE_APP = 'http://127.0.0.1:18466'
const TIMEOUT_MS = 38000 // a scooter route is checked several times

// Our Android app answers only a watch it knows; this is the watch's name tag.
function token() {
  let t = settingsLib.getItem('token')
  if (!t) {
    t = ''
    while (t.length < 32) t += Math.floor(Math.random() * 36).toString(36)
    settingsLib.setItem('token', t)
  }
  return t
}

async function readBody(response) {
  let body = response.body
  if (body === undefined && typeof response.text === 'function') body = await response.text()
  return typeof body === 'string' ? JSON.parse(body) : body
}

function ask({ path, body }) {
  const options = {
    url: PHONE_APP + path,
    method: body ? 'POST' : 'GET',
    headers: { 'X-Watch': token(), 'Content-Type': 'application/json' },
  }
  if (body) options.body = JSON.stringify(body)
  return new Promise((resolve) => {
    const timer = setTimeout(() => resolve({ ok: false, code: 'PHONE' }), TIMEOUT_MS)
    const done = (reply) => { clearTimeout(timer); resolve(reply) }
    fetch(options).then(
      async (response) => {
        try {
          if (response.status === 403) return done({ ok: false, code: 'PAIR' })
          if (response.status && response.status >= 400) return done({ ok: false, code: 'PHONE' })
          done({ ok: true, data: await readBody(response) })
        } catch (e) {
          done({ ok: false, code: 'PHONE' })
        }
      },
      () => done({ ok: false, code: 'PHONE' }),
    )
  })
}

AppSideService(
  BaseSideService({
    onInit() {},
    onRequest(req, res) {
      if (req.method === 'PHONE') ask(req.params || {}).then((reply) => res(null, reply))
      // Other methods belong to ZML itself.
    },
    onRun() {},
    onDestroy() {},
  }),
)
