'use strict';
const { execSync } = require('node:child_process');

const OPTIONS = { stdio: 'pipe', timeout: 10000, windowsHide: true };

function succeeds(exec, cmd) {
  try {
    exec(cmd, OPTIONS);
    return true;
  } catch {
    return false;
  }
}

function wslHasDistro(exec) {
  try {
    // wsl prints UTF-16, so strip NUL bytes before checking for any text.
    const out = String(exec('wsl -l -q', OPTIONS) || '').replace(/\0/g, '').replace(/\s/g, '');
    return out.length > 0;
  } catch {
    return false;
  }
}

function detectTools(exec = execSync) {
  return {
    gitOk: succeeds(exec, 'git --version'),
    ghOk: succeeds(exec, 'gh auth status'),
    java: succeeds(exec, 'java -version'),
    docker: succeeds(exec, 'docker version'),
    wsl: wslHasDistro(exec),
  };
}

module.exports = { detectTools };
