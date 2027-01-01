import { queryPermission, requestPermission } from '@zos/app'
import { readFileSync, rmSync, statSync } from '@zos/fs'
import { codec, create, id } from '@zos/media'

const MIC = 'device:os.mic'
const GRANTED = 2
const ASKING = 0
const FILE = 'place.opus'
// The file is complete a moment after the recorder says it stopped.
const FLUSH_MS = 250
const STOP_EVENT_TIMEOUT_MS = 1500

let recorder = null
let onStopEvent = null

function withMic(onReady, onDenied) {
  const done = (status) => (status && status[0] === GRANTED ? onReady() : onDenied())
  const status = queryPermission({ permissions: [MIC] })
  if (status && status[0] === GRANTED) return onReady()
  const result = requestPermission({ permissions: [MIC], callback: done })
  // The callback only comes while the watch is asking; any other result is already final.
  if (result !== ASKING) done([result])
}

function removeRecording() {
  try {
    rmSync({ path: FILE })
  } catch (error) {
    // Nothing recorded yet.
  }
}

// Returns false when the microphone could not be started.
function startRecording() {
  // The recorder adds to an existing file, so the old one has to go first.
  removeRecording()
  try {
    if (!recorder) {
      recorder = create(id.RECORDER)
      recorder.addEventListener(recorder.event.STOP, () => onStopEvent && onStopEvent())
    }
    recorder.setFormat(codec.OPUS, { target_file: `data://${FILE}` })
    recorder.start()
    return true
  } catch (error) {
    console.log('recorder start failed', error)
    recorder = null
    return false
  }
}

function stopRecording() {
  return new Promise((resolve) => {
    let finished = false
    const finish = () => {
      if (finished) return
      finished = true
      onStopEvent = null
      setTimeout(resolve, FLUSH_MS)
    }
    onStopEvent = finish
    setTimeout(finish, STOP_EVENT_TIMEOUT_MS)
    try {
      recorder.stop()
    } catch (error) {
      console.log('recorder stop failed', error)
      finish()
    }
  })
}

// Returns null when there is nothing in the file.
function readRecording() {
  try {
    const info = statSync({ path: FILE })
    if (!info || !info.size) return null
    const data = readFileSync({ path: FILE })
    return data && data.byteLength ? new Uint8Array(data) : null
  } catch (error) {
    console.log('reading the recording failed', error)
    return null
  }
}

export const mic = {
  ready: withMic,
  start: startRecording,
  // resolves to the recorded bytes, or null
  stop: () => stopRecording().then(() => {
    const bytes = readRecording()
    removeRecording()
    return bytes
  }),
}
