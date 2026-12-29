/* global Buffer, URL */
/**
 * AHMS-156, issue step 4: entries saved offline survive a hard kill of the browser and upload once, in order.
 * Also: the app opens and signs in after a restart with no server, and Chrome can install it.
 *
 * Runs against a stub of the API. The same scenario against the real server is `sc3.test.mjs`.
 */
import assert from 'node:assert/strict'
import { readdir, readFile, stat } from 'node:fs/promises'
import { join } from 'node:path'
import { after, before, test } from 'node:test'
import {
  allUploaded,
  newProfile,
  origin,
  rawBody,
  saveEntry,
  setOffline,
  setUp,
  setUpComputer,
  signIn,
  sleep,
  startChrome,
  startServer,
  stopServer,
  tearDown,
  until,
} from './harness.mjs'

const NAMES = ['Zzkillone', 'Zzkilltwo', 'Zzkillthree']
const FOURTH = 'Zzkillfour'
const PASSWORD = 'offline-test-password'
/** Written unencrypted on purpose, to show that the search of the profile files would find a readable name. */
const CONTROL = 'Zzplaincontrol'
const WRITE_CONTROL = `new Promise((resolve, reject) => {
  const open = indexedDB.open('control', 1)
  open.onupgradeneeded = () => open.result.createObjectStore('rows')
  open.onsuccess = () => {
    const tx = open.result.transaction('rows', 'readwrite', { durability: 'strict' })
    tx.objectStore('rows').put('${CONTROL}', 'key')
    tx.oncomplete = () => resolve(true)
    tx.onabort = () => reject(tx.error)
  }
})`

const user = {
  id: 'u1',
  username: 'kill.tester',
  displayName: 'Kill Tester',
  roles: [],
  permissions: ['settings.edit', 'patient.create'],
}

/** Every change the server received, in order of arrival. */
const received = []
let dist, profile, chrome
/** A stub of the API. */
async function stubApi(req, res, path) {
  const json = (status, data) => {
    res.writeHead(status, { 'Content-Type': 'application/json' })
    res.end(data === undefined ? '' : JSON.stringify(data))
  }
  const session = { accessToken: 'access', refreshToken: 'refresh', user }
  if (path === '/api/v1/auth/login') return json(200, session)
  if (path === '/api/v1/auth/refresh') return json(200, session)
  if (path === '/api/v1/auth/logout') return json(204)
  if (path === '/api/v1/auth/lock') return json(204)
  if (path === '/api/v1/devices') return json(201, { device: {}, credential: 'stub-credential' })
  // Every applied registration is a patient; the cursor is how many of them this computer has.
  if (path === '/api/v1/sync/changes') {
    const since = Number(new URL(req.url, 'http://localhost').searchParams.get('since') ?? 0)
    return json(200, {
      cursor: String(received.length),
      reset: false,
      hasMore: false,
      window: { historyMonths: 12, from: '2000-01-01T00:00:00Z' },
      changes: received.slice(since).map((change, index) => ({
        entity: 'patient',
        id: since + index + 1,
        changedAt: change.eventAt,
        data: { firstName: change.payload.registration.firstName },
      })),
      snapshots: null,
    })
  }
  if (path === '/api/v1/sync/upload') {
    const { deviceId, changes } = JSON.parse((await rawBody(req)).toString())
    const credential = req.headers['x-device-credential']
    received.push(...changes.map((change) => ({ deviceId, credential, ...change })))
    return json(200, {
      deviceId,
      ackedSeq: changes.at(-1).seq,
      results: changes.map(({ seq }) => ({
        seq,
        status: 'APPLIED',
        code: null,
        entityId: `PID00000${seq}`,
        replayed: false,
      })),
    })
  }
  return json(404)
}

/** Every file of the browser profile that holds `text` as plain bytes. */
async function filesHolding(directory, text) {
  const holding = []
  for (const name of await readdir(directory, { recursive: true })) {
    const path = join(directory, name)
    const info = await stat(path).catch(() => null)
    if (!info?.isFile()) continue
    const bytes = await readFile(path)
    if (bytes.includes(text) || bytes.includes(Buffer.from(text, 'utf16le'))) holding.push(name)
  }
  return holding
}

before(async () => {
  dist = await setUp(stubApi)
})

after(tearDown)

/** Registers the browser of the current profile as a computer and opens the sample screen. */
async function openComputer(shortName) {
  const page = await startChrome()
  await page.send('Page.navigate', { url: `${origin}/login` })
  await signIn(page, user.username, PASSWORD)
  await setUpComputer(page, shortName, 'Reception')
  await signIn(page, user.username, PASSWORD) // the store opens with a password, so sign in again
  await page.wait('the app to be cached', `navigator.serviceWorker.ready.then(() => true)`)
  await page.goTo('/dev/offline-sample')
  await page.wait('the sample screen', `!!document.querySelector('input[name="firstName"]')`)
  return page
}

/** Sets the computer up in a browser that has never seen it, goes offline and saves the three entries. */
async function saveThreeOffline() {
  chrome = await openComputer('REC1')
  await setOffline(chrome, true)
  await chrome.wait('to be offline', `navigator.onLine === false`)
  for (const [index, name] of NAMES.entries()) await saveEntry(chrome, name, index + 1)
  assert.equal(received.length, 0, 'nothing may be sent while offline')
}

