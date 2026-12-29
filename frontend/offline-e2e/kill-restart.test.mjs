/* global process, console, setTimeout, WebSocket, fetch, Buffer, URL */
/**
 * AHMS-156, issue step 4: entries saved offline survive a hard kill of the browser and upload once, in order.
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
let dist, profile, server, origin, chrome

const TYPES = {
  '.js': 'text/javascript',
  '.css': 'text/css',
  '.html': 'text/html',
  '.woff2': 'font/woff2',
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
  if (path === '/api/v1/devices') return json(201, { device: {}, credential: 'stub-credential' })
  if (path === '/api/v1/sync/upload') {
    const { deviceId, changes } = await body(req)
    received.push(...changes.map((change) => ({ deviceId, ...change })))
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
      calls.set(id, (message) =>
        message.error ? reject(new Error(message.error.message)) : resolve(message.result),
      )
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
    async submit() {
      const button = `document.querySelector('.v-main button[type="submit"]')`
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
  profile = await mkdtemp(join(tmpdir(), 'ahms-offline-profile-'))
  process.env.API_BASE_URL = '' // the stub serves the app and the API from one address
  await build({
    root: ROOT,
    configFile: join(ROOT, 'vite.config.ts'),
    mode: 'offline-test', // not "production", so the sample screen is in
    logLevel: 'error',
    build: { outDir: dist, emptyOutDir: true, chunkSizeWarningLimit: 4096 },
  })
  server = createServer((req, res) =>
    handle(req, res).catch((error) => {
      console.error(error)
      res.destroy()
    }),
  )
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve))
  origin = `http://localhost:${server.address().port}`
})

after(async () => {
  await chrome?.kill().catch(() => {})
  server?.closeAllConnections()
  server?.close()
  for (const directory of [dist, profile]) {
    if (directory) await rm(directory, { recursive: true, force: true, maxRetries: 5 })
  }
})

test('three entries saved offline survive a hard kill and upload once, in order', async () => {
  chrome = await startChrome()
  await chrome.send('Page.navigate', { url: `${origin}/login` })
  await signIn(chrome)
  await chrome.goTo('/admin/this-computer')
  await chrome.type('shortName', 'REC1')
  await chrome.type('department', 'Reception')
  await chrome.submit()
  await chrome.wait('the computer to be set up', `document.body.innerText.includes('REC1,')`)
  await signIn(chrome) // the store opens with a password, so sign in again

  await chrome.goTo('/dev/offline-sample')
  await chrome.wait('the sample screen', `!!document.querySelector('input[name="firstName"]')`)
  await chrome.send('Network.emulateNetworkConditions', {
    offline: true,
    latency: 0,
    downloadThroughput: -1,
    uploadThroughput: -1,
  })
  await chrome.wait('to be offline', `navigator.onLine === false`)
  for (const [index, name] of NAMES.entries()) {
    await chrome.type('firstName', name)
    await chrome.type('mobile', '0771234567')
    await chrome.submit()
    await chrome.wait(
      `entry ${index + 1} to be saved`,
      `document.querySelectorAll('.sample-entry').length === ${index + 1}`,
    )
  }
  assert.equal(received.length, 0, 'nothing may be sent while offline')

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
})
