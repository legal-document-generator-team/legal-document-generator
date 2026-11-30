import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

// Run the actual platform-independent ArkTS source; this does not emulate HarmonyOS APIs.
const source = await readFile(
  new URL('../entry/src/main/ets/common/main/DraftEditSession.ets', import.meta.url), 'utf8');
const javascript = stripTypeScriptTypes(source, { mode: 'strip' });
const moduleUrl = `data:text/javascript;base64,${Buffer.from(javascript).toString('base64')}`;
const { DraftEditSession, DraftSaveFailure } = await import(moduleUrl);

function makeGateway(handler) {
  const calls = [];
  return {
    calls,
    async saveDraft(documentId, versionId, request) {
      calls.push({ documentId, versionId, request });
      return handler(calls.length, request);
    }
  };
}

test('a freshly loaded draft is saved and may be confirmed', () => {
  const gateway = makeGateway(async () => ({ revision: 9, status: 'DRAFT' }));
  const session = new DraftEditSession(gateway, 'doc-1', 'ver-1', 3, '首稿事实');
  assert.equal(session.text, '首稿事实');
  assert.equal(session.savedText, '首稿事实');
  assert.equal(session.state, 'saved');
  assert.equal(session.canConfirm(), true);
  assert.equal(gateway.calls.length, 0);
});

test('editing marks the draft unsaved and blocks confirmation and generation', () => {
  const gateway = makeGateway(async () => ({ revision: 4, status: 'DRAFT' }));
  const session = new DraftEditSession(gateway, 'doc-1', 'ver-1', 3, '首稿事实');
  session.setText('补充事实');
  assert.equal(session.text, '补充事实');
  assert.equal(session.savedText, '首稿事实');
  assert.equal(session.state, 'dirty');
  assert.equal(session.canConfirm(), false);
  assert.equal(session.canGenerate(), false);
});

test('only the committed text is marked saved and the revision advances', async () => {
  const gateway = makeGateway(async () => ({ revision: 4, status: 'DRAFT' }));
  const session = new DraftEditSession(gateway, 'doc-1', 'ver-1', 3, '首稿事实');
  session.setText('补充事实');
  await session.save();
  assert.deepEqual(gateway.calls.map((call) => call.request), [
    { factText: '补充事实', expectedRevision: 3 }
  ]);
  assert.equal(session.savedText, '补充事实');
  assert.equal(session.revision, 4);
  assert.equal(session.state, 'saved');
  assert.equal(session.canConfirm(), true);
});

test('edits made while saving stay unsaved and are serialized after the first commit', async () => {
  let release;
  const first = new Promise((resolve) => { release = resolve; });
  const gateway = makeGateway(async (count) => {
    if (count === 1) {
      return first.then(() => ({ revision: 4, status: 'DRAFT' }));
    }
    return { revision: 5, status: 'DRAFT' };
  });
  const session = new DraftEditSession(gateway, 'doc-1', 'ver-1', 3, '首稿事实');
  session.setText('第一次补充');
  const pending = session.save();
  session.setText('第二次补充');
  assert.equal(session.state, 'saving');
  assert.equal(session.canConfirm(), false);
  release();
  await pending;
  assert.deepEqual(gateway.calls.map((call) => call.request), [
    { factText: '第一次补充', expectedRevision: 3 },
    { factText: '第二次补充', expectedRevision: 4 }
  ]);
  assert.equal(session.savedText, '第二次补充');
  assert.equal(session.revision, 5);
  assert.equal(session.state, 'saved');
});

test('a failed save preserves the local input and keeps confirmation blocked', async () => {
  const gateway = makeGateway(async () => { throw new DraftSaveFailure(503, 'service unavailable'); });
  const session = new DraftEditSession(gateway, 'doc-1', 'ver-1', 3, '首稿事实');
  session.setText('断网时的输入');
  await session.save();
  assert.equal(session.text, '断网时的输入');
  assert.equal(session.savedText, '首稿事实');
  assert.equal(session.state, 'error');
  assert.equal(session.canConfirm(), false);
  assert.match(session.lastError, /unavailable/);
});

test('a revision conflict keeps local text for merging and never overwrites the server copy', async () => {
  const gateway = makeGateway(async () => { throw new DraftSaveFailure(409, 'revision conflict'); });
  const session = new DraftEditSession(gateway, 'doc-1', 'ver-1', 3, '首稿事实');
  session.setText('本地待合并内容');
  await session.save();
  assert.equal(session.text, '本地待合并内容');
  assert.equal(session.state, 'conflict');
  assert.equal(session.canConfirm(), false);
  assert.equal(session.revision, 3);
});

test('concurrent save calls share one in-flight request', async () => {
  let release;
  const gate = new Promise((resolve) => { release = resolve; });
  const gateway = makeGateway(async () => gate.then(() => ({ revision: 4, status: 'DRAFT' })));
  const session = new DraftEditSession(gateway, 'doc-1', 'ver-1', 3, '首稿事实');
  session.setText('补充事实');
  const first = session.save();
  const second = session.save();
  release();
  await Promise.all([first, second]);
  assert.equal(gateway.calls.length, 1);
  assert.equal(session.state, 'saved');
});

test('saving without changes sends nothing', async () => {
  const gateway = makeGateway(async () => ({ revision: 4, status: 'DRAFT' }));
  const session = new DraftEditSession(gateway, 'doc-1', 'ver-1', 3, '首稿事实');
  await session.save();
  await session.save();
  assert.equal(gateway.calls.length, 0);
  assert.equal(session.state, 'saved');
});

test('a saved draft can be re-edited after a successful save', async () => {
  const gateway = makeGateway(async (count) => ({ revision: 3 + count, status: 'DRAFT' }));
  const session = new DraftEditSession(gateway, 'doc-1', 'ver-1', 3, '首稿事实');
  session.setText('第一次');
  await session.save();
  session.setText('第二次');
  assert.equal(session.state, 'dirty');
  await session.save();
  assert.equal(session.revision, 5);
  assert.equal(session.savedText, '第二次');
  assert.equal(session.state, 'saved');
});
