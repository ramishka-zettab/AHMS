/* global process, fetch, Buffer, URL */
/**
 * SC3 (AHMS-42): work offline, reconnect, and nothing is lost or doubled. The built app in a real Chrome, against a
 * running backend and its database. The outage is this file's server stopping: it serves the app and passes `/api`
 * to the backend. The manual counterpart is docs/testing/sc3-offline-manual.md.
 *
 * A module that works offline adds its action to `ACTIONS`, with the check of what the server then holds. An
 * action done on its own screen, such as the walk-in check-in (AHMS-276) the therapy session (AHMS-69) or a bed's
 * state (AHMS-79), is a test of its own below.
 * Paper prescriptions (AHMS-116) are a test of their own too: one whose reply is lost, two typed without a connection.
 * The last test goes on with those patients as their doctor (AHMS-139, the part of SC5 that is built): the queue and
 * the view-only history. It is here because it needs what the walk-in test leaves on the server.
 *
 * The test after that leaves entries behind for a colleague to send for review (AHMS-273), with copies sealed by
 * the real browser and opened by the real server.
 *
 * Needs a backend with the device API on and `OFFLINE_RECOVERY_KEY` set, over a throwaway database: the run adds
 * users, a doctor's schedule, computers, patients, visits, a therapy, a package and a session, and two
 * wards.
 * AHMS_SC3_API_URL (default http://localhost:8080), AHMS_SC3_ADMIN_USERNAME, AHMS_SC3_ADMIN_PASSWORD.
 */
import assert from 'node:assert/strict'
import { randomBytes, randomInt } from 'node:crypto'
import { readFile } from 'node:fs/promises'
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
const colleague = {
  username: `sc3.colleague.${run}@example.test`,
  password: randomBytes(18).toString('base64url'),
}
const patient = (first) => ({
  firstName: `${first}${run}`,
  mobile: `07${String(randomInt(1e8)).padStart(8, '0')}`,
})

/** The offline actions, in the order they are done: three before the browser is killed, one after it restarts. */
const ACTIONS = [patient('Amara'), patient('Bandu'), patient('Chitra'), patient('Devika')]
const BEFORE_KILL = 3

const en = JSON.parse(await readFile(new URL('../src/locales/en.json', import.meta.url), 'utf8'))
const doctorName = `SC3 Doctor ${run}`
const doctor = {
  username: `sc3.doctor.${run}@example.test`,
  password: randomBytes(18).toString('base64url'),
}
let doctorId
const pharmacist = {
  username: `sc3.pharmacist.${run}@example.test`,
  password: randomBytes(18).toString('base64url'),
}
let loseNextPrescriptionReply = false
/** The two patients of the walk-in test, in the order of their tokens. */
let checkedIn

/** The uploader waits 5 seconds before it tries again; a resend by the browser itself comes at once. */
const APP_RETRY_AT_LEAST_MS = 4_000
/** Longer than Vuetify's opening and scroll movements. */
const SETTLE_MS = 500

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
  if (path === '/api/v1/prescriptions' && req.method === 'POST' && loseNextPrescriptionReply) {
    loseNextPrescriptionReply = false
    // As above: the server has saved it, and the screen never learns that.
    assert.equal(answer.status, 201)
    res.writeHead(answer.status, { 'Content-Length': body.length })
    res.flushHeaders()
    res.destroy()
    return
  }
  res.writeHead(answer.status, {
    'Content-Type': answer.headers.get('content-type') ?? 'application/json',
  })
  res.end(body)
}

/** A call by the test itself, straight to the backend. */
async function call(path, { token, body, method = body ? 'POST' : 'GET', expect = 200 } = {}) {
  const answer = await fetch(new URL(`/api/v1${path}`, API), {
    method,
    headers: {
      ...(body && { 'Content-Type': 'application/json' }),
      ...(token && { Authorization: `Bearer ${token}` }),
    },
    body: body && JSON.stringify(body),
  })
  // Error bodies hold codes and field names only, so they are safe to show.
  const text = await answer.text()
  assert.equal(answer.status, expect, `${path} answered ${answer.status} ${answer.ok ? '' : text}`)
  return text ? JSON.parse(text) : undefined
}

const login = async (user) => (await call('/auth/login', { body: user })).accessToken

async function addReceptionist(adminToken, roles, name, user) {
  const { link } = await call('/admin/users', {
    token: adminToken,
    body: { name, email: user.username, roleIds: [roles.find((r) => r.code === 'RECEPTION').id] },
    expect: 201,
  })
  await call('/auth/password-reset', {
    body: { token: link.token, newPassword: user.password },
    expect: 204,
  })
}

/** A doctor on duty all of today, so that there is someone to check a walk-in in with. */
async function addDoctorOnDuty(adminToken, roles) {
  const { link } = await call('/admin/users', {
    token: adminToken,
    body: {
      name: doctorName,
      email: doctor.username,
      roleIds: [roles.find((r) => r.code === 'DOCTOR').id],
    },
    expect: 201,
  })
  await call('/auth/password-reset', {
    body: { token: link.token, newPassword: doctor.password },
    expect: 204,
  })
  const accounts = await call('/opd/doctor-profiles/users', { token: adminToken })
  const { id: userId } = accounts.find((account) => account.name === doctorName)
  const profile = await call('/opd/doctor-profiles', {
    token: adminToken,
    body: { userId, registrationNumber: `SC3-${run}`, active: true },
    expect: 201,
  })
  doctorId = profile.id
  // The weekday where the hospital is; 1 is Monday.
  const today = new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Colombo' })
  const weekday = new Date(`${today}T00:00:00Z`).getUTCDay() || 7
  await call(`/opd/doctors/${doctorId}/sessions`, {
    token: await login(receptionist),
    body: { weekday, start: '00:00', end: '23:59' },
    expect: 201,
  })
}

