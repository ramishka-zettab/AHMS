// @vitest-environment node
import { mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { writeServiceWorker } from './plugin.js'

describe('the file list of the service worker', () => {
  let dist
  const put = async (name, content = name) => {
    await mkdir(join(dist, name, '..'), { recursive: true })
    await writeFile(join(dist, name), content)
  }
  async function written() {
    await writeServiceWorker(dist)
    return readFile(join(dist, 'sw.js'), 'utf8')
  }
  const value = (text, name) => JSON.parse(text.match(new RegExp(`^const ${name} = (.*)$`, 'm'))[1])

  beforeEach(async () => {
    dist = await mkdtemp(join(tmpdir(), 'ahms-sw-'))
    await put('index.html')
    await put('assets/app.js')
    await put('assets/font.woff2')
    for (const name of ['assets/font.woff', 'assets/font.ttf', 'assets/font.eot']) await put(name)
    await put('icon-192.png')
  })
  afterEach(() => rm(dist, { recursive: true, force: true }))

  it('names every other file, leaving out the old font formats', async () => {
    expect(value(await written(), 'FILES')).toEqual([
      '/assets/app.js',
      '/assets/font.woff2',
      '/icon-192.png',
      '/index.html',
    ])
  })

  it('has a version that changes with any content, and not without', async () => {
    const first = await written()
    expect(await written()).toBe(first)
    await put('icon-192.png', 'another icon')
    expect(value(await written(), 'VERSION')).not.toBe(value(first, 'VERSION'))
  })

  it('carries the worker itself', async () => {
    expect(await written()).toContain("addEventListener('fetch'")
  })
})
