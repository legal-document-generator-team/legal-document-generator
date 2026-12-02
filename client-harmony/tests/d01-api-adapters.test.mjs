import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

async function load(relativePath, replacements = {}) {
  let source = await readFile(
    new URL(`../entry/src/main/ets/common/${relativePath}`, import.meta.url), 'utf8');
  for (const [from, to] of Object.entries(replacements)) {
    source = source.split(from).join(to);
  }
  const javascript = stripTypeScriptTypes(source, { mode: 'strip' });
  const url = `data:text/javascript;base64,${Buffer.from(javascript).toString('base64')}`;
  return { module: await import(url), url };
}

const policy = await load('network/RequestPolicy.ets');
const apiClient = await load('network/ApiClient.ets', {
  "'./RequestPolicy'": `'${policy.url}'`
});
const draft = await load('main/DraftEditSession.ets');
const validation = await load('main/DraftValidationGate.ets');
const confirmation = await load('main/ConfirmationCoordinator.ets');
const generation = await load('main/GenerationTaskTracker.ets');
const element = await load('main/ElementReviewModel.ets');
const session = await load('main/SessionRestorer.ets');

const contracts = await load('main/D01FlowContracts.ets', {
  "'./ElementReviewModel'": `'${element.url}'`,
  "'./DraftEditSession'": `'${draft.url}'`,
  "'./DraftValidationGate'": `'${validation.url}'`,
  "'./ConfirmationCoordinator'": `'${confirmation.url}'`,
  "'./GenerationTaskTracker'": `'${generation.url}'`,
  "'./SessionRestorer'": `'${session.url}'`
});

const documentApi = await load('main/DocumentApi.ets', {
  "'../network/ApiClient'": `'${apiClient.url}'`,
  "'./DraftEditSession'": `'${draft.url}'`,
  "'./DraftValidationGate'": `'${validation.url}'`,
  "'./GenerationTaskTracker'": `'${generation.url}'`,
  "'./ElementReviewModel'": `'${element.url}'`
});

const adapters = await load('main/D01ApiAdapters.ets', {
  "'./DocumentApi'": `'${documentApi.url}'`,
  "'./DraftEditSession'": `'${draft.url}'`,
  "'./DraftValidationGate'": `'${validation.url}'`,
  "'./ConfirmationCoordinator'": `'${confirmation.url}'`,
  "'./GenerationTaskTracker'": `'${generation.url}'`,
  "'./D01FlowContracts'": `'${contracts.url}'`,
  "'./ElementReviewModel'": `'${element.url}'`
});

function jsonResponse(body, status = 200) {
  return { status, body: JSON.stringify(body), contentType: 'application/json' };
}

function makeApi(handler) {
  const requests = [];
  const transport = {
    async send(request) {
      requests.push(request);
      return handler(request, requests.length);
    }
  };
  const memorySession = new apiClient.module.MemorySession();
  memorySession.setToken('https://example.test', 'token-1');
  const client = new apiClient.module.ApiClient('https://example.test', transport, memorySession);
  const api = new documentApi.module.DocumentApi(client, memorySession, 'https://example.test');
  return { api, requests, session: memorySession };
}

test('the auth adapter delegates login, /me and logout to the real endpoints', async () => {
  const { api, requests } = makeApi(async (request) => {
    if (request.url.endsWith('/api/v1/sessions')) {
      return jsonResponse({ requestId: 'r1', data: { accessToken: 'new-token', tokenType: 'Bearer' } });
    }
    if (request.url.endsWith('/api/v1/me')) {
      return jsonResponse({ requestId: 'r2', data: { userId: 'u1', roles: ['DRAFTER'] } });
    }
    return { status: 204 };
  });
  const auth = new adapters.module.D01ApiAuthGateway(api);
  const login = await auth.login('user', 'secret');
  assert.equal(login.accessToken, 'new-token');
  await auth.getMe();
  await auth.logout();
  assert.deepEqual(requests.map((request) => `${request.method} ${request.url}`), [
    'POST https://example.test/api/v1/sessions',
    'GET https://example.test/api/v1/me',
    'DELETE https://example.test/api/v1/sessions/current'
  ]);
});

