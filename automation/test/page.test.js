'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');

const page = fs.readFileSync(path.join(__dirname, '..', 'public', 'index.html'), 'utf8');

test('dashboard page never uses innerHTML', () => {
  assert.ok(!/innerHTML|outerHTML|insertAdjacentHTML|document\.write/.test(page));
});

test('dashboard page references no external URLs', () => {
  assert.ok(!/https?:\/\//.test(page));
  assert.ok(!/<(link|img|iframe)\b/i.test(page));
  assert.ok(!/<script[^>]*\ssrc=/i.test(page));
});
