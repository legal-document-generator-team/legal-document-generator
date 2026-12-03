import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const source = await readFile(
  new URL('../entry/src/main/ets/common/main/GenerationTaskTracker.ets', import.meta.url), 'utf8');
const javascript = stripTypeScriptTypes(source, { mode: 'strip' });
const moduleUrl = `data:text/javascript;base64,${Buffer.from(javascript).toString('base64')}`;
const { GenerationTaskTracker } = await import(moduleUrl);

function makeGateway() {
  const calls = [];
  const statuses = new Map();
  return {
    calls,
    statuses,
    async submitGeneration(documentId, versionId, request, idempotencyKey) {
      calls.push({ documentId, versionId, request, idempotencyKey });
      return { taskId: `task-${calls.length}` };
    },
    async getTaskStatus(taskId) {
      const status = statuses.get(taskId);
      if (status === undefined) {
        throw new Error(`unknown task ${taskId}`);
      }
      return status;
    }
  };
}

function makeTracker(gateway, canGenerate = true) {
  return new GenerationTaskTracker(gateway, 'doc-1', 'ver-1', 'snap-1', () => canGenerate);
}

test('generation cannot be submitted before the draft is confirmed', async () => {
  const gateway = makeGateway();
  const tracker = makeTracker(gateway, false);
  await assert.rejects(tracker.submit('reviewer-1', 'idem-1'), /confirmed snapshot/);
  assert.equal(gateway.calls.length, 0);
  assert.equal(tracker.state, 'idle');
});

test('submitting returns a task id and enters the queued state', async () => {
  const gateway = makeGateway();
  const tracker = makeTracker(gateway);
  await tracker.submit('reviewer-1', 'idem-1');
  assert.deepEqual(gateway.calls, [{
    documentId: 'doc-1', versionId: 'ver-1',
    request: { snapshotId: 'snap-1', reviewerId: 'reviewer-1' }, idempotencyKey: 'idem-1'
  }]);
  assert.equal(tracker.taskId, 'task-1');
  assert.equal(tracker.state, 'queued');
});

test('repeating the same submission reuses the active task without a second request', async () => {
  const gateway = makeGateway();
  const tracker = makeTracker(gateway);
  await tracker.submit('reviewer-1', 'idem-1');
  await tracker.submit('reviewer-1', 'idem-1');
  assert.equal(gateway.calls.length, 1);
  assert.equal(tracker.taskId, 'task-1');
});

test('refreshing follows queued, running and succeeded states', async () => {
  const gateway = makeGateway();
  const tracker = makeTracker(gateway);
  await tracker.submit('reviewer-1', 'idem-1');
  gateway.statuses.set('task-1', { status: 'RUNNING' });
  await tracker.refresh();
  assert.equal(tracker.state, 'running');
  gateway.statuses.set('task-1', { status: 'SUCCEEDED' });
  await tracker.refresh();
  assert.equal(tracker.state, 'succeeded');
});

test('a failed task keeps the confirmation usable and allows a retry', async () => {
  const gateway = makeGateway();
  const tracker = makeTracker(gateway);
  await tracker.submit('reviewer-1', 'idem-1');
  gateway.statuses.set('task-1', { status: 'FAILED', failureCode: 'MODEL_ERROR' });
  await tracker.refresh();
  assert.equal(tracker.state, 'failed');
  assert.equal(tracker.failureCode, 'MODEL_ERROR');
  assert.equal(tracker.canRetry(), true);
});

test('a timed out task allows a retry with a new idempotency key', async () => {
  const gateway = makeGateway();
  const tracker = makeTracker(gateway);
  await tracker.submit('reviewer-1', 'idem-1');
  gateway.statuses.set('task-1', { status: 'TIMED_OUT' });
  await tracker.refresh();
  assert.equal(tracker.state, 'timed_out');
  assert.equal(tracker.canRetry(), true);
  await tracker.retry('reviewer-1', 'idem-2');
  assert.equal(gateway.calls.length, 2);
  assert.equal(gateway.calls[1].idempotencyKey, 'idem-2');
  assert.equal(tracker.taskId, 'task-2');
});

test('a late success cannot overwrite a failed terminal state', async () => {
  const gateway = makeGateway();
  const tracker = makeTracker(gateway);
  await tracker.submit('reviewer-1', 'idem-1');
  gateway.statuses.set('task-1', { status: 'FAILED', failureCode: 'MODEL_ERROR' });
  await tracker.refresh();
  gateway.statuses.set('task-1', { status: 'SUCCEEDED' });
  await tracker.refresh();
  assert.equal(tracker.state, 'failed');
});

test('a succeeded task cannot be submitted again', async () => {
  const gateway = makeGateway();
  const tracker = makeTracker(gateway);
  await tracker.submit('reviewer-1', 'idem-1');
  gateway.statuses.set('task-1', { status: 'SUCCEEDED' });
  await tracker.refresh();
  await assert.rejects(tracker.submit('reviewer-1', 'idem-2'), /already succeeded/);
  assert.equal(gateway.calls.length, 1);
});

test('reopening an active generation polls the existing task without submitting a new one', async () => {
  const gateway = makeGateway();
  gateway.statuses.set('existing-task', { status: 'RUNNING' });
  const tracker = makeTracker(gateway);
  tracker.resume('existing-task');
  await tracker.refresh();
  assert.equal(tracker.state, 'running');
  assert.equal(tracker.taskId, 'existing-task');
  assert.equal(gateway.calls.length, 0);
});