test('the document adapter maps a created document to the page summary shape', async () => {
  const { api, requests } = makeApi(async (request) => {
    if (request.url.endsWith('/templates')) {
      return jsonResponse({ data: { templates: [{ templateVersionId: 'tpl-d01-v1', documentType: 'D01' }] } });
    }
    return jsonResponse({
      requestId: 'r3',
      data: { documentId: 'doc-1', versionId: 'ver-1', versionNo: 1, revision: 1, status: 'DRAFT' }
    }, 201);
  });
  const docs = new adapters.module.D01ApiDocumentGateway(api, new adapters.module.D01ApiDraftGateway(api));
  const created = await docs.createDocument('tpl-d01-v1');
  assert.equal(created.documentId, 'doc-1');
  assert.equal(created.versionId, 'ver-1');
  assert.match(created.label, /D01/);
  assert.deepEqual(JSON.parse(requests[1].jsonBody), { templateVersionId: 'tpl-d01-v1' });
});

test('the draft adapter replaces the element set through PATCH', async () => {
  const { api, requests } = makeApi(async () => jsonResponse({
    requestId: 'r4', data: { revision: 2, status: 'DRAFT' }
  }));
  const drafts = new adapters.module.D01ApiDraftGateway(api);
  const result = await drafts.saveElements('doc-1', 'ver-1', [
    { code: 'plaintiffName', value: '张三', sourceKind: 'MANUAL', pending: false }
  ], 1);
  assert.equal(result.revision, 2);
  const body = JSON.parse(requests[0].jsonBody);
  assert.equal(body.expectedRevision, 1);
  assert.equal(body.elements.length, 1);
  assert.equal(requests[0].method, 'PATCH');
});

test('the document adapter reads version and reviewer data and adopts only a matching extraction result', async () => {
  const { api, requests } = makeApi(async (request) => {
    if (request.url.endsWith('/eligible-reviewers')) {
      return jsonResponse({ data: { reviewers: [{ reviewerId: 'reviewer-1', displayName: '测试审核人' }], nextCursor: null } });
    }
    if (request.url.endsWith('/extraction-tasks')) {
      return jsonResponse({ data: { taskId: 'task-1' } }, 202);
    }
    if (request.url.endsWith('/ai-tasks/task-1')) {
      return jsonResponse({ data: { status: 'SUCCEEDED', result: { sourceRevision: 2,
        elements: [{ code: 'facts', value: '测试事实', source: { kind: 'INPUT', startUtf16: 0, endUtf16: 4 } }] } } });
    }
    if (request.url.endsWith('/versions/ver-1')) {
      return jsonResponse({ data: { status: 'DRAFT', revision: 2, factText: '测试事实', elements: [] } });
    }
    return jsonResponse({ data: { documents: [{ documentId: 'doc-1', versionId: 'ver-1', versionNo: 1,
      revision: 2, status: 'DRAFT' }], nextCursor: null } });
  });
  const docs = new adapters.module.D01ApiDocumentGateway(api, new adapters.module.D01ApiDraftGateway(api));
  assert.equal((await docs.listDocuments())[0].versionId, 'ver-1');
  assert.equal((await docs.loadDocument('doc-1', 'ver-1')).factText, '测试事实');
  assert.equal((await docs.listReviewers('doc-1', 'ver-1'))[0].reviewerId, 'reviewer-1');
  assert.equal((await docs.extractElements('doc-1', 'ver-1', 2, 'key-1'))[0].code, 'facts');
  assert.equal(requests[3].idempotencyKey, 'key-1');
});

test('the generation adapter forwards the idempotency key and reads task status', async () => {
  const { api, requests } = makeApi(async (request) => {
    if (request.url.includes('/generation-tasks')) {
      return jsonResponse({ requestId: 'r6', data: { taskId: 'task-1' } }, 202);
    }
    return jsonResponse({ requestId: 'r7', data: { taskId: 'task-1', status: 'RUNNING' } });
  });
  const gen = new adapters.module.D01ApiGenerationGateway(api);
  const submitted = await gen.submitGeneration('doc-1', 'ver-1',
    { snapshotId: 'snap-1', reviewerId: 'rev-1' }, 'idem-1');
  assert.equal(submitted.taskId, 'task-1');
  assert.equal(requests[0].idempotencyKey, 'idem-1');
  const status = await gen.getTaskStatus('task-1');
  assert.equal(status.status, 'RUNNING');
});
