/* global process, fetch, Buffer, URL */
/**
 * SC3 (AHMS-42): work offline, reconnect, and nothing is lost or doubled. The built app in a real Chrome, against a
 * running backend and its database. The outage is this file's server stopping: it serves the app and passes `/api`
 * to the backend. The manual counterpart is docs/testing/sc3-offline-manual.md.
 *
 * A module that works offline adds its action to `ACTIONS`, with the check of what the server then holds.
 *
 * Needs a backend with the device API on, over a throwaway database: the run adds a user, a computer and patients.
 * AHMS_SC3_API_URL (default http://localhost:8080), AHMS_SC3_ADMIN_USERNAME, AHMS_SC3_ADMIN_PASSWORD.
 */
import assert from 'node:assert/strict'
import { randomBytes, randomInt } from 'node:crypto'
import { after, before, test } from 'node:test'
import {
  allUploaded,
  newProfile,
  origin,
  rawBody,
  saveEntry,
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

const API = process.env.AHMS_SC3_API_URL ?? 'http://localhost:8080'
const ADMIN = {
  username: process.env.AHMS_SC3_ADMIN_USERNAME,
  password: process.env.AHMS_SC3_ADMIN_PASSWORD,
}

/** New on every run, so that one database serves several runs: names are not reused. */
const run = Array.from(randomBytes(5), (byte) => String.fromCharCode(97 + (byte % 26))).join('')
const computer = `SC${run.toUpperCase()}`
const receptionist = {
  username: `sc3.${run}@example.test`,
  password: randomBytes(18).toString('base64url'),
}
const patient = (first) => ({
  firstName: `${first}${run}`,
  mobile: `07${String(randomInt(1e8)).padStart(8, '0')}`,
})

/** The offline actions, in the order they are done: three before the browser is killed, one after it restarts. */
const ACTIONS = [patient('Amara'), patient('Bandu'), patient('Chitra'), patient('Devika')]
const BEFORE_KILL = 3

/** The uploader waits 5 seconds before it tries again; a resend by the browser itself comes at once. */
const APP_RETRY_AT_LEAST_MS = 4_000

/** Every upload the backend answered, whether or not the browser got the answer. */
const uploads = []
let loseNextUploadReply = false
let chrome

/** Passes a call on to the backend. */
async function forward(req, res, path) {
  const headers = { ...req.headers }
  for (const name of ['host', 'origin', 'referer', 'connection', 'content-length']) {
    delete headers[name]
  }
  const sent = await rawBody(req)
  const answer = await fetch(new URL(req.url, API), {
    method: req.method,
    headers,
    body: sent.length ? sent : undefined,
  })
  const body = Buffer.from(await answer.arrayBuffer())
  if (path === '/api/v1/sync/upload') {
    uploads.push({
      at: Date.now(),
      status: answer.status,
      sent: JSON.parse(sent),
      answer: JSON.parse(body),
    })
    if (loseNextUploadReply) {
      loseNextUploadReply = false
      // The server has applied the changes, and the computer never gets the answer. The connection breaks after the
      // headers: broken before them, Chrome resends by itself and the app's own retry is never used.
      res.writeHead(answer.status, { 'Content-Length': body.length })
      res.flushHeaders()
      res.destroy()
      return
    }
  }
  res.writeHead(answer.status, {
    'Content-Type': answer.headers.get('content-type') ?? 'application/json',
  })
  res.end(body)
}

/** A call by the test itself, straight to the backend. */
async function call(path, { token, body, expect = 200 } = {}) {
  const answer = await fetch(new URL(`/api/v1${path}`, API), {
    method: body ? 'POST' : 'GET',
    headers: {
      ...(body && { 'Content-Type': 'application/json' }),
      ...(token && { Authorization: `Bearer ${token}` }),
    },
    body: body && JSON.stringify(body),
  })
  assert.equal(answer.status, expect, `${path} answered ${answer.status}`)
  return answer.status === 204 ? undefined : answer.json()
}

const login = async (user) => (await call('/auth/login', { body: user })).accessToken

before(async () => {
  assert.ok(
    ADMIN.username && ADMIN.password,
    'Set AHMS_SC3_ADMIN_USERNAME and AHMS_SC3_ADMIN_PASSWORD',
  )
  const token = await login(ADMIN)
  const role = (await call('/admin/users/roles', { token })).find((r) => r.code === 'RECEPTION')
  const { link } = await call('/admin/users', {
    token,
    body: { name: 'SC3 Receptionist', email: receptionist.username, roleIds: [role.id] },
    expect: 201,
  })
  await call('/auth/password-reset', {
    body: { token: link.token, newPassword: receptionist.password },
    expect: 204,
  })
  await setUp(forward)
})

after(tearDown)

async function open() {
  chrome = await startChrome()
  await chrome.send('Page.navigate', { url: `${origin}/login` })
}

async function save(index) {
  const { firstName, mobile } = ACTIONS[index]
  await saveEntry(chrome, firstName, index + 1, mobile)
}

/** The temporary numbers on the sample screen, in order. */
const listedNumbers = () =>
  chrome.evaluate(
    `[...document.querySelectorAll('.sample-entry')].map((e) => e.innerText.match(/TMP-[A-Z0-9-]+/)?.[0])`,
  )

const temporary = (count) =>
  Array.from({ length: count }, (_, i) => `TMP-${computer}-${String(i + 1).padStart(4, '0')}`)

/** Each patient is on the server exactly once, under its own permanent number. */
async function checkServer() {
  const token = await login(receptionist) // the admin's limited grant sees no patient
  const pids = []
  for (const { firstName, mobile } of ACTIONS) {
    for (const q of [firstName, mobile]) {
      const found = await call('/patients/search', { token, body: { q } })
      assert.equal(found.totalItems, 1, `patients found for ${firstName} by ${q}`)
      assert.equal(found.items[0].mobile, mobile)
      assert.match(found.items[0].pid, /^PID\d+$/)
      pids.push(found.items[0].pid)
    }
  }
  assert.equal(new Set(pids).size, ACTIONS.length, `one number each: ${pids}`)
}

test('SC3: an outage, a killed browser and a lost reply lose and double nothing', async () => {
  await newProfile()
  await open()
  await signIn(chrome, ADMIN.username, ADMIN.password)
  await setUpComputer(chrome, computer, 'Reception')
  await chrome.wait('the app to be cached', `navigator.serviceWorker.ready.then(() => true)`)
  await chrome.kill()

  // The first sign-in online is what lets this user sign in offline later.
  await open()
  await signIn(chrome, receptionist.username, receptionist.password)
  await chrome.goTo('/dev/offline-sample')
  await chrome.wait('the sample screen', `!!document.querySelector('input[name="firstName"]')`)

  await stopServer()
  for (let i = 0; i < BEFORE_KILL; i += 1) await save(i)
  assert.deepEqual(await listedNumbers(), temporary(BEFORE_KILL))
  await chrome.kill()

  await open()
  await signIn(chrome, receptionist.username, receptionist.password)
  await chrome.goTo('/dev/offline-sample')
  await chrome.wait(
    'the entries to be listed',
    `document.querySelectorAll('.sample-entry').length === ${BEFORE_KILL}`,
  )
  assert.deepEqual(await listedNumbers(), temporary(BEFORE_KILL))
  for (let i = BEFORE_KILL; i < ACTIONS.length; i += 1) await save(i)
  assert.deepEqual(await listedNumbers(), temporary(ACTIONS.length))
  assert.equal(uploads.length, 0, 'nothing can have reached the server')

  loseNextUploadReply = true
  await startServer()
  // The browser never thought it was offline, as when only the router's line is cut: the app has to notice by itself.
  await chrome.wait('the lock for the password', `!!document.querySelector('.lock-overlay')`)
  await chrome.type('password', receptionist.password)
  await chrome.submit('.lock-overlay')
  await until('the entries to be sent again', () => uploads.length >= 2)
  await allUploaded(chrome, ACTIONS.length)
  await sleep(1000) // time for a wrong further send to show

  const [lost, ...again] = uploads
  assert.equal(again.length, 1, 'sent again once')
  assert.ok(again[0].at - lost.at > APP_RETRY_AT_LEAST_MS, 'the resend is the app retrying')
  assert.equal(lost.status, 200)
  assert.deepEqual(
    lost.answer.results.map((r) => [r.status, r.replayed]),
    ACTIONS.map(() => ['APPLIED', false]),
  )
  for (const upload of again) {
    assert.deepEqual(upload.sent.changes, lost.sent.changes, 'the same changes, the same keys')
    assert.ok(
      upload.answer.results.every((r) => r.replayed),
      'the server applies none of them twice',
    )
  }
  await checkServer()

  // Reload and sign in once more: nothing is sent or created a second time.
  const sends = uploads.length
  await chrome.kill()
  await open()
  await signIn(chrome, receptionist.username, receptionist.password)
  await chrome.goTo('/dev/offline-sample')
  await allUploaded(chrome, ACTIONS.length)
  await sleep(2000)
  assert.equal(uploads.length, sends)
  await checkServer()

  const token = await login(ADMIN)
  const clashes = await call('/sync/conflicts?status=OPEN', { token })
  assert.equal(clashes.totalItems, 0, 'no clash is left to review')
  const device = (await call('/devices', { token })).find((d) => d.shortName === computer)
  assert.ok(device?.lastUploadAt, 'the server saw this computer upload')
})
