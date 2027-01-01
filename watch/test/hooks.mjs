import { registerHooks } from 'node:module'

const FAKES = new URL('./fakes.mjs', import.meta.url).href
registerHooks({
  resolve: (specifier, context, next) => (/^@zos\/|^@zeppos\//.test(specifier) ? { url: FAKES, shortCircuit: true } : next(specifier, context)),
})
