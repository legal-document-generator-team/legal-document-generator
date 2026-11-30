import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const source = await readFile(new URL(
  '../entry/src/main/ets/pages/admin/ReviewManagementModel.ets', import.meta.url), 'utf8');
const modelUrl = `data:text/javascript;base64,${Buffer.from(
  stripTypeScriptTypes(source, { mode: 'strip' })).toString('base64')}`;
const { ReviewManagementModel, ManagementQueryFailure } = await import(modelUrl);

const doc = '10000000-0000-4000-8000-000000000001';
const other = '10000000-0000-4000-8000-000000000002';
const taskId = '20000000-0000-4000-8000-000000000001';
const reviewerId = '30000000-0000-4000-8000-000000000001';
const task = { reviewTaskId: taskId, versionNo: 1, reviewerId, revision: 3 };
const reviewer = { reviewerId, displayName: '虚构审核人' };
const tasks = { tasks: [task], nextCursor: 'tasks-next' };
const reviewers = { reviewers: [reviewer], nextCursor: 'reviewers-next' };

function gateway(overrides = {}) {
  return { readTasks: async () => tasks, readReviewers: async () => reviewers, ...overrides };
}
function model(port = gateway()) {
  const result = new ReviewManagementModel(port, true);
  result.setDocument(doc);
  return result;
}
function deferred() {
  let resolve, reject;
  const promise = new Promise((yes, no) => { resolve = yes; reject = no; });
  return { promise, resolve, reject };
}
function noRows(view) {
  assert.deepEqual(view.tasks, []);
  assert.deepEqual(view.reviewers, []);
  assert.equal(view.canLoadTasks, false);
  assert.equal(view.canLoadReviewers, false);
}

test('loading publishes neither partial results nor old rows', async () => {
  const pending = deferred();
  const m = model(gateway({ readReviewers: () => pending.promise }));
  const work = m.refresh();
  assert.equal(m.view().status, 'loading');
  await Promise.resolve();
  noRows(m.view());
  pending.resolve(reviewers);
  await work;
  assert.equal(m.view().status, 'ready');
  assert.equal(m.view().isDemo, true);
  assert.deepEqual(m.view().tasks, [task]);
});

test('views project only D23 fields and cannot mutate stored results', async () => {
  const m = model(gateway({
    readTasks: async () => ({ tasks: [{ ...task, versionId: 'hidden', body: 'secret', opinion: 'secret' }], nextCursor: null }),
    readReviewers: async () => ({ reviewers: [{ ...reviewer, password_hash: 'secret', token: 'secret' }], nextCursor: null })
  }));
  await m.refresh();
  const view = m.view();
  assert.deepEqual(Object.keys(view.tasks[0]).sort(), ['reviewTaskId', 'reviewerId', 'revision', 'versionNo']);
  assert.deepEqual(Object.keys(view.reviewers[0]).sort(), ['displayName', 'reviewerId']);
  assert.equal(JSON.stringify(view).includes('secret'), false);
  view.tasks[0].revision = 999;
  view.reviewers[0].displayName = 'changed';
  assert.equal(m.view().tasks[0].revision, 3);
  assert.equal(m.view().reviewers[0].displayName, reviewer.displayName);
});

test('each list pages with its own opaque cursor and the current document', async () => {
  const calls = [];
  const m = model(gateway({
    readTasks: async (id, cursor) => { calls.push(['tasks', id, cursor]); return cursor === null ? tasks : { tasks: [], nextCursor: null }; },
    readReviewers: async (id, cursor) => { calls.push(['reviewers', id, cursor]); return cursor === null ? reviewers : { reviewers: [], nextCursor: null }; }
  }));
  await m.refresh();
  await m.loadMoreTasks();
  await m.loadMoreReviewers();
  await m.loadMoreTasks();
  await m.loadMoreReviewers();
  assert.deepEqual(calls, [['tasks', doc, null], ['reviewers', doc, null],
    ['tasks', doc, 'tasks-next'], ['reviewers', doc, 'reviewers-next']]);
  await m.refresh();
  assert.deepEqual(calls.slice(-2), [['tasks', doc, null], ['reviewers', doc, null]]);
});

test('switching documents clears rows/cursors and ignores old responses', async () => {
  const old = deferred();
  const calls = [];
  const m = model(gateway({
    readTasks: async (id, cursor) => { calls.push([id, cursor]); return id === doc ? old.promise : { tasks: [], nextCursor: null }; },
    readReviewers: async () => ({ reviewers: [], nextCursor: null })
  }));
  const oldRequest = m.refresh();
  m.setDocument(other);
  noRows(m.view());
  await m.refresh();
  assert.equal(m.view().status, 'empty');
  old.resolve(tasks);
  await oldRequest;
  assert.equal(m.view().documentId, other);
  noRows(m.view());
  assert.deepEqual(calls, [[doc, null], [other, null]]);
});

test('clearing the page prevents late failures or data from restoring a session view', async () => {
  const pending = deferred();
  const m = model(gateway({ readTasks: () => pending.promise }));
  const request = m.refresh();
  m.clear();
  pending.reject(new ManagementQueryFailure(401));
  await request;
  assert.equal(m.view().status, 'idle');
  assert.equal(m.view().documentId, '');
  noRows(m.view());
});

