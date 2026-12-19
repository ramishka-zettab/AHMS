'use strict';
// Stand-in for `claude -p` used by tests. Behaviour chosen by FAKE_MODE.
const path = require('node:path');
const { writeJson } = require('../lib/state');

const mode = process.env.FAKE_MODE || 'merged';
const stateDir = process.env.RUNNER_SLOT_DIR || process.env.RUNNER_STATE_DIR || path.join(process.cwd(), 'state');
const issue = process.env.FAKE_ISSUE || 'AHMS-1';
const lastResult = path.join(stateDir, 'last-result.json');
const progress = path.join(stateDir, 'progress.json');

if (mode === 'merged' || mode === 'needs-human') {
  writeJson(lastResult, { issue, outcome: mode });
} else if (mode === 'no-issue') {
  writeJson(lastResult, { issue: null, outcome: 'no-issue' });
} else if (mode === 'crash') {
  writeJson(progress, { issue, step: 1 });
  process.exit(1);
} else if (mode === 'hang') {
  writeJson(progress, { issue, step: 1 });
  setInterval(() => {}, 1000);
} else if (mode === 'usage-limit') {
  console.log('Claude usage limit reached. Your limit resets at 03:00');
  process.exit(2);
} else {
  console.error('unknown FAKE_MODE ' + mode);
  process.exit(3);
}
