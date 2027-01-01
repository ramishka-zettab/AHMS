/* global process, console, setTimeout, clearTimeout, WebSocket, fetch, Buffer, URL */
/**
 * Offline test harness (AHMS-156, AHMS-42): builds the app with the offline sample screen, serves it, and drives a
 * real Chrome (CHROME_PATH) over its debugging protocol, so a test can cut the network, kill the browser and start it
 * again. No dependency beyond Node and Vite. Used by the `*.test.mjs` files beside it.
 */
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { existsSync } from 'node:fs'
import { mkdtemp, readFile, rm } from 'node:fs/promises'
import { createServer } from 'node:http'
import { tmpdir } from 'node:os'
import { extname, join, normalize } from 'node:path'
import { fileURLToPath } from 'node:url'
import { build } from 'vite'

const ROOT = fileURLToPath(new URL('..', import.meta.url))
const CHROME =
  process.env.CHROME_PATH ??
  (process.platform === 'darwin'
    ? '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'
    : '/usr/bin/google-chrome')
const WAIT_MS = 20_000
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

let dist, server, port, profile
export let origin
const profiles = []
/** Reads a request body as it was sent. */
export async function rawBody(req) {
  const chunks = []
  for await (const chunk of req) chunks.push(chunk)
  return Buffer.concat(chunks)
}

export const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

/** The built app. Any path without a file is the app itself. */
async function serveApp(path, res) {
  const file = normalize(join(dist, path))
  const found = file.startsWith(dist) && extname(file) && existsSync(file)
  const served = found ? file : join(dist, 'index.html')
  res.writeHead(200, { 'Content-Type': TYPES[extname(served)] ?? 'application/octet-stream' })
  res.end(await readFile(served))
}

let api

/** Listens; after a stop it listens on the same address again. `/api/` requests go to the test's handler. */
export async function startServer() {
  server = createServer((req, res) => {
    const path = new URL(req.url, 'http://localhost').pathname
    Promise.resolve(path.startsWith('/api/') ? api(req, res, path) : serveApp(path, res)).catch(
      (error) => {
        console.error(error)
        res.destroy()
      },
    )
  })
  await new Promise((resolve) => server.listen(port ?? 0, '127.0.0.1', resolve))
  port = server.address().port
  origin = `http://localhost:${port}`
}

export async function stopServer() {
  server.closeAllConnections()
  await new Promise((resolve) => server.close(resolve))
}

/** Call from `before`: checks for Chrome, builds the app into a temporary folder and serves it. */
export async function setUp(apiHandler) {
  assert.ok(existsSync(CHROME), `Chrome not found at ${CHROME}; set CHROME_PATH`)
  api = apiHandler
  dist = await mkdtemp(join(tmpdir(), 'ahms-offline-dist-'))
  process.env.API_BASE_URL = '' // this server answers for the app and the API from one address
  await build({
    root: ROOT,
    configFile: join(ROOT, 'vite.config.ts'),
    mode: 'offline-test', // not "production", so the sample screen is in
    logLevel: 'error',
    build: { outDir: dist, emptyOutDir: true, chunkSizeWarningLimit: 4096 },
  })
  await startServer()
  return dist
}

/** Call from `after`. */
export async function tearDown() {
  for (const child of running) process.kill(-child.pid, 'SIGKILL')
  await sleep(500)
  server?.closeAllConnections()
  server?.close()
  for (const directory of [dist, ...profiles]) {
    if (directory) await rm(directory, { recursive: true, force: true, maxRetries: 5 })
  }
}

/** A browser that has never seen the app. */
export async function newProfile() {
  profile = await mkdtemp(join(tmpdir(), 'ahms-offline-profile-'))
  profiles.push(profile)
  return profile
}

export async function until(what, check) {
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
export async function startChrome() {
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

export async function signIn(page, username, password) {
  await page.wait('the app', `!!document.querySelector('#app')?.__vue_app__`)
  await page.goTo('/login')
  // The page moves the focus to the username field a moment after showing it. Typed before that, the
  // password can land in the username field.
  await page.wait(
    'the username field to take the focus',
    `document.activeElement?.name === 'username'`,
  )
  await page.type('username', username)
  await page.type('password', password)
  await page.submit()
  await page.wait('to be signed in', `!document.querySelector('.login-page')`)
}

export const setOffline = (page, offline) =>
  page.send('Network.emulateNetworkConditions', {
    offline,
    latency: 0,
    downloadThroughput: -1,
    uploadThroughput: -1,
  })

/** Saves one quick registration and waits until `count` entries are listed. */
export async function saveEntry(page, name, count, mobile = '0771234567') {
  await page.type('firstName', name)
  await page.type('mobile', mobile)
  await page.submit()
  await page.wait(
    `entry ${count} to be saved`,
    `document.querySelectorAll('.sample-entry').length === ${count}`,
  )
}

/** Sets this computer up as `shortName`; the signed-in user needs `settings.edit`. */
/** With `wardMain`, `department` is the ward's code. */
export async function setUpComputer(page, shortName, department, wardMain = false) {
  await page.goTo('/admin/this-computer')
  await page.type('shortName', shortName)
  await page.type('department', department)
  if (wardMain) {
    await page.evaluate(`document.querySelector('.v-main input[type="checkbox"]').click(), true`)
  }
  await page.submit()
  await page.wait('the computer to be set up', `document.body.innerText.includes('${shortName},')`)
}

/** Waits until the sample screen shows `count` entries as uploaded. */
export const allUploaded = (page, count) =>
  page.wait(
    `all ${count} to show as uploaded`,
    `[...document.querySelectorAll('.sample-entry')].filter((e) => e.innerText.includes('Uploaded')).length === ${count}`,
  )