for (const status of [401, 403, 404]) {
  test(`a ${status} on a later page clears both lists and their cursors`, async () => {
    const m = model(gateway({ readTasks: async (id, cursor) => {
      if (cursor !== null) throw new ManagementQueryFailure(status);
      return tasks;
    } }));
    await m.refresh();
    assert.equal(m.view().tasks.length, 1);
    await m.loadMoreTasks();
    assert.equal(m.view().status, status === 401 ? 'unauthenticated' : 'denied');
    noRows(m.view());
  });
}

test('rejection of the second query never publishes the first query data', async () => {
  const m = model(gateway({ readReviewers: async () => { throw new ManagementQueryFailure(404); } }));
  await m.refresh();
  assert.equal(m.view().status, 'denied');
  noRows(m.view());
});

test('unexpected failures show a fixed message and retry starts from the first page', async () => {
  let broken = true;
  const m = model(gateway({ readTasks: async () => {
    if (broken) throw new Error('sensitive upstream body or token');
    return tasks;
  } }));
  await m.refresh();
  assert.equal(m.view().status, 'error');
  assert.equal(JSON.stringify(m.view()).includes('sensitive'), false);
  noRows(m.view());
  broken = false;
  await m.refresh();
  assert.equal(m.view().status, 'ready');
});

test('empty results stop paging, while empty intermediate pages can continue', async () => {
  const m = model(gateway({ readTasks: async (id, cursor) => ({ tasks: [], nextCursor: cursor === null ? 'continue' : null }),
    readReviewers: async () => ({ reviewers: [], nextCursor: null }) }));
  await m.refresh();
  assert.equal(m.view().canLoadTasks, true);
  await m.loadMoreTasks();
  assert.equal(m.view().status, 'empty');
  noRows(m.view());
});

test('overlapping pages replace the same task instead of duplicating rows', async () => {
  const m = model(gateway({ readTasks: async (id, cursor) => cursor === null ? tasks :
    { tasks: [{ ...task, revision: 4 }], nextCursor: null } }));
  await m.refresh();
  await m.loadMoreTasks();
  assert.equal(m.view().tasks.length, 1);
  assert.equal(m.view().tasks[0].revision, 4);
});

test('a repeated cursor is rejected rather than allowing an endless page loop', async () => {
  const m = model();
  await m.refresh();
  await m.loadMoreTasks();
  assert.equal(m.view().status, 'error');
  noRows(m.view());
});

test('an invalid document causes no gateway calls', async () => {
  const m = model(gateway({ readTasks: async () => assert.fail('must not query') }));
  m.setDocument('not-a-document-id');
  await m.refresh();
  assert.equal(m.view().status, 'invalid_document');
  noRows(m.view());
});

test('invalid minimal fields fail closed without publishing a partial view', async () => {
  const m = model(gateway({ readTasks: async () => ({ tasks: [{ ...task, revision: -1 }], nextCursor: null }) }));
  await m.refresh();
  assert.equal(m.view().status, 'error');
  noRows(m.view());
});

test('a second click while loading does not duplicate queries', async () => {
  const pending = deferred();
  let queries = 0;
  const m = model(gateway({ readTasks: () => { queries++; return pending.promise; } }));
  const first = m.refresh();
  await m.refresh();
  await m.loadMoreTasks();
  assert.equal(queries, 1);
  pending.resolve(tasks);
  await first;
});

const demoSource = await readFile(new URL(
  '../entry/src/main/ets/pages/admin/ReviewManagementDemo.ets', import.meta.url), 'utf8');
const demoCode = stripTypeScriptTypes(demoSource.replaceAll("'./ReviewManagementModel'", `'${modelUrl}'`), { mode: 'strip' });
const { DemoReviewManagementGateway, DEMO_DOCUMENT_ID } = await import(
  `data:text/javascript;base64,${Buffer.from(demoCode).toString('base64')}`);

test('the page demo supplies distinct task/reviewer cursors and only synthetic minimal data', async () => {
  const m = new ReviewManagementModel(new DemoReviewManagementGateway('ready'), true);
  m.setDocument(DEMO_DOCUMENT_ID);
  await m.refresh();
  assert.equal(m.view().tasks.length, 1);
  assert.equal(m.view().reviewers.length, 1);
  await m.loadMoreTasks();
  await m.loadMoreReviewers();
  assert.equal(m.view().tasks.length, 2);
  assert.equal(m.view().reviewers.length, 2);
  assert.equal(m.view().canLoadTasks, false);
  assert.equal(m.view().canLoadReviewers, false);
  assert.equal(m.view().isDemo, true);
});

for (const [scenario, expected] of [['empty', 'empty'], ['denied', 'denied'],
  ['unavailable', 'error'], ['unauthenticated', 'unauthenticated']]) {
  test(`the ${scenario} demo renders its own explicit state`, async () => {
    const m = new ReviewManagementModel(new DemoReviewManagementGateway(scenario), true);
    m.setDocument(DEMO_DOCUMENT_ID);
    await m.refresh();
    assert.equal(m.view().status, expected);
    noRows(m.view());
  });
}

test('a different document never receives the demo document data', async () => {
  const m = new ReviewManagementModel(new DemoReviewManagementGateway('ready'), true);
  m.setDocument(other);
  await m.refresh();
  assert.equal(m.view().status, 'denied');
  noRows(m.view());
});
