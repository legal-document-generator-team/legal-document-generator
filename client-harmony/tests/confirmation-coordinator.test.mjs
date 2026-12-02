import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const source = await readFile(
  new URL('../entry/src/main/ets/common/main/ConfirmationCoordinator.ets', import.meta.url), 'utf8');
const javascript = stripTypeScriptTypes(source, { mode: 'strip' });
const moduleUrl = `data:text/javascript;base64,${Buffer.from(javascript).toString('base64')}`;
const { ConfirmationCoordinator, ConfirmationFailure } = await import(moduleUrl);

function makeGateways() {
  const calls = [];
  return {
    calls,
    async confirm(documentId, versionId, expectedRevision) {
      calls.push({ documentId, versionId, expectedRevision });
      return { snapshotId: `snap-${calls.length}`, revision: expectedRevision + 1, status: 'CONFIRMED' };
    }
  };
}

function makeCoordinator(gateway, options = {}) {
  const draft = { revision: options.revision ?? 3, saved: options.saved ?? true, valid: options.valid ?? true };
  const coordinator = new ConfirmationCoordinator(gateway, 'doc-1', 'ver-1',
    () => draft.revision, () => draft.saved, () => draft.valid);
  return { coordinator, draft };
}

test('confirmation requires a saved draft and a passing validation', async () => {
  const gateway = makeGateways();
  const { coordinator } = makeCoordinator(gateway, { saved: false });
  await assert.rejects(coordinator.confirm(), /saved draft/);
  assert.equal(gateway.calls.length, 0);
});

test('confirmation is blocked when validation has not passed', async () => {
  const gateway = makeGateways();
  const { coordinator } = makeCoordinator(gateway, { valid: false });
  await assert.rejects(coordinator.confirm(), /validation/);
  assert.equal(gateway.calls.length, 0);
});

test('a successful confirmation returns the immutable snapshot id', async () => {
  const gateway = makeGateways();
  const { coordinator } = makeCoordinator(gateway);
  const result = await coordinator.confirm();
  assert.equal(result.snapshotId, 'snap-1');
  assert.equal(result.revision, 4);
  assert.deepEqual(gateway.calls, [{ documentId: 'doc-1', versionId: 'ver-1', expectedRevision: 3 }]);
});

test('repeating a confirmation reuses the original snapshot without another request', async () => {
  const gateway = makeGateways();
  const { coordinator } = makeCoordinator(gateway);
  await coordinator.confirm();
  const second = await coordinator.confirm();
  assert.equal(second.snapshotId, 'snap-1');
  assert.equal(second.revision, 4);
  assert.equal(gateway.calls.length, 1);
});

test('an illegal state error is surfaced without inventing a snapshot', async () => {
  const gateway = {
    async confirm() { throw new ConfirmationFailure(409, 'ILLEGAL_STATE'); }
  };
  const { coordinator } = makeCoordinator(gateway);
  await assert.rejects(coordinator.confirm(), (error) => {
    assert.equal(error.name, 'ConfirmationFailure');
    assert.equal(error.code, 'ILLEGAL_STATE');
    return true;
  });
  assert.equal(coordinator.snapshotId, '');
});

test('a new save invalidates the previously confirmed snapshot', async () => {
  const gateway = makeGateways();
  const { coordinator, draft } = makeCoordinator(gateway);
  const confirmed = await coordinator.confirm();
  draft.revision = confirmed.revision;
  assert.deepEqual(await coordinator.confirm(), confirmed);
  draft.saved = false;
  assert.equal(coordinator.canReuseSnapshot(), false);
  draft.saved = true;
  draft.revision += 1;
  assert.equal(coordinator.canReuseSnapshot(), false);
  assert.equal(gateway.calls.length, 1);
});