before(async () => {
  assert.ok(
    ADMIN.username && ADMIN.password,
    'Set AHMS_SC3_ADMIN_USERNAME and AHMS_SC3_ADMIN_PASSWORD',
  )
  const token = await login(ADMIN)
  const roles = await call('/admin/users/roles', { token })
  await addReceptionist(token, roles, 'SC3 Receptionist', receptionist)
  await addReceptionist(token, roles, 'SC3 Colleague', colleague)
  await addDoctorOnDuty(token, roles)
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
async function checkServer(patients = ACTIONS) {
  const token = await login(receptionist) // the admin's limited grant sees no patient
  const pids = []
  for (const { firstName, mobile } of patients) {
    for (const q of [firstName, mobile]) {
      const found = await call('/patients/search', { token, body: { q } })
      assert.equal(found.totalItems, 1, `patients found for ${firstName} by ${q}`)
      assert.equal(found.items[0].mobile, mobile)
      assert.match(found.items[0].pid, /^PID\d+$/)
      pids.push(found.items[0].pid)
    }
  }
  assert.equal(new Set(pids).size, patients.length, `one number each: ${pids}`)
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

/** A real mouse click in the middle of the element: Vuetify's lists open on the press, not on `click()`. */
async function click(what, element) {
  await chrome.wait(what, `!!(${element}) && !(${element}).disabled`)
  await chrome.evaluate(`(${element}).scrollIntoView({ block: 'nearest' }), true`)
  // A list moves after a scroll and while it opens; a click aimed before it settles lands on what is underneath.
  await sleep(SETTLE_MS)
  // A menu that is still opening lets clicks through to the page behind it, so wait until this one would land.
  const { x, y } = await chrome.wait(
    `${what} to take a click`,
    `(() => {
      const target = ${element}
      const box = target.getBoundingClientRect()
      const at = { x: box.x + box.width / 2, y: box.y + box.height / 2 }
      const hit = document.elementFromPoint(at.x, at.y)
      return hit && (target.contains(hit) || hit.contains(target)) ? at : null
    })()`,
  )
  for (const type of ['mousePressed', 'mouseReleased']) {
    await chrome.send('Input.dispatchMouseEvent', { type, x, y, button: 'left', clickCount: 1 })
  }
}

const byTest = (name) => `document.querySelector('[data-test="${name}"]')`

async function fill(name, text) {
  const input = `document.querySelector('[data-test="${name}"] input')`
  await chrome.wait(`the ${name} field`, `!!${input}`)
  await chrome.evaluate(`${input}.focus(), ${input}.select(), true`)
  await chrome.send('Input.insertText', { text })
}

/** Picks `option` in the list of the quick registration field labelled `label`. */
async function pick(label, option) {
  await click(
    `the ${label} list`,
    `[...document.querySelectorAll('[data-test="quick-form"] .v-select')]
      .find((s) => s.querySelector('label')?.textContent.trim() === '${label}')
      ?.querySelector('.v-field')`,
  )
  const item = `[...document.querySelectorAll('.v-overlay--active .v-list-item')]
    .find((i) => i.textContent.trim() === '${option}')`
  await click(`the ${option} choice`, item)
  await chrome.wait('the list to close', `!document.querySelector('.v-overlay--active')`)
}

/** Checks the chosen patient in with the test's doctor and returns the token shown. */
async function issueToken() {
  await click('the doctor', `document.querySelector('[data-test="doctor-${doctorId}"] input')`)
  await click('the issue button', byTest('issue'))
  return chrome.wait(
    'the token',
    `document.querySelector('[data-test="done"] .text-h4')?.textContent.trim()`,
  )
}

/** The doctor's queue for today holds exactly these tokens, each for its own patient. */
async function checkQueue(token, expected) {
  const { rooms } = await call('/opd/queue', { token })
  const room = rooms.find((r) => r.doctorId === doctorId)
  const held = [room.current, ...room.waiting].filter(Boolean)
  assert.deepEqual(
    held.map((e) => `${e.tokenNo} ${e.pid}`).sort(),
    expected.map((e) => `${e.tokenNo} ${e.pid}`).sort(),
  )
}

test('SC3: a walk-in online, and a new patient checked in without a connection', async () => {
  const token = await login(receptionist)
  const known = patient('Eshan')
  const { id } = await call('/patients/quick', {
    token,
    body: {
      ...known,
      sexCode: 'MALE',
      ageYears: 40,
      language: 'EN',
      patientType: 'PAYING',
      privacyNotice: { signed: true, signedBy: 'PATIENT' },
    },
    expect: 201,
  })
  // The computer and the receptionist are those of the test above.
  await chrome.goTo('/walk-in')
  await fill('query', known.firstName)
  await click('the find button', byTest('find'))
  await click('the patient', byTest(`patient-${id}`))
  const onlineToken = await issueToken()
  const { pid } = (await call('/patients/search', { token, body: { q: known.firstName } })).items[0]
  const online = { tokenNo: onlineToken, pid }
  await checkQueue(token, [online])

  await click('the next button', byTest('next'))
  const uploadsBefore = uploads.length
  await stopServer()
  await setOffline(chrome, true)
  await chrome.wait('the offline notice', `!!${byTest('offline')}`)

  const walkIn = patient('Fazna')
  await click('quick register', byTest('quick'))
  await fill('firstName', walkIn.firstName)
  await pick(en.registration.field.sexCode, 'Female')
  await fill('age', '35')
  await fill('mobile', walkIn.mobile)
  await pick(en.registration.field.language, en.registration.language.EN)
  await pick(en.registration.field.patientType, en.registration.patientType.PAYING)
  await click('the signed box', `document.querySelector('[data-test="signed"] input')`)
  await pick(en.registration.field.signedBy, en.registration.signer.PATIENT)
  await click('the save button', byTest('quick-save'))
  await chrome.wait('the new patient to be chosen', `!!${byTest('chosen')}`)
  const offlineToken = await issueToken()
  assert.equal(offlineToken, `W-${computer}-001`)
  assert.ok(await chrome.evaluate(`!!${byTest('queued')}`), 'it says it is saved here')
  assert.equal(uploads.length, uploadsBefore, 'nothing can have reached the server')

  await startServer()
  await setOffline(chrome, false)
  const changes = () => uploads.slice(uploadsBefore).flatMap((u) => u.answer.results ?? [])
  await until('the registration and the walk-in to be sent', () => changes().length >= 2)
  await sleep(1000) // time for a wrong further send to show
  assert.deepEqual(
    changes().map((r) => [r.status, r.replayed]),
    [
      ['APPLIED', false],
      ['APPLIED', false],
    ],
  )

  const found = await call('/patients/search', { token, body: { q: walkIn.firstName } })
  assert.equal(found.totalItems, 1, 'the patient is on the server once')
  checkedIn = [
    { ...known, id },
    { ...walkIn, id: found.items[0].id },
  ]
  await checkQueue(token, [online, { tokenNo: offlineToken, pid: found.items[0].pid }])
  const clashes = await call('/sync/conflicts?status=OPEN', { token: await login(ADMIN) })
  assert.equal(clashes.totalItems, 0)
})

/** A user with one seeded role, who can sign in. */
async function addUser(name, user, roleCode) {
  const token = await login(ADMIN)
  const roles = await call('/admin/users/roles', { token })
  const { link } = await call('/admin/users', {
    token,
    body: { name, email: user.username, roleIds: [roles.find((r) => r.code === roleCode).id] },
    expect: 201,
  })
  await call('/auth/password-reset', {
    body: { token: link.token, newPassword: user.password },
    expect: 204,
  })
}

/** Opens the list of the select marked `name` and picks the choice that holds `text`. */
async function choose(name, text) {
  await click(`the ${name} list`, `document.querySelector('[data-test="${name}"] .v-field')`)
  await click(
    `the ${text} choice`,
    `[...document.querySelectorAll('.v-overlay--active .v-list-item')]
      .find((i) => i.textContent.includes('${text}'))`,
  )
  await chrome.wait('the list to close', `!document.querySelector('.v-overlay--active')`)
}

/** Whether this computer has stored what prescription entry needs without a connection. */
const ENTRY_DATA_STORED = `(async () => {
  for (const { name } of await indexedDB.databases()) {
    const db = await new Promise((done) => (indexedDB.open(name).onsuccess = (e) => done(e.target.result)))
    const keys = db.objectStoreNames.contains('records')
      ? await new Promise((done) =>
          (db.transaction('records').objectStore('records').getAllKeys().onsuccess = (e) => done(e.target.result)))
      : []
    db.close()
    if (keys.some((key) => key.includes('prescriptionEntry'))) return true
  }
  return false
})()`

/** Types the line and the paper number, ticks the check, saves and returns the number shown. */
async function enterPrescription(medicine, paper) {
  if (paper) await fill('paper', paper)
  else await click('the no number box', `document.querySelector('[data-test="no-paper"] input')`)
  await choose('medicine-0', medicine)
  await fill('dose-0', '10 ml')
  await fill('days-0', '5')
  await fill('qty-0', '2')
  await click('the checked box', `document.querySelector('[data-test="checked"] input')`)
  await click('the save button', byTest('save'))
  return chrome.wait(
    'the prescription number',
    `document.querySelector('[data-test="done"] .text-h5')?.textContent.trim()`,
  )
}

/** This run's prescriptions on the server: those of its doctor. */
async function prescriptionsOnServer(token) {
  const found = []
  for (let page = 0, pages = 1; page < pages; page += 1) {
    const answer = await call(`/prescriptions/queue?page=${page}&size=100`, { token })
    pages = answer.totalPages
    found.push(...answer.items.filter((item) => item.doctorId === doctorId))
  }
  return found
}

test('SC3: paper prescriptions typed with a lost reply and without a connection', async () => {
  const admin = await login(ADMIN)
  await addUser('SC3 Pharmacist', pharmacist, 'PHARMACIST')
  const token = await login(pharmacist)
  const form = `SC3_${run.toUpperCase()}`
  await call('/admin/reference-data/medicine_form/items', {
    token: admin,
    body: { code: form, labels: { en: form }, sortOrder: 1 },
    expect: 201,
  })
  const medicine = `Medicine ${run}`
  await call('/pharmacy/items', {
    token,
    body: {
      nameEn: medicine,
      formCode: form,
      rxOnly: false,
      containsMetal: false,
      visha: false,
      externalOnly: false,
      boughtUnit: 'CARTON',
      boughtFactor: 12,
      baseUnit: 'BOTTLE',
      dispensedUnit: 'BOTTLE',
      costPrice: 100,
      salePrice: 120,
      reorderLevel: 5,
    },
    expect: 201,
  })
  const reception = await login(receptionist) // the pharmacist's limited grant cannot search patients
  const [first, second] = await Promise.all(
    checkedIn.map(async (p) => ({
      ...p,
      pid: (await call('/patients/search', { token: reception, body: { q: p.firstName } })).items[0]
        .pid,
    })),
  )
  const paper = () => String(randomInt(1e6)).padStart(6, '0')
  const [onlinePaper, offlinePaper] = [paper(), paper()]

  // The same computer, now with the pharmacist, whose first sign-in online fetches what entry needs.
  await chrome.kill()
  await open()
  await signIn(chrome, pharmacist.username, pharmacist.password)
  await chrome.goTo('/pharmacy/prescriptions')
  await chrome.wait('what entry needs to be stored', ENTRY_DATA_STORED)
  const uploadsBefore = uploads.length
  const changes = () => uploads.slice(uploadsBefore).flatMap((u) => u.answer.results ?? [])

  // The server saves it and the reply is lost: the screen queues the same entry.
  loseNextPrescriptionReply = true
  await choose('visit', first.firstName)
  const lostReply = await enterPrescription(medicine, onlinePaper)
  assert.equal(lostReply, `RX-${computer}-0001`)
  assert.equal(loseNextPrescriptionReply, false, 'the reply was lost')
  await until('the queued copy to be sent', () => changes().length >= 1)
  await click('the next button', byTest('next'))

  await stopServer()
  await setOffline(chrome, true)
  await chrome.wait('the offline notice', `!!${byTest('offline')}`)
  const sends = uploads.length

  await choose('visit', second.firstName)
  assert.equal(await enterPrescription(medicine, offlinePaper), `RX-${computer}-0002`)
  await click('the next button', byTest('next'))
  // By patient number, and a paper with no printed number.
  await fill('pid', first.pid)
  await click('the find button', byTest('find-pid'))
  await chrome.wait('the patient to be chosen', `!!${byTest('chosen')}`)
  assert.equal(await enterPrescription(medicine), `RX-${computer}-0003`)
  assert.ok(await chrome.evaluate(`!!${byTest('write-number')}`), 'says what to write on the paper')
  assert.equal(uploads.length, sends, 'nothing can have reached the server')

  await startServer()
  await setOffline(chrome, false)
  await until('the offline prescriptions to be sent', () => changes().length >= 3)
  await sleep(1000) // time for a wrong further send to show
  assert.deepEqual(
    changes().map((r) => [r.status, r.replayed]),
    [1, 2, 3].map(() => ['APPLIED', false]),
  )

  const saved = await prescriptionsOnServer(token)
  const line = ({ pid, paperNo, tempNo }) => `${pid} ${paperNo} ${tempNo}`
  assert.deepEqual(
    saved.map(line).sort(),
    [
      { pid: first.pid, paperNo: `P-${onlinePaper}`, tempNo: `RX-${computer}-0001` },
      { pid: second.pid, paperNo: `P-${offlinePaper}`, tempNo: `RX-${computer}-0002` },
      { pid: first.pid, paperNo: null, tempNo: `RX-${computer}-0003` },
    ]
      .map(line)
      .sort(),
    'each prescription is on the server exactly once',
  )
  for (const { id } of saved) {
    const { lines } = await call(`/prescriptions/${id}`, { token })
    assert.deepEqual(
      lines.map((l) => [l.nameEn, l.dose, l.days, l.qty]),
      [[medicine, '10 ml', 5, 2]],
    )
  }
  const clashes = await call('/sync/conflicts?status=OPEN', { token: admin })
  assert.equal(clashes.totalItems, 0)
})

test('the doctor sees their own queue and the full history, and can change neither', async () => {
  const [first, second] = checkedIn
  const textOf = (name) => `(${byTest(name)}?.innerText ?? '')`
  const noEntryFields = async (screen, allowed) =>
    assert.equal(
      await chrome.evaluate(
        `document.querySelectorAll('.v-main textarea, .v-main input:not([type="hidden"])').length`,
      ),
      allowed,
      `entry fields on ${screen}`,
    )
  const substance = `Substance ${run}`
  await call(`/patients/${first.id}/allergies`, {
    token: await login(receptionist),
    body: { substance },
  })
  await chrome.kill()
  await newProfile()
  await open()
  await signIn(chrome, doctor.username, doctor.password)

  await chrome.goTo('/my-queue')
  await chrome.wait(
    'both patients to be waiting',
    `${textOf('waiting')}.includes('${first.firstName}') && ${textOf('waiting')}.includes('${second.firstName}')`,
  )
  await click('the call next button', byTest('call-next'))
  await chrome.wait(
    'the first patient to be with the doctor',
    `${textOf('current')}.includes('${first.firstName}') && ${textOf('current')}.includes('${substance}')`,
  )
  assert.ok(!(await chrome.evaluate(textOf('waiting'))).includes(first.firstName))
  await noEntryFields('the queue', 0)

  await click('the history button', byTest(`history-${first.id}`))
  const registration = en.history.type.REGISTRATION
  const visit = en.history.type.VISIT
  await chrome.wait(
    'the timeline',
    `['${registration}', '${substance}', '${doctorName}'].every((text) => ${textOf('timeline')}.includes(text))`,
  )
  await noEntryFields('the history', 1) // the filter

  await click('the filter', `document.querySelector('.v-main .v-select .v-field')`)
  await click(
    `the ${visit} choice`,
    `[...document.querySelectorAll('.v-overlay--active .v-list-item')]
      .find((i) => i.textContent.trim() === '${visit}')`,
  )
  await chrome.wait(
    'only the visits',
    `${textOf('timeline')}.includes('${doctorName}') &&
      !['${registration}', '${substance}'].some((text) => ${textOf('timeline')}.includes(text))`,
  )

  // The dialog itself would stop a headless browser; what would go to paper is read at the moment of printing.
  await chrome.evaluate(
    `window.print = () => { window.__paper = document.querySelector('.history-print').textContent }, true`,
  )
  await click('the print button', byTest('print'))
  const paper = await chrome.wait('the print', `window.__paper`)
  assert.ok(paper.includes(first.firstName) && paper.includes(doctorName), paper)
  assert.ok(!paper.includes(registration), 'the filter holds on paper')
  assert.ok(paper.includes(substance), 'allergies are on paper whatever the filter shows')
})

const therapist = {
  username: `sc3.therapist.${run}@example.test`,
  password: randomBytes(18).toString('base64url'),
}
const therapyComputer = `ST${run.toUpperCase()}`

/** Puts a setting to `value` unless the database already holds one, and returns what is in force. */
async function settingOr(token, key, value) {
  const held = (await call('/admin/settings', { token })).find((s) => s.key === key)
  if (held.value !== null) return held.value
  await call('/admin/settings', {
    token,
    method: 'PUT',
    body: { changes: [{ key, value, lockVersion: held.lockVersion }] },
  })
  return value
}

/** A patient with a sold package, a plan that uses it, and a session of today for the test's therapist. */
async function bookSession(admin) {
  const today = new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Colombo' })
  const price = { amount: 1000, effectiveFrom: today, reason: 'SC3' }
  const create = (path, body, token = admin) => call(path, { token, body, expect: 201 })

  const roles = await call('/admin/users/roles', { token: admin })
  const name = `SC3 Therapist ${run}`
  const { link } = await create('/admin/users', {
    name,
    email: therapist.username,
    roleIds: [roles.find((r) => r.code === 'THERAPIST').id],
  })
  await call('/auth/password-reset', {
    body: { token: link.token, newPassword: therapist.password },
    expect: 204,
  })
  const accounts = await call('/treatment/therapists/users', { token: admin })
  const { id: therapistId } = await create('/treatment/therapists', {
    userId: accounts.find((account) => account.name === name).id,
    genderCode: 'MALE',
    active: true,
  })

  const roomType = `SC3${run.toUpperCase()}`
  await create('/admin/reference-data/therapy_room_type/items', {
    code: roomType,
    labels: { en: roomType },
  })
  const room = await create('/treatment/rooms', { name: `Room ${run}`, roomType, active: true })
  const priced = (category) =>
    create('/billing/price-items', { category, nameEn: `${category} ${run}`, price })
  const therapy = await create('/treatment/therapies', {
    nameEn: `Therapy ${run}`,
    durationMinutes: 60,
    roomType,
    staffCount: 1,
    priceItemId: (await priced('THERAPY')).id,
    usesHeat: false,
  })
  const sold = await create('/treatment/packages', {
    nameEn: `Package ${run}`,
    days: 7,
    sessions: 3,
    priceItemId: (await priced('PACKAGE')).id,
  })
  await settingOr(admin, 'limits.package_validity', '30')
  const time = (await settingOr(admin, 'ward.therapy_slot_times', '08:00')).split(',')[0]

  const reception = await login(receptionist)
  const known = patient('Janaka')
  const { id: patientId } = await create(
    '/patients/quick',
    {
      ...known,
      sexCode: 'MALE',
      ageYears: 40,
      language: 'EN',
      patientType: 'PAYING',
      privacyNotice: { signed: true, signedBy: 'PATIENT' },
    },
    reception,
  )
  await create('/opd/walk-ins', { patientId, doctorId }, reception)
  const { pid } = (await call('/patients/search', { token: reception, body: { q: known.mobile } }))
    .items[0]
  const offer = await call('/treatment/entitlements/lookup', { token: reception, body: { pid } })
  const entitlement = await create(
    '/treatment/entitlements',
    { visitId: offer.visits[0].visitId, packageId: sold.id, requestKey: run },
    reception,
  )

  const booker = await login(therapist)
  const plan = await create(
    '/treatment/plans',
    {
      pid,
      requestKey: run,
      plan: {
        startDate: today,
        entitlementId: entitlement.id,
        lines: [{ therapyId: therapy.id, fromDay: 1, toDay: 3, frequency: 'DAILY', time }],
      },
    },
    booker,
  )
  const session = await create(
    '/treatment/sessions',
    {
      pid,
      therapyId: therapy.id,
      planLineId: plan.versions[0].lines[0].id,
      roomId: room.id,
      therapistIds: [therapistId],
      date: today,
      time,
    },
    booker,
  )
  return { pid, id: session.id, today }
}

const hasSessions = () =>
  stored(`const get = db.transaction('records').objectStore('records').getAll()
    get.onsuccess = () => done(get.result.some((r) => r.id === 'therapySessions'))`)

test('SC3: a therapy session recorded without a connection uses the package once', async () => {
  const session = await bookSession(await login(ADMIN))
  await chrome?.kill()
  await newProfile()
  await open()
  await signIn(chrome, ADMIN.username, ADMIN.password)
  await setUpComputer(chrome, therapyComputer, 'Therapy')
  await chrome.wait('the app to be cached', `navigator.serviceWorker.ready.then(() => true)`)
  await chrome.kill()

  await open()
  await signIn(chrome, therapist.username, therapist.password)
  await until('the sessions to be kept here', hasSessions)
  const from = uploads.length
  await stopServer()
  await setOffline(chrome, true)
  await chrome.goTo('/my-sessions')
  await chrome.wait('the offline notice', `!!${byTest('offline')}`)
  const record = byTest(`record-${session.id}`)
  await click('the start button', record)
  await chrome.wait('the checks', `!!document.querySelector('[data-test^="check-"] input')`)
  const checks = await chrome.evaluate(
    `[...document.querySelectorAll('[data-test^="check-"] input')].map((i) => i.value)`,
  )
  for (const code of checks) {
    await click(`the check ${code}`, `document.querySelector('[data-test="check-${code}"] input')`)
  }
  await fill('systolic', '120')
  await fill('diastolic', '80')
  await click('the save button', byTest('record-save'))
  await chrome.wait('the start to be saved here', `!!${byTest('queued')} && !!${byTest('waiting')}`)
  await chrome.wait(
    'the start window to close',
    `!${byTest('record-dialog')} && ${record}?.innerText.trim().toUpperCase() === '${en.mySessions.end.toUpperCase()}'`,
  )
  await click('the end button', record)
  await chrome.wait('the outcomes', `!!${byTest('outcome-DONE')}`)
  await click('the save button', byTest('record-save'))
  await chrome.wait('nothing more to record', `!${record}`)
  assert.equal(uploads.length, from, 'nothing can have reached the server')

  loseNextUploadReply = true
  await startServer()
  await setOffline(chrome, false)
  await until('the record to be sent again', () => uploads.length >= from + 2)
  await sleep(1000) // time for a wrong further send to show
  const [lost, ...again] = uploads.slice(from)
  assert.deepEqual(
    lost.sent.changes.map((c) => c.type),
    ['treatment.session-start', 'treatment.session-end'],
  )
  assert.deepEqual(
    lost.answer.results.map((r) => [r.status, r.replayed]),
    [
      ['APPLIED', false],
      ['APPLIED', false],
    ],
  )
  assert.equal(again.length, 1, 'sent again once')
  assert.ok(again[0].answer.results.every((r) => r.replayed))

  const day = await call(`/treatment/sessions?date=${session.today}`, {
    token: await login(therapist),
  })
  const held = day.sessions.filter((s) => s.pid === session.pid)
  assert.deepEqual(
    held.map((s) => [s.id, s.status]),
    [[session.id, 'DONE']],
  )
  const packages = await call('/treatment/entitlements/search', {
    token: await login(receptionist),
    body: { pid: session.pid },
  })
  assert.deepEqual(
    packages.items.map((p) => p.sessionsUsed),
    [1],
    'the package paid once',
  )
})

const nurse = {
  username: `sc3.nurse.${run}@example.test`,
  password: randomBytes(18).toString('base64url'),
}
const wardComputer = `SB${run.toUpperCase()}`

/** A paying ward with one room, and so one bed, that the test's nurse is assigned to. */
async function addWard(admin, code, nurseId) {
  const create = (path, body) => call(path, { token: admin, body, expect: 201 })
  const ward = await create('/ipd/wards', {
    code,
    name: `Ward ${code}`,
    wardType: 'PAYING',
    active: true,
  })
  await create(`/ipd/wards/${ward.id}/rooms`, { roomNo: '1', airConditioned: false, active: true })
  await create(`/admin/users/${nurseId}/wards`, { wardCode: code })
  const held = (await call('/ipd/wards', { token: admin })).find((w) => w.id === ward.id)
  return held.rooms[0].beds[0].id
}

const hasBoard = () =>
  stored(`const get = db.transaction('records').objectStore('records').getAll()
    get.onsuccess = () => done(get.result.some((r) => r.id === 'bedBoard'))`)

/** Opens the bed's window, chooses the new state and saves. */
async function changeBed(bed, to, reason) {
  await click('the change button', byTest(`change-${bed}`))
  await click(`the choice ${to}`, `document.querySelector('[data-test="to-${to}"] input')`)
  if (reason) await fill('reason', reason)
  await click('the save button', byTest('bed-save'))
  await chrome.wait('the window to close', `!${byTest('bed-dialog')}`)
  await chrome.wait(
    `the bed to be ${to}`,
    `${byTest(`bed-${bed}`)}.innerText.includes('${en.beds.state[to]}')`,
  )
}

test("SC3: a ward's main computer changes its own beds without a connection, once", async () => {
  const admin = await login(ADMIN)
  const roles = await call('/admin/users/roles', { token: admin })
  const { user, link } = await call('/admin/users', {
    token: admin,
    body: {
      name: `SC3 Nurse ${run}`,
      email: nurse.username,
      roleIds: [roles.find((r) => r.code === 'NURSE').id],
    },
    expect: 201,
  })
  await call('/auth/password-reset', {
    body: { token: link.token, newPassword: nurse.password },
    expect: 204,
  })
  const ward = `SC3A_${run.toUpperCase()}`
  const own = await addWard(admin, ward, user.id)
  const other = await addWard(admin, `SC3B_${run.toUpperCase()}`, user.id)

  await chrome?.kill()
  await newProfile()
  await open()
  await signIn(chrome, ADMIN.username, ADMIN.password)
  await setUpComputer(chrome, wardComputer, ward, true)
  await chrome.wait('the app to be cached', `navigator.serviceWorker.ready.then(() => true)`)
  await chrome.kill()

  await open()
  await signIn(chrome, nurse.username, nurse.password)
  await until('the board to be kept here', hasBoard)
  const from = uploads.length
  await stopServer()
  await setOffline(chrome, true)
  await chrome.goTo('/beds')
  await chrome.wait('the offline notice', `!!${byTest('offline')} && !!${byTest(`bed-${other}`)}`)
  assert.equal(
    await chrome.evaluate(`!!${byTest(`change-${other}`)}`),
    false,
    'the other ward has its own main computer',
  )
  await changeBed(own, 'RESERVED', 'SC3')
  await changeBed(own, 'FREE')
  await changeBed(own, 'BLOCKED', `Broken ${run}`)
  assert.equal(uploads.length, from, 'nothing can have reached the server')

  loseNextUploadReply = true
  await startServer()
  await setOffline(chrome, false)
  await until('the changes to be sent again', () => uploads.length >= from + 2)
  await sleep(1000) // time for a wrong further send to show
  const [lost, ...again] = uploads.slice(from)
  assert.deepEqual(
    lost.sent.changes.map((c) => [c.type, c.payload.to]),
    [
      ['ipd.bed-state', 'RESERVED'],
      ['ipd.bed-state', 'FREE'],
      ['ipd.bed-state', 'BLOCKED'],
    ],
  )
  assert.deepEqual(
    lost.answer.results.map((r) => [r.status, r.replayed]),
    Array(3).fill(['APPLIED', false]),
  )
  assert.equal(again.length, 1, 'sent again once')
  assert.ok(again[0].answer.results.every((r) => r.replayed))

  const board = await call('/ipd/bed-board', { token: await login(nurse) })
  assert.deepEqual(
    board.wards
      .flatMap((w) => w.beds.map((b) => [b.id, b.state, b.reason]))
      .sort((a, b) => a[0] - b[0]),
    [
      [own, 'BLOCKED', `Broken ${run}`],
      [other, 'FREE', null],
    ],
  )
})

/** Entries left behind on a second computer, by someone who does not come back for a day. */
const STUCK = [patient('Gayan'), patient('Hiruni'), patient('Isuru')]
const stuckComputer = `SR${run.toUpperCase()}`
/** Past `offline.admin_alert`, seeded as 24 hours. */
const HOURS_LATER = 25

/** A row of the app's own store, read as it lies on disk. */
const stored = (read) =>
  chrome.evaluate(`new Promise((resolve, reject) => {
    const open = indexedDB.open('ahms-offline')
    open.onerror = () => reject(open.error)
    open.onsuccess = () => {
      const db = open.result
      const done = (value) => { db.close(); resolve(value) }
      ${read}
    }
  })`)

const deviceHasKey = () =>
  stored(`const get = db.transaction('device').objectStore('device').get('this')
    get.onsuccess = () => done(!!get.result?.recoveryKey)`)

const outbox = () =>
  stored(`const get = db.transaction('outbox').objectStore('outbox').getAll()
    get.onsuccess = () => done(get.result.map((r) => ({
      status: r.status, copy: !!r.copy, held: !!r.held, takeIn: !!r.takeIn,
    })))`)

/** The server's answers to what was uploaded from the second computer since `from`. */
const answersSince = (from) =>
  uploads
    .slice(from)
    .filter((u) => u.sent.deviceId === stuckComputer)
    .flatMap((u) => u.answer.results ?? [])
    .map((r) => [r.seq, r.status, r.replayed])
    .sort((a, b) => a[0] - b[0])

/** What makes the app upload again: the browser says the connection is back. */
const uploadAgain = () => chrome.evaluate(`window.dispatchEvent(new Event('online')), true`)

async function heldRows(token) {
  const { items } = await call('/sync/held?page=0&size=100', { token })
  return items.filter((row) => row.deviceId === stuckComputer).sort((a, b) => a.seq - b.seq)
}

test('SC3: entries their author left behind are reviewed or uploaded, once each', async () => {
  await chrome?.kill() // none when this test is run alone
  await newProfile()
  await open()
  await signIn(chrome, ADMIN.username, ADMIN.password)
  await setUpComputer(chrome, stuckComputer, 'Reception')
  await chrome.wait('the app to be cached', `navigator.serviceWorker.ready.then(() => true)`)
  await chrome.kill()

  await open()
  await signIn(chrome, receptionist.username, receptionist.password)
  await chrome.goTo('/dev/offline-sample')
  await chrome.wait('the sample screen', `!!document.querySelector('input[name="firstName"]')`)
  await until('the key for copies (is OFFLINE_RECOVERY_KEY set on the backend?)', deviceHasKey)
  await stopServer()
  for (const [index, { firstName, mobile }] of STUCK.entries()) {
    await saveEntry(chrome, firstName, index + 1, mobile)
  }
  const waiting = { status: 'PENDING', copy: true, held: false, takeIn: false }
  assert.deepEqual(await outbox(), [waiting, waiting, waiting])
  await chrome.kill()

  // A day later, for this browser only, someone else signs in.
  let from = uploads.length
  await startServer()
  await open()
  await chrome.wait('the app', `!!document.querySelector('#app')?.__vue_app__`)
  await chrome.evaluate(`(() => {
    const now = Date.now.bind(Date)
    Date.now = () => now() + ${HOURS_LATER * 3_600_000}
    return true
  })()`)
  await signIn(chrome, colleague.username, colleague.password)
  await until('the copies to be sent', () => answersSince(from).length >= STUCK.length)
  await sleep(1000) // time for a wrong further send to show
  assert.deepEqual(
    answersSince(from),
    STUCK.map((_, i) => [i + 1, 'HELD', false]),
  )
  const sent = uploads.slice(from).flatMap((u) => u.sent.changes)
  for (const change of sent) {
    assert.deepEqual(
      Object.keys(change).sort(),
      ['enteredBy', 'idempotencyKey', 'sealed', 'seq'],
      'nothing readable of another user is sent',
    )
  }

  from = uploads.length
  await uploadAgain()
  await until('the copies to be offered again', () => answersSince(from).length >= STUCK.length)
  assert.deepEqual(
    answersSince(from),
    STUCK.map((_, i) => [i + 1, 'HELD', true]),
  )
  assert.deepEqual(
    uploads.slice(from).flatMap((u) => u.sent.changes),
    sent,
    'the same copies',
  )

  const admin = await login(ADMIN)
  const rows = await heldRows(admin)
  assert.deepEqual(
    rows.map((row) => row.seq),
    [1, 2, 3],
    'one row for each entry',
  )
  // The administrator approves two of them. The server has opened what the browser sealed.
  for (const row of rows.slice(0, 2)) {
    const detail = await call(`/sync/held/${row.id}`, { token: admin })
    assert.equal(detail.cannotOpen, false)
    assert.equal(detail.payload.registration.firstName, STUCK[row.seq - 1].firstName)
    const decision = await call(`/sync/held/${row.id}/approve`, { token: admin, method: 'POST' })
    assert.deepEqual([decision.status, decision.code], ['APPROVED', null])
  }

  from = uploads.length
  await uploadAgain()
  await until('the decisions to be learned', () => answersSince(from).length >= STUCK.length)
  assert.deepEqual(answersSince(from), [
    [1, 'APPLIED', true],
    [2, 'APPLIED', true],
    [3, 'HELD', true],
  ])
  const approved = { status: 'UPLOADED', copy: false, held: false, takeIn: true }
  await until(
    'the approvals to be noted',
    async () =>
      JSON.stringify(await outbox()) ===
      JSON.stringify([approved, approved, { ...waiting, held: true }]),
  )
  await chrome.kill()

  // The author is back, while the third entry still waits for the administrator.
  from = uploads.length
  await open()
  await signIn(chrome, receptionist.username, receptionist.password)
  await chrome.goTo('/dev/offline-sample')
  await allUploaded(chrome, STUCK.length)
  await sleep(1000) // time for a wrong further send to show
  assert.deepEqual(answersSince(from), [
    [1, 'APPLIED', true],
    [2, 'APPLIED', true],
    [3, 'APPLIED', false],
  ])
  const done = { status: 'UPLOADED', copy: false, held: false, takeIn: false }
  assert.deepEqual(await outbox(), [done, done, done])
  await checkServer(STUCK)
  assert.deepEqual(await heldRows(admin), [], 'nothing is left to approve')
  const clashes = await call('/sync/conflicts?status=OPEN', { token: admin })
  assert.equal(clashes.totalItems, 0)

  // Reload and sign in once more: nothing is sent or created again.
  const sends = uploads.length
  await chrome.kill()
  await open()
  await signIn(chrome, receptionist.username, receptionist.password)
  await chrome.goTo('/dev/offline-sample')
  await allUploaded(chrome, STUCK.length)
  await sleep(2000)
  assert.equal(uploads.length, sends)
  await checkServer(STUCK)
})
