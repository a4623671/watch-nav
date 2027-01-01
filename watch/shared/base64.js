const ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'

export function toBase64(bytes) {
  let out = ''
  for (let i = 0; i < bytes.length; i += 3) {
    const left = bytes.length - i
    const a = bytes[i]
    const b = left > 1 ? bytes[i + 1] : 0
    const c = left > 2 ? bytes[i + 2] : 0
    out += ALPHABET[a >> 2]
    out += ALPHABET[((a & 3) << 4) | (b >> 4)]
    out += left > 1 ? ALPHABET[((b & 15) << 2) | (c >> 6)] : '='
    out += left > 2 ? ALPHABET[c & 63] : '='
  }
  return out
}

// Returns null when the text is not valid base64.
export function fromBase64(text) {
  if (typeof text !== 'string' || text.length === 0 || text.length % 4 !== 0) return null
  const pad = text.endsWith('==') ? 2 : text.endsWith('=') ? 1 : 0
  const out = new Uint8Array((text.length / 4) * 3 - pad)
  let at = 0
  for (let i = 0; i < text.length; i += 4) {
    let bits = 0
    for (let j = 0; j < 4; j += 1) {
      const isPad = i + j >= text.length - pad
      const value = isPad ? 0 : ALPHABET.indexOf(text[i + j])
      if (value < 0) return null
      bits = (bits << 6) | value
    }
    if (at < out.length) out[at++] = (bits >> 16) & 255
    if (at < out.length) out[at++] = (bits >> 8) & 255
    if (at < out.length) out[at++] = bits & 255
  }
  return out
}
