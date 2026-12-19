'use strict';
const test = require('node:test');
const assert = require('node:assert');
const { detectTools } = require('../lib/tools');

test('detectTools reports missing tools as false', () => {
  const exec = (cmd) => {
    if (cmd.startsWith('java')) throw new Error('not found');
    return Buffer.from('ok');
  };
  const t = detectTools((cmd) => (cmd.startsWith('wsl') ? Buffer.from('U\0b\0u\0n\0t\0u\0\r\0\n\0') : exec(cmd)));
  assert.deepStrictEqual(t, { gitOk: true, ghOk: true, java: false, docker: true, wsl: true });
});

test('detectTools: wsl with no distributions or all failing', () => {
  assert.strictEqual(detectTools((cmd) => (cmd.startsWith('wsl') ? Buffer.from('\0\r\0\n\0 ') : Buffer.from('x'))).wsl, false);
  assert.deepStrictEqual(detectTools(() => { throw new Error('x'); }),
    { gitOk: false, ghOk: false, java: false, docker: false, wsl: false });
});
