// Small JSON files in the app's own folder on the watch.
import { readFileSync, rmSync, writeFileSync } from '@zos/fs'

const path = (name) => `${name}.json`

export const files = {
  read(name) {
    try {
      const text = readFileSync({ path: path(name), options: { encoding: 'utf8' } })
      return text ? JSON.parse(text) : null
    } catch (e) {
      return null
    }
  },
  write(name, value) {
    try {
      writeFileSync({ path: path(name), data: JSON.stringify(value), options: { encoding: 'utf8' } })
    } catch (e) {
      console.log('write failed', name, e)
    }
  },
  remove(name) {
    try {
      rmSync({ path: path(name) })
    } catch (e) {}
  },
}
