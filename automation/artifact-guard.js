'use strict';
// PreToolUse hook for runner runs (AHMS-231). A run may READ the requirement
// artifacts listed in requirement-artifacts.json and nothing else: no publish,
// edit, delete, comment or data call. The Artifact tool treats a missing
// `action` as publish, so this is an allowlist, never a denylist.
// Exit 0 lets the call through; exit 2 blocks it and shows stderr to Claude.
// Any error blocks: a guard that crashes must not let a write through.
const fs = require('node:fs');
const path = require('node:path');

const ARTIFACT_TOOLS = ['Artifact', 'ArtifactComments', 'ArtifactData', 'ArtifactCheck'];
const READ_ACTION = 'read';
const ARTIFACT_HOST = 'claude.ai';
const ARTIFACT_PATH_RE = /^\/artifact\/([A-Za-z0-9_-]+)\/?$/;
// Inputs a read may carry. Anything else (edits, file_path, files, out_dir, title...) is a write or a download.
const READ_KEYS = new Set(['action', 'url', 'path', 'paths', 'page', 'limit', 'page_token', 'after', 'prompt']);
const URLS_FILE = path.join(__dirname, 'requirement-artifacts.json');
const BLOCK_EXIT = 2;

function artifactId(url) {
  if (typeof url !== 'string') return null;
  let u;
  try { u = new URL(url); } catch { return null; }
  // host (not hostname) so a port fails too; no user name or password in the link
  if (u.protocol !== 'https:' || u.host !== ARTIFACT_HOST || u.username || u.password) return null;
  const m = ARTIFACT_PATH_RE.exec(u.pathname);
  return m ? m[1] : null;
}

function decide(event, allowedUrls) {
  const block = (reason) => ({ allow: false, reason: `Artifact tools are read-only for runner runs: ${reason}` });
  if (!event || typeof event !== 'object' || typeof event.tool_name !== 'string') return block('unreadable hook input');
  if (!ARTIFACT_TOOLS.includes(event.tool_name)) return { allow: true };
  if (event.tool_name !== 'Artifact') return block(`${event.tool_name} is not allowed`);
  const input = event.tool_input;
  if (!input || typeof input !== 'object' || Array.isArray(input)) return block('unreadable tool input');
  if (input.action !== READ_ACTION) return block(`only action "read" is allowed (got ${JSON.stringify(input.action)})`);
  const extra = Object.keys(input).filter((k) => !READ_KEYS.has(k));
  if (extra.length) return block(`a read may not carry ${extra.join(', ')}`);
  const id = artifactId(input.url);
  const allowedIds = new Set(allowedUrls.map(artifactId).filter(Boolean));
  if (!id || !allowedIds.has(id)) return block('only the requirement artifacts listed in automation/requirement-artifacts.json may be read');
  return { allow: true };
}

// Settings JSON for `claude --settings`: run this guard before every artifact tool call.
function hookSettings(guardPath, nodePath) {
  return JSON.stringify({
    hooks: {
      PreToolUse: [{
        matcher: ARTIFACT_TOOLS.join('|'),
        hooks: [{ type: 'command', command: `"${nodePath}" "${guardPath}"` }],
      }],
    },
  });
}

function main() {
  let result;
  try {
    const urls = JSON.parse(fs.readFileSync(URLS_FILE, 'utf8'));
    if (!Array.isArray(urls)) throw new Error('requirement-artifacts.json must be a JSON list');
    result = decide(JSON.parse(fs.readFileSync(0, 'utf8')), urls);
  } catch (err) {
    result = { allow: false, reason: `Artifact guard error, call blocked: ${err.message}` };
  }
  if (!result.allow) process.stderr.write(`${result.reason}\n`);
  process.exit(result.allow ? 0 : BLOCK_EXIT);
}

if (require.main === module) main();

module.exports = { decide, artifactId, hookSettings };
