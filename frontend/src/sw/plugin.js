// Writes dist/sw.js: the worker with the list of the build's files (AHMS-156). Plain JavaScript because it uses
// Node's modules, and the app has no Node types.
/* global URL */
import { createHash } from 'node:crypto'
import { readdir, readFile, writeFile } from 'node:fs/promises'
import { join, relative, resolve, sep } from 'node:path'

const WORKER = 'sw.js'
// woff2 covers the supported browsers; the other formats of the same fonts would only fill the cache.
const LEFT_OUT = /\.(eot|ttf|woff)$/

export async function writeServiceWorker(outDir) {
  const source = await readFile(new URL('./sw.js', import.meta.url), 'utf8')
  const entries = await readdir(outDir, { recursive: true, withFileTypes: true })
  const names = entries
    .filter((entry) => entry.isFile())
    .map((entry) => relative(outDir, join(entry.parentPath, entry.name)).split(sep).join('/'))
    .filter((name) => name !== WORKER && !LEFT_OUT.test(name))
    .sort()
  const version = createHash('sha256').update(source)
  for (const name of names) version.update(name).update(await readFile(join(outDir, name)))
  const files = names.map((name) => `/${name}`)
  const head = [
    `const VERSION = ${JSON.stringify(version.digest('hex').slice(0, 16))}`,
    `const FILES = ${JSON.stringify(files)}`,
  ]
  await writeFile(join(outDir, WORKER), `${head.join('\n')}\n${source}`)
}

export function serviceWorker() {
  let outDir
  return {
    name: 'ahms-service-worker',
    apply: 'build',
    configResolved(config) {
      outDir = resolve(config.root, config.build.outDir)
    },
    // After the public folder was copied, so those files are listed too.
    async closeBundle() {
      await writeServiceWorker(outDir)
    },
  }
}
