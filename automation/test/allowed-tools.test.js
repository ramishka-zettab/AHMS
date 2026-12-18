'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');

const read = (name) => JSON.parse(fs.readFileSync(path.join(__dirname, '..', name), 'utf8'));
const allowed = read('allowed-tools.json');
const denied = read('disallowed-tools.json');

test('allowed tools: list of unique plain strings', () => {
  assert.ok(Array.isArray(allowed));
  assert.ok(allowed.every((t) => typeof t === 'string' && t.length > 0));
  assert.strictEqual(new Set(allowed).size, allowed.length);
});

test('allowed tools: backend runs may use the Maven wrapper and docker compose (AHMS-226)', () => {
  for (const t of ['Bash(./mvnw:*)', 'Bash(mvnw:*)', 'Bash(mvnw.cmd:*)', 'Bash(docker compose:*)']) {
    assert.ok(allowed.includes(t), `missing ${t}`);
  }
});

test('allowed tools: least privilege, no general docker, java, npx or shell', () => {
  for (const t of ['Bash(docker:*)', 'Bash(docker *)', 'Bash(java:*)', 'Bash(npx:*)', 'Bash(bash:*)', 'Bash(sh:*)', 'Bash(*)', 'Bash']) {
    assert.ok(!allowed.includes(t), `must not allow ${t}`);
  }
});

test('the deny list does not block what the allow list adds', () => {
  const prefix = (p) => p.replace(/^Bash\(/, '').replace(/:\*\)$/, '');
  for (const a of allowed.filter((t) => /^Bash\(.*:\*\)$/.test(t))) {
    for (const d of denied.filter((t) => /^Bash\(.*:\*\)$/.test(t))) {
      assert.ok(!prefix(a).startsWith(prefix(d)), `${d} would block ${a}`);
    }
  }
});
