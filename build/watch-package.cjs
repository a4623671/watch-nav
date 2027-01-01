// Builds the watch package in "preview" mode, the only kind Zepp's developer mode installs.
// usage: node watch-package.cjs <folder with node_modules> <watch source> <output folder>
// Same build function as `zeus preview`, without the login and the upload.
const fs = require('fs')
const os = require('os')
const path = require('path')
const [tools, source, out] = process.argv.slice(2).map((p) => path.resolve(p))
const zpm = require(path.join(tools, 'node_modules/@zeppos/zpm'))
const version = JSON.parse(fs.readFileSync(path.join(source, 'app.json'))).app.version.name

async function build(target) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'watch-nav-'))
  fs.cpSync(source, dir, { recursive: true, filter: (p) => !/\/(test|dist|node_modules)(\/|$)/.test(p.slice(source.length)) })
  fs.symlinkSync(path.join(tools, 'node_modules'), path.join(dir, 'node_modules'))
  const zab = await zpm.start({
    path: dir, buildMode: 'preview', targets: [target], sources: [], jsc: 'bin',
    png2vg: true, resize: true, prune: true, compress: true, ip: false, 'build-in-tmp': true, legacyZpkName: false,
  })
  if (!zab) throw new Error(`build of ${target} failed`)
  const JSZip = require(require.resolve('jszip', { paths: [path.join(tools, 'node_modules/@zeppos/zeus-cli')] }))
  const zip = await JSZip.loadAsync(fs.readFileSync(path.join(dir, 'dist', zab)))
  const inner = Object.keys(zip.files).filter((n) => n.endsWith('.zpk'))
  console.log(target, Object.keys(zip.files).join(', '))
  if (inner.length !== 1) throw new Error(`${inner.length} packages for ${target}`)
  const name = `watch-nav-${target.replace('active2-', '')}-${version}.zip`
  fs.mkdirSync(out, { recursive: true })
  fs.writeFileSync(path.join(out, name), await zip.files[inner[0]].async('nodebuffer'))
  console.log('wrote', name)
}

build('active2-round').then(() => build('active2-square')).catch((e) => { console.error(e); process.exit(1) })
