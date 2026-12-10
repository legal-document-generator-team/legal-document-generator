import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

async function load(path) {
  const source = await readFile(new URL('../entry/src/main/ets/common/' + path, import.meta.url), 'utf8');
  const javascript = stripTypeScriptTypes(source, { mode: 'strip' });
  return import('data:text/javascript;base64,' + Buffer.from(javascript).toString('base64'));
}

const display = await load('main/D01Display.ets');
const session = await load('storage/StoredSession.ets');
const policy = await load('network/RequestPolicy.ets');

test('older unnamed documents are identified by the Chinese document type and creation date', () => {
  const label = display.documentName(null, '2026-12-03T07:00:00Z', 'D01');
  assert.match(label, /^民间借贷纠纷民事起诉状 · 2026年12月/);
  assert.equal(display.documentName('  借款材料  ', '2026-12-03T07:00:00Z'), '借款材料');
  assert.equal(display.documentName(undefined, 'bad date', 'D01'), '民间借贷纠纷民事起诉状');
  assert.equal(display.documentName(undefined, 'bad date'), '文书');
  assert.equal(display.documentTypeLabel('D99'), '文书');
});

test('unknown states, element codes and error codes never appear as raw UI text', () => {
  assert.equal(display.documentState('PENDING_REVIEW'), '待审核');
  assert.equal(display.documentState('SECRET_STATE'), '状态待更新');
  assert.equal(display.elementLabel('unknown_key'), '补充信息');
  assert.equal(display.elementLabel('defendant'), '被告信息');
  assert.equal(display.errorLabel(403, 'NOT_FOR_USER', '操作失败'), '当前账号没有执行此操作的权限。');
});

test('only the originating HTTPS service can restore a session and raw legacy tokens are ignored', () => {
  const token = 't'.repeat(43);
  const value = session.encodeStoredSession('https://formal.example', token);
  assert.equal(session.restoreStoredToken(value, 'https://formal.example'), token);
  assert.equal(session.restoreStoredToken(value, 'https://another.example'), '');
  assert.equal(session.restoreStoredToken(value, 'https://formal.example:8443'), '');
  assert.equal(session.restoreStoredToken(token, 'https://formal.example'), '');
  assert.equal(session.restoreStoredToken('null', 'https://formal.example'), '');
  assert.equal(policy.normalizeSecureOrigin('HTTPS://Formal.Example:443/'), 'https://formal.example');
  assert.equal(policy.normalizeSecureOrigin('http://formal.example'), '');
  assert.equal(policy.normalizeSecureOrigin('https://formal.example/api'), '');
});
