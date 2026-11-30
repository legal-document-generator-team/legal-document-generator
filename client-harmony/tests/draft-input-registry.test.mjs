import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const source = await readFile(
  new URL('../entry/src/main/ets/common/main/DraftInputRegistry.ets', import.meta.url), 'utf8');
const javascript = stripTypeScriptTypes(source, { mode: 'strip' });
const moduleUrl = `data:text/javascript;base64,${Buffer.from(javascript).toString('base64')}`;
const { DraftInputRegistry } = await import(moduleUrl);

test('unsaved input is kept per account and version', () => {
  const registry = new DraftInputRegistry();
  registry.remember('account-a', 'ver-1', '未保存的输入');
  assert.equal(registry.recall('account-a', 'ver-1'), '未保存的输入');
});

test('different versions do not share unsaved input', () => {
  const registry = new DraftInputRegistry();
  registry.remember('account-a', 'ver-1', '版本一输入');
  assert.equal(registry.recall('account-a', 'ver-2'), undefined);
});

test('different accounts never see each other input', () => {
  const registry = new DraftInputRegistry();
  registry.remember('account-a', 'ver-1', 'A 的输入');
  assert.equal(registry.recall('account-b', 'ver-1'), undefined);
});

test('empty text is remembered as a deliberate clearing', () => {
  const registry = new DraftInputRegistry();
  registry.remember('account-a', 'ver-1', '');
  assert.equal(registry.recall('account-a', 'ver-1'), '');
});

test('a successful save forgets the entry', () => {
  const registry = new DraftInputRegistry();
  registry.remember('account-a', 'ver-1', '输入');
  registry.forget('account-a', 'ver-1');
  assert.equal(registry.recall('account-a', 'ver-1'), undefined);
  assert.equal(registry.size(), 0);
});

test('logging out one account drops only that account input', () => {
  const registry = new DraftInputRegistry();
  registry.remember('account-a', 'ver-1', 'A');
  registry.remember('account-b', 'ver-1', 'B');
  registry.clearAccount('account-a');
  assert.equal(registry.recall('account-a', 'ver-1'), undefined);
  assert.equal(registry.recall('account-b', 'ver-1'), 'B');
});

test('account ids that contain separators cannot collide', () => {
  const registry = new DraftInputRegistry();
  registry.remember('a\u0000b', 'ver-1', 'x');
  assert.equal(registry.recall('a', 'b\u0000ver-1'), undefined);
});
