/* global process, console, setTimeout, clearTimeout, WebSocket, fetch, Buffer, URL */
/**
 * AHMS-156, issue step 4: entries saved offline survive a hard kill of the browser and upload once, in order.
 * Also: the app opens and signs in after a restart with no server, and Chrome can install it.
 *
 * Builds the app with the offline sample screen, serves it with a stub of the API, and drives a real Chrome
 * (CHROME_PATH) over its debugging protocol. No dependency beyond Node and Vite.
 */
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { existsSync } from 'node:fs'
import { mkdtemp, readdir, readFile, rm, stat } from 'node:fs/promises'
import { createServer } from 'node:http'
import { tmpdir } from 'node:os'
import { extname, join, normalize } from 'node:path'
import { after, before, test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { build } from 'vite'

const ROOT = fileURLToPath(new URL('..', import.meta.url))
const CHROME =
  process.env.CHROME_PATH ??
  (process.platform === 'darwin'
    ? '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'
    : '/usr/bin/google-chrome')
const NAMES = ['Zzkillone', 'Zzkilltwo', 'Zzkillthree']
const FOURTH = 'Zzkillfour'
const PASSWORD = 'offline-test-password'
const WAIT_MS = 20_000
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
let dist, profile, server, port, origin, chrome
const profiles = []
/** Every browser still running: a failed test must not leave one behind, or the run never ends. */
const running = new Set()

const TYPES = {
  '.js': 'text/javascript',
  '.css': 'text/css',
  '.html': 'text/html',
  '.woff2': 'font/woff2',
  '.png': 'image/png',
  '.webmanifest': 'application/manifest+json',
}

async function body(req) {
  const chunks = []
  for await (const chunk of req) chunks.push(chunk)
  return chunks.length ? JSON.parse(Buffer.concat(chunks).toString()) : {}
}

async function handle(req, res) {
  const path = new URL(req.url, 'http://localhost').pathname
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
    const { deviceId, changes } = await body(req)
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
  if (path.startsWith('/api/')) return json(404)
  const file = normalize(join(dist, path))
  const found = file.startsWith(dist) && extname(file) && existsSync(file)
  const served = found ? file : join(dist, 'index.html')
  res.writeHead(200, { 'Content-Type': TYPES[extname(served)] ?? 'application/octet-stream' })
  res.end(await readFile(served))
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

/** Serves the app and the stub API; after a stop it listens on the same address again. */
async function startServer() {
  server = createServer((req, res) =>
    handle(req, res).catch((error) => {
      console.error(error)
      res.destroy()
    }),
  )
  await new Promise((resolve) => server.listen(port ?? 0, '127.0.0.1', resolve))
  port = server.address().port
  origin = `http://localhost:${port}`
}

async function stopServer() {
  server.closeAllConnections()
  await new Promise((resolve) => server.close(resolve))
}

/** A browser that has never seen the app. */
async function newProfile() {
  profile = await mkdtemp(join(tmpdir(), 'ahms-offline-profile-'))
  profiles.push(profile)
}

async function until(what, check) {
  const end = Date.now() + WAIT_MS
  let last
  while (Date.now() < end) {
    try {
      const value = await check()
      if (value) return value
    } catch (error) {
      last = error
    }
    await sleep(100)
  }
  throw new Error(`Timed out waiting for ${what}`, { cause: last })
}

/** Starts Chrome on the profile and returns its first page. */
async function startChrome() {
  const portFile = join(profile, 'DevToolsActivePort')
  await rm(portFile, { force: true })
  const child = spawn(
    CHROME,
    [
      '--headless=new',
      '--remote-debugging-port=0',
      `--user-data-dir=${profile}`,
      '--no-first-run',
      '--no-default-browser-check',
      // Keep this test from touching the keychain of the person running it.
      '--use-mock-keychain',
      '--password-store=basic',
      'about:blank',
    ],
    { stdio: 'ignore', detached: true },
  )
  const exited = new Promise((resolve) => child.once('exit', resolve))
  running.add(child)
  void exited.then(() => running.delete(child))
  const port = await until(
    'Chrome to start',
    async () => (await readFile(portFile, 'utf8')).split('\n')[0],
  )
  const target = await until('a page', async () => {
    const list = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json()
    return list.find((entry) => entry.type === 'page')
  })

  const socket = new WebSocket(target.webSocketDebuggerUrl)
  await new Promise((resolve, reject) => {
    socket.onopen = resolve
    socket.onerror = reject
  })
  const calls = new Map()
  let id = 0
  socket.onmessage = ({ data }) => {
    const message = JSON.parse(data)
    calls.get(message.id)?.(message)
  }
  const send = (method, params = {}) =>
    new Promise((resolve, reject) => {
      id += 1
      // A call that is never answered, such as waiting for a worker that never installs, must fail.
      const unanswered = setTimeout(() => reject(new Error(`No answer to ${method}`)), WAIT_MS)
      calls.set(id, (message) => {
        clearTimeout(unanswered)
        if (message.error) reject(new Error(message.error.message))
        else resolve(message.result)
      })
      socket.send(JSON.stringify({ id, method, params }))
    })

  const evaluate = async (expression) => {
    const { result, exceptionDetails } = await send('Runtime.evaluate', {
      expression,
      awaitPromise: true,
      returnByValue: true,
    })
    if (exceptionDetails) throw new Error(exceptionDetails.text)
    return result.value
  }

  const page = {
    send,
    evaluate,
    wait: (what, expression) => until(what, () => evaluate(expression)),
    goTo: (path) =>
      evaluate(
        `document.querySelector('#app').__vue_app__.config.globalProperties.$router.push('${path}').then(() => true)`,
      ),
    async type(name, text) {
      const input = `document.querySelector('input[name="${name}"]')`
      await page.wait(`the ${name} field`, `!!${input}`)
      await evaluate(`${input}.focus(), ${input}.select(), true`)
      await send('Input.insertText', { text })
    },
    async submit(within = '.v-main') {
      const button = `document.querySelector('${within} button[type="submit"]')`
      await page.wait('an enabled submit button', `${button}?.disabled === false`)
      await evaluate(`${button}.click(), true`)
    },
    /** SIGKILL to the whole process group: nothing gets a chance to flush or close. */
    async kill() {
      socket.onmessage = null
      process.kill(-child.pid, 'SIGKILL')
      await exited
      await sleep(500)
    },
  }
  await send('Network.enable')
  return page
}

async function signIn(page) {
  await page.wait('the app', `!!document.querySelector('#app')?.__vue_app__`)
  await page.goTo('/login')
  // The page moves the focus to the username field a moment after showing it. Typed before that, the
  // password can land in the username field.
  await page.wait(
    'the username field to take the focus',
    `document.activeElement?.name === 'username'`,
  )
  await page.type('username', user.username)
  await page.type('password', PASSWORD)
  await page.submit()
  await page.wait('to be signed in', `!document.querySelector('.login-page')`)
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
  assert.ok(existsSync(CHROME), `Chrome not found at ${CHROME}; set CHROME_PATH`)
  dist = await mkdtemp(join(tmpdir(), 'ahms-offline-dist-'))
  process.env.API_BASE_URL = '' // the stub serves the app and the API from one address
  await build({
    root: ROOT,
    configFile: join(ROOT, 'vite.config.ts'),
    mode: 'offline-test', // not "production", so the sample screen is in
    logLevel: 'error',
    build: { outDir: dist, emptyOutDir: true, chunkSizeWarningLimit: 4096 },
  })
  await startServer()
})

after(async () => {
  for (const child of running) process.kill(-child.pid, 'SIGKILL')
  await sleep(500)
  server?.closeAllConnections()
  server?.close()
  for (const directory of [dist, ...profiles]) {
    if (directory) await rm(directory, { recursive: true, force: true, maxRetries: 5 })
  }
})

const setOffline = (page, offline) =>
  page.send('Network.emulateNetworkConditions', {
    offline,
    latency: 0,
    downloadThroughput: -1,
    uploadThroughput: -1,
  })

/** Saves one quick registration and waits until `count` entries are listed. */
async function saveEntry(page, name, count) {
  await page.type('firstName', name)
  await page.type('mobile', '0771234567')
  await page.submit()
  await page.wait(
    `entry ${count} to be saved`,
    `document.querySelectorAll('.sample-entry').length === ${count}`,
  )
}

/** Registers the browser of the current profile as a computer and opens the sample screen. */
async function setUpComputer(shortName) {
  const page = await startChrome()
  await page.send('Page.navigate', { url: `${origin}/login` })
  await signIn(page)
  await page.goTo('/admin/this-computer')
  await page.type('shortName', shortName)
  await page.type('department', 'Reception')
  await page.submit()
  await page.wait('the computer to be set up', `document.body.innerText.includes('${shortName},')`)
  await signIn(page) // the store opens with a password, so sign in again
  await page.wait('the app to be cached', `navigator.serviceWorker.ready.then(() => true)`)
  await page.goTo('/dev/offline-sample')
  await page.wait('the sample screen', `!!document.querySelector('input[name="firstName"]')`)
  return page
}

/** Sets the computer up in a browser that has never seen it, goes offline and saves the three entries. */
async function saveThreeOffline() {
  chrome = await setUpComputer('REC1')
  await setOffline(chrome, true)
  await chrome.wait('to be offline', `navigator.onLine === false`)
  for (const [index, name] of NAMES.entries()) await saveEntry(chrome, name, index + 1)
  assert.equal(received.length, 0, 'nothing may be sent while offline')
}

test('Chrome finds nothing against installing the app', async () => {
  await newProfile()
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
  await newProfile()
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
  await signIn(chrome)
  await until('three uploads', () => received.length >= 3)
  await chrome.goTo('/dev/offline-sample')
  await chrome.wait(
    'all three to show as uploaded',
    `[...document.querySelectorAll('.sample-entry')].filter((e) => e.innerText.includes('Uploaded')).length === 3`,
  )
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
  await newProfile()
  await saveThreeOffline()
  await chrome.kill()
  await stopServer()

  chrome = await startChrome()
  await chrome.send('Page.navigate', { url: `${origin}/login` })
  await signIn(chrome) // from the Service Worker's copy and the local store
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
  await chrome.wait(
    'all four to show as uploaded',
    `[...document.querySelectorAll('.sample-entry')].filter((e) => e.innerText.includes('Uploaded')).length === 4`,
  )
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
  const first = await setUpComputer('REC1')
  await newProfile()
  const second = await setUpComputer('REC2')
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