test('Chrome finds nothing against installing the app', async () => {
  profile = await newProfile()
  chrome = await startChrome()
  await chrome.send('Page.navigate', { url: `${origin}/login` })
  await chrome.wait('the app to be cached', `navigator.serviceWorker.ready.then(() => true)`)
  const manifest = await chrome.send('Page.getAppManifest')
  assert.ok(manifest.url.endsWith('/manifest.webmanifest'), 'the page names no manifest')
  assert.deepEqual(manifest.errors, [])
  const { installabilityErrors } = await chrome.send('Page.getInstallabilityErrors')
  assert.deepEqual(installabilityErrors, [])
  await chrome.kill()
})

test('the build caches every one of its files but the old font formats', async () => {
  const worker = await readFile(join(dist, 'sw.js'), 'utf8')
  const listed = JSON.parse(worker.match(/^const FILES = (.*)$/m)[1])
  const built = []
  for (const name of await readdir(dist, { recursive: true })) {
    if ((await stat(join(dist, name))).isFile()) built.push(`/${name}`)
  }
  assert.deepEqual(
    listed.sort(),
    built.filter((name) => name !== '/sw.js' && !/\.(eot|ttf|woff)$/.test(name)).sort(),
  )
})

test('three entries saved offline survive a hard kill and upload once, in order', async () => {
  profile = await newProfile()
  await saveThreeOffline()

  await chrome.evaluate(WRITE_CONTROL)
  await chrome.kill()
  assert.notDeepEqual(
    await filesHolding(profile, CONTROL),
    [],
    'the search must be able to find text',
  )
  for (const name of NAMES) {
    assert.deepEqual(await filesHolding(profile, name), [], `${name} lies readable on disk`)
  }

  chrome = await startChrome()
  await chrome.send('Page.navigate', { url: `${origin}/login` })
  await signIn(chrome, user.username, PASSWORD)
  await until('three uploads', () => received.length >= 3)
  await chrome.goTo('/dev/offline-sample')
  await allUploaded(chrome, 3)
  await sleep(1000) // time for a wrong second send to show

  assert.equal(received.length, 3, 'each entry is received once')
  assert.deepEqual(
    received.map((change) => [change.deviceId, change.seq, change.payload.registration.firstName]),
    NAMES.map((name, index) => ['REC1', index + 1, name]),
  )
  assert.equal(new Set(received.map((change) => change.idempotencyKey)).size, 3)
  assert.deepEqual(
    received.map((change) => [change.credential, change.enteredBy]),
    NAMES.map(() => ['stub-credential', String(user.id)]),
  )
})

test('after a restart with no server, a fourth entry is added and all four upload once', async () => {
  await chrome.kill()
  received.length = 0
  profile = await newProfile()
  await saveThreeOffline()
  await chrome.kill()
  await stopServer()

  chrome = await startChrome()
  await chrome.send('Page.navigate', { url: `${origin}/login` })
  await signIn(chrome, user.username, PASSWORD) // from the Service Worker's copy and the local store
  await chrome.goTo('/dev/offline-sample')
  await chrome.wait(
    'the three to be listed',
    `document.querySelectorAll('.sample-entry').length === 3`,
  )
  await saveEntry(chrome, FOURTH, 4)
  assert.equal(received.length, 0)

  await startServer()
  await setOffline(chrome, true)
  await setOffline(chrome, false) // the browser's "online"; the app then asks the server
  await chrome.wait('the lock for the password', `!!document.querySelector('.lock-overlay')`)
  assert.equal(received.length, 0, 'nothing may be sent before the password')
  await chrome.type('password', PASSWORD)
  await chrome.submit('.lock-overlay')
  await until('four uploads', () => received.length >= 4)
  await allUploaded(chrome, 4)
  await sleep(1000) // time for a wrong second send to show

  assert.deepEqual(
    received.map((change) => [change.deviceId, change.seq, change.payload.registration.firstName]),
    [...NAMES, FOURTH].map((name, index) => ['REC1', index + 1, name]),
  )
  assert.equal(new Set(received.map((change) => change.idempotencyKey)).size, 4)
})

test('two computers that registered offline end up with the same patients', async () => {
  await chrome.kill()
  received.length = 0
  await newProfile()
  const first = await openComputer('REC1')
  await newProfile()
  const second = await openComputer('REC2')
  await setOffline(first, true)
  await setOffline(second, true)
  await saveEntry(first, NAMES[0], 1)
  await saveEntry(second, NAMES[1], 1)

  const names = `[...document.querySelectorAll('.sample-patient')].map((e) => e.innerText.trim()).sort().join()`
  const both = [NAMES[0], NAMES[1]].sort().join()
  await setOffline(first, false)
  await until('the first upload', () => received.length === 1)
  await setOffline(second, false)
  await second.wait('the second computer to have both', `${names} === '${both}'`)
  // The first hears of the second one's patient at its next sync, here the next reconnect.
  await setOffline(first, true)
  await setOffline(first, false)
  await first.wait('the first computer to have both', `${names} === '${both}'`)
  await first.kill()
  chrome = second
})
