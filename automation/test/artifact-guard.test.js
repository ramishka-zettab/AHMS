'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
const { decide, artifactId } = require('../artifact-guard');

const URLS = JSON.parse(fs.readFileSync(path.join(__dirname, '..', 'requirement-artifacts.json'), 'utf8'));
const OK_URL = URLS[0];
const call = (toolInput, toolName = 'Artifact') => decide({ tool_name: toolName, tool_input: toolInput }, URLS);

test('requirement-artifacts.json lists the four artifacts from CLAUDE.md (AHMS-232 adds prototype v10)', () => {
  assert.deepEqual(URLS.map(artifactId).sort(),
    ['47qhrAZr3YZWpood5CkrGo', '4A6p9Duxvqy1Dt7ziNwZcW', '6ypZLDBe61CLH5EXvzRMtK', 'YPZBfttSZk3n9XJTnaTeBn'].sort());
});

test('CLAUDE.md links every artifact the guard lets a run read, so the docs and the list cannot drift (AHMS-232)', () => {
  const claudeMd = fs.readFileSync(path.join(__dirname, '..', '..', 'CLAUDE.md'), 'utf8');
  for (const url of URLS) assert.ok(claudeMd.includes(url), `CLAUDE.md does not link ${url}`);
});

test('a read of each listed artifact is allowed', () => {
  for (const url of URLS) assert.equal(call({ action: 'read', url }).allow, true, url);
});

test('a read may ask for files, pages and paging of a listed artifact', () => {
  assert.equal(call({ action: 'read', url: OK_URL, path: 'app.js' }).allow, true);
  assert.equal(call({ action: 'read', url: OK_URL, paths: ['a.js', 'b.js'] }).allow, true);
  assert.equal(call({ action: 'read', url: OK_URL, page: true, limit: 50, page_token: 'x', after: 'y' }).allow, true);
});

test('a read may carry a prompt (the tool summarises the page; nothing is written)', () => {
  assert.equal(call({ action: 'read', url: OK_URL, prompt: 'List the screens' }).allow, true);
});

test('the same artifact by slug-style link with a trailing slash or query is still allowed', () => {
  assert.equal(call({ action: 'read', url: `${OK_URL}/` }).allow, true);
  assert.equal(call({ action: 'read', url: `${OK_URL}?v=2` }).allow, true);
});

test('publish, delete and every other action are blocked', () => {
  for (const action of ['publish', 'list', 'delete', 'open', 'pin', 'unpin', 'quickstart']) {
    assert.equal(call({ action, url: OK_URL }).allow, false, action);
  }
});

test('an omitted action is blocked, because the tool treats it as publish', () => {
  assert.equal(call({ url: OK_URL, file_path: 'x.html' }).allow, false);
  assert.equal(call({ url: OK_URL }).allow, false);
});

test('a read that carries edit or upload fields is blocked', () => {
  for (const extra of [{ edits: [{ old_str: 'a', new_str: 'b' }] }, { file_path: 'x.html' }, { files: [] }, { out_dir: 'C:/x' }, { title: 't' }]) {
    assert.equal(call({ action: 'read', url: OK_URL, ...extra }).allow, false, JSON.stringify(extra));
  }
});

test('a read of an unlisted or look-alike artifact is blocked', () => {
  assert.equal(call({ action: 'read', url: 'https://claude.ai/artifact/SomethingElse123' }).allow, false);
  assert.equal(call({ action: 'read', url: `https://evil.example/artifact/${artifactId(OK_URL)}` }).allow, false);
  assert.equal(call({ action: 'read', url: `${OK_URL}x` }).allow, false);
  const id = artifactId(OK_URL);
  for (const u of [`https://claude.ai:8443/artifact/${id}`, `https://u:p@claude.ai/artifact/${id}`, `https://x@claude.ai/artifact/${id}`, `http://claude.ai/artifact/${id}`]) {
    assert.equal(call({ action: 'read', url: u }).allow, false, u);
  }
  assert.equal(call({ action: 'read' }).allow, false);
});

test('ArtifactComments and ArtifactData are always blocked', () => {
  assert.equal(call({ action: 'read', url: OK_URL }, 'ArtifactComments').allow, false);
  assert.equal(call({ action: 'get', url: OK_URL }, 'ArtifactData').allow, false);
});

test('malformed input is blocked, not allowed', () => {
  assert.equal(decide(null, URLS).allow, false);
  assert.equal(decide({ tool_name: 'Artifact' }, URLS).allow, false);
  assert.equal(decide({ tool_name: 'Artifact', tool_input: 'read' }, URLS).allow, false);
});

test('tools that are not artifact tools are left alone', () => {
  assert.equal(decide({ tool_name: 'Read', tool_input: { file_path: 'x' } }, URLS).allow, true);
});

test('hookSettings runs this guard before every artifact tool call, with a quoted absolute path', () => {
  const { hookSettings } = require('../artifact-guard');
  const s = JSON.parse(hookSettings('C:/a b/automation/artifact-guard.js', 'C:/node/node.exe'));
  const entry = s.hooks.PreToolUse[0];
  for (const name of ['Artifact', 'ArtifactComments', 'ArtifactData']) {
    assert.ok(new RegExp(`^(?:${entry.matcher})$`).test(name), name);
  }
  assert.ok(!new RegExp(`^(?:${entry.matcher})$`).test('Read'));
  assert.equal(entry.hooks[0].type, 'command');
  assert.equal(entry.hooks[0].command, '"C:/node/node.exe" "C:/a b/automation/artifact-guard.js"');
});

function runScript(stdin) {
  return spawnSync(process.execPath, [path.join(__dirname, '..', 'artifact-guard.js')], { input: stdin, encoding: 'utf8' });
}

test('script: exit 0 for an allowed read, exit 2 with a reason for a blocked call', () => {
  const ok = runScript(JSON.stringify({ tool_name: 'Artifact', tool_input: { action: 'read', url: OK_URL } }));
  assert.equal(ok.status, 0);
  const bad = runScript(JSON.stringify({ tool_name: 'Artifact', tool_input: { action: 'publish', url: OK_URL } }));
  assert.equal(bad.status, 2);
  assert.match(bad.stderr, /read-only/);
});

test('script: unparseable input blocks (exit 2) instead of letting the call through', () => {
  assert.equal(runScript('{not json').status, 2);
  assert.equal(runScript('').status, 2);
});
