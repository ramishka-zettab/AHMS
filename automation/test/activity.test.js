'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { summarize, readActivity } = require('../lib/activity');

const line = (o) => JSON.stringify(o);
const assistant = (...content) => ({ type: 'assistant', message: { content } });

test('summarize: assistant text becomes a "say" item, trimmed', () => {
  const long = 'x'.repeat(500);
  const items = summarize(assistant({ type: 'text', text: long }));
  assert.strictEqual(items.length, 1);
  assert.strictEqual(items[0].kind, 'say');
  assert.ok(items[0].text.length <= 241);
});

test('summarize: tool calls show the tool and its description or target', () => {
  const bash = summarize(assistant({ type: 'tool_use', name: 'Bash', input: { command: 'git status', description: 'Show git state' } }));
  assert.deepStrictEqual(bash, [{ kind: 'tool', text: 'Bash: Show git state' }]);
  const read = summarize(assistant({ type: 'tool_use', name: 'Read', input: { file_path: 'C:/a/b/CLAUDE.md' } }));
  assert.deepStrictEqual(read, [{ kind: 'tool', text: 'Read: CLAUDE.md' }]);
  const jira = summarize(assistant({ type: 'tool_use', name: 'mcp__claude_ai_Atlassian__getJiraIssue', input: { issueIdOrKey: 'AHMS-66' } }));
  assert.strictEqual(jira[0].text, 'Jira getJiraIssue: AHMS-66');
  const agent = summarize(assistant({ type: 'tool_use', name: 'Agent', input: { description: 'Review the PR' } }));
  assert.strictEqual(agent[0].text, 'Sub-agent: Review the PR');
});

test('summarize: permission denials and errors are flagged, noise is dropped', () => {
  const denied = summarize({ type: 'system', subtype: 'permission_denied', tool_name: 'Bash', message: 'cd was blocked' });
  assert.deepStrictEqual(denied, [{ kind: 'denied', text: 'Bash denied: cd was blocked' }]);
  assert.deepStrictEqual(summarize({ type: 'system', subtype: 'thinking_tokens' }), []);
  assert.deepStrictEqual(summarize({ type: 'rate_limit_event' }), []);
  assert.deepStrictEqual(summarize({ type: 'user', message: { content: [{ type: 'tool_result', content: 'ok' }] } }), []);
  const err = summarize({ type: 'user', message: { content: [{ type: 'tool_result', is_error: true, content: 'boom happened' }] } });
  assert.deepStrictEqual(err, [{ kind: 'error', text: 'Tool error: boom happened' }]);
});

test('summarize: final result is shown', () => {
  const r = summarize({ type: 'result', result: 'All done.' });
  assert.deepStrictEqual(r, [{ kind: 'result', text: 'Finished: All done.' }]);
});

test('readActivity: newest log, last N items, tolerates half lines and a missing folder', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'act-'));
  assert.deepStrictEqual(readActivity(path.join(dir, 'nope'), 10), []);
  const rows = [];
  for (let i = 0; i < 30; i++) rows.push(line(assistant({ type: 'text', text: 'step ' + i })));
  rows.push('{"type":"assistant","message":{"cont'); // half-written last line
  fs.writeFileSync(path.join(dir, 'a.log'), rows.join('\n'));
  const items = readActivity(dir, 10);
  assert.strictEqual(items.length, 10);
  assert.strictEqual(items[9].text, 'step 29');
  assert.strictEqual(items[0].text, 'step 20');
});

test('readActivity: slot filter uses only -s<slot>.log; unsuffixed logs count as slot 1', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'act-slot-'));
  const say = (t) => line(assistant({ type: 'text', text: t }));
  fs.writeFileSync(path.join(dir, '2026-01-01T00-00-00.log'), say('old unsuffixed'));
  fs.writeFileSync(path.join(dir, '2026-01-02T00-00-00-s2.log'), say('two'));
  fs.writeFileSync(path.join(dir, '2026-01-03T00-00-00-s1.log'), say('one'));
  assert.strictEqual(readActivity(dir, 10, 2)[0].text, 'two');
  assert.strictEqual(readActivity(dir, 10, 1)[0].text, 'one');
  assert.deepStrictEqual(readActivity(dir, 10, 3), []);
  fs.rmSync(path.join(dir, '2026-01-03T00-00-00-s1.log'));
  assert.strictEqual(readActivity(dir, 10, 1)[0].text, 'old unsuffixed');
});
