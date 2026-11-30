import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const source = await readFile(
  new URL('../entry/src/main/ets/common/main/MainFlowViewState.ets', import.meta.url), 'utf8');
const javascript = stripTypeScriptTypes(source, { mode: 'strip' });
const moduleUrl = `data:text/javascript;base64,${Buffer.from(javascript).toString('base64')}`;
const { describeFlow } = await import(moduleUrl);

function snapshot(overrides = {}) {
  return {
    session: 'authenticated',
    draft: 'saved',
    validation: 'valid',
    generation: 'idle',
    ...overrides
  };
}

test('an anonymous session asks the user to sign in and blocks the flow', () => {
  const view = describeFlow(snapshot({ session: 'anonymous' }));
  assert.match(view.statusText, /登录/);
  assert.equal(view.tone, 'warning');
  assert.equal(view.canConfirm, false);
  assert.equal(view.canGenerate, false);
});

test('restoring a session shows progress and blocks the flow', () => {
  const view = describeFlow(snapshot({ session: 'restoring' }));
  assert.match(view.statusText, /恢复/);
  assert.equal(view.tone, 'warning');
  assert.equal(view.canConfirm, false);
});

test('a dirty draft warns about unsaved edits and blocks confirmation', () => {
  const view = describeFlow(snapshot({ draft: 'dirty' }));
  assert.match(view.statusText, /未保存/);
  assert.equal(view.tone, 'warning');
  assert.equal(view.canConfirm, false);
});

test('a saving draft shows progress and blocks confirmation', () => {
  const view = describeFlow(snapshot({ draft: 'saving' }));
  assert.match(view.statusText, /保存中/);
  assert.equal(view.canConfirm, false);
});

test('a save conflict is an error and tells the user to merge', () => {
  const view = describeFlow(snapshot({ draft: 'conflict' }));
  assert.match(view.statusText, /冲突/);
  assert.equal(view.tone, 'error');
  assert.equal(view.canConfirm, false);
});

test('a save failure is an error and keeps confirmation blocked', () => {
  const view = describeFlow(snapshot({ draft: 'error' }));
  assert.match(view.statusText, /失败/);
  assert.equal(view.tone, 'error');
  assert.equal(view.canConfirm, false);
});

test('missing fields or conflicts block confirmation with an error tone', () => {
  const view = describeFlow(snapshot({ validation: 'invalid' }));
  assert.match(view.statusText, /缺项|冲突/);
  assert.equal(view.tone, 'error');
  assert.equal(view.canConfirm, false);
});

test('an unchecked draft asks the user to validate before confirming', () => {
  const view = describeFlow(snapshot({ validation: 'unchecked' }));
  assert.match(view.statusText, /校验/);
  assert.equal(view.canConfirm, false);
});

test('a saved validated draft allows confirmation', () => {
  const view = describeFlow(snapshot());
  assert.equal(view.tone, 'normal');
  assert.equal(view.canConfirm, true);
  assert.equal(view.canGenerate, true);
  assert.equal(view.canRetry, false);
});

test('a queued or running generation shows progress and disables actions', () => {
  const queued = describeFlow(snapshot({ generation: 'queued' }));
  assert.match(queued.statusText, /生成/);
  assert.equal(queued.canGenerate, false);
  assert.equal(queued.canConfirm, false);
});

test('a failed generation can be retried and keeps the confirmation usable', () => {
  const view = describeFlow(snapshot({ generation: 'failed' }));
  assert.match(view.statusText, /失败/);
  assert.equal(view.tone, 'error');
  assert.equal(view.canRetry, true);
  assert.equal(view.canGenerate, false);
});

test('a timed out generation can be retried', () => {
  const view = describeFlow(snapshot({ generation: 'timed_out' }));
  assert.match(view.statusText, /超时/);
  assert.equal(view.canRetry, true);
});

test('a succeeded generation points to the review step', () => {
  const view = describeFlow(snapshot({ generation: 'succeeded' }));
  assert.match(view.statusText, /审核/);
  assert.equal(view.tone, 'normal');
  assert.equal(view.canGenerate, false);
});
