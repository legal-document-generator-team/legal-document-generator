import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const gateSource = await readFile(
  new URL('../entry/src/main/ets/common/main/DraftValidationGate.ets', import.meta.url), 'utf8');
const gateJs = stripTypeScriptTypes(gateSource, { mode: 'strip' });
const gateModule = `data:text/javascript;base64,${Buffer.from(gateJs).toString('base64')}`;
const { DraftValidationGate } = await import(gateModule);

function makeDraft(revision = 3, confirmable = true) {
  const draft = {
    revision,
    confirmable,
    canConfirm() { return this.confirmable; }
  };
  return draft;
}

function makeGateway(handler) {
  const calls = [];
  return {
    calls,
    async validate(documentId, versionId, expectedRevision) {
      calls.push({ documentId, versionId, expectedRevision });
      return handler(calls.length);
    }
  };
}

function makeGate(gateway, draft) {
  return new DraftValidationGate(gateway, 'doc-1', 'ver-1',
    () => draft.revision, () => draft.canConfirm());
}

test('an unchecked draft cannot be confirmed', () => {
  const gate = makeGate(makeGateway(async () => ({ valid: true, issues: [], revision: 3 })), makeDraft());
  assert.equal(gate.state, 'unchecked');
  assert.equal(gate.canConfirm(), false);
  assert.deepEqual(gate.issues, []);
});

test('a clean validation unlocks confirmation for the saved revision', async () => {
  const gateway = makeGateway(async () => ({ valid: true, issues: [], revision: 3 }));
  const gate = makeGate(gateway, makeDraft());
  await gate.validate();
  assert.deepEqual(gateway.calls, [{ documentId: 'doc-1', versionId: 'ver-1', expectedRevision: 3 }]);
  assert.equal(gate.state, 'valid');
  assert.equal(gate.canConfirm(), true);
});

test('missing required fields block confirmation and are reported to the user', async () => {
  const gateway = makeGateway(async () => ({
    valid: false,
    issues: [{ code: 'plaintiffName', kind: 'MISSING', message: '原告姓名为必填项' }],
    revision: 3
  }));
  const gate = makeGate(gateway, makeDraft());
  await gate.validate();
  assert.equal(gate.state, 'invalid');
  assert.equal(gate.canConfirm(), false);
  assert.equal(gate.issues.length, 1);
  assert.equal(gate.issues[0].code, 'plaintiffName');
});

test('detected conflicts block confirmation even when the server reports valid=true', async () => {
  const gateway = makeGateway(async () => ({
    valid: true,
    issues: [{ code: 'amount', kind: 'CONFLICT', message: '金额与请求不一致' }],
    revision: 3
  }));
  const gate = makeGate(gateway, makeDraft());
  await gate.validate();
  assert.equal(gate.state, 'invalid');
  assert.equal(gate.canConfirm(), false);
});

test('a validation transport failure keeps the draft editable and blocks confirmation', async () => {
  const gateway = makeGateway(async () => { throw new Error('offline'); });
  const gate = makeGate(gateway, makeDraft());
  await gate.validate();
  assert.equal(gate.state, 'error');
  assert.equal(gate.canConfirm(), false);
  assert.match(gate.lastError, /offline/);
});

test('saving a new revision invalidates an earlier passing validation', async () => {
  const gateway = makeGateway(async () => ({ valid: true, issues: [], revision: 3 }));
  const draft = makeDraft();
  const gate = makeGate(gateway, draft);
  await gate.validate();
  assert.equal(gate.canConfirm(), true);
  draft.revision = 4;
  assert.equal(gate.canConfirm(), false);
});

test('re-validating the new revision restores confirmation', async () => {
  const gateway = makeGateway(async () => ({ valid: true, issues: [], revision: 4 }));
  const draft = makeDraft();
  const gate = makeGate(gateway, draft);
  await gate.validate();
  draft.revision = 4;
  await gate.validate();
  assert.deepEqual(gateway.calls.map((call) => call.expectedRevision), [3, 4]);
  assert.equal(gate.canConfirm(), true);
});

test('an unsaved draft cannot be confirmed even after a passing validation', async () => {
  const gateway = makeGateway(async () => ({ valid: true, issues: [], revision: 3 }));
  const draft = makeDraft(3, false);
  const gate = makeGate(gateway, draft);
  await gate.validate();
  assert.equal(gate.canConfirm(), false);
});

test('validation in progress blocks confirmation until the result arrives', async () => {
  let release;
  const gateWait = new Promise((resolve) => { release = resolve; });
  const gateway = makeGateway(async () => gateWait.then(() => ({ valid: true, issues: [], revision: 3 })));
  const gate = makeGate(gateway, makeDraft());
  const pending = gate.validate();
  assert.equal(gate.state, 'checking');
  assert.equal(gate.canConfirm(), false);
  release();
  await pending;
  assert.equal(gate.canConfirm(), true);
});
