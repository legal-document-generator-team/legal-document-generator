import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

async function loadModules() {
  const policySource = await readFile(
    new URL('../entry/src/main/ets/common/network/RequestPolicy.ets', import.meta.url), 'utf8');
  const policyUrl = `data:text/javascript;base64,${Buffer.from(stripTypeScriptTypes(policySource, { mode: 'strip' })).toString('base64')}`;
  const policy = await import(policyUrl);
  const clientSource = await readFile(
    new URL('../entry/src/main/ets/common/network/ApiClient.ets', import.meta.url), 'utf8');
  const clientCode = stripTypeScriptTypes(clientSource.replace("'./RequestPolicy'", `'${policyUrl}'`), { mode: 'strip' });
  const clientUrl = `data:text/javascript;base64,${Buffer.from(clientCode).toString('base64')}`;
  const clientModule = await import(clientUrl);
  const sessionSource = await readFile(
    new URL('../entry/src/main/ets/common/main/DraftEditSession.ets', import.meta.url), 'utf8');
  const sessionCode = stripTypeScriptTypes(sessionSource, { mode: 'strip' });
  const sessionUrl = `data:text/javascript;base64,${Buffer.from(sessionCode).toString('base64')}`;
  const sessionModule = await import(sessionUrl);
  const gateSource = await readFile(
    new URL('../entry/src/main/ets/common/main/DraftValidationGate.ets', import.meta.url), 'utf8');
  const gateUrl = `data:text/javascript;base64,${Buffer.from(stripTypeScriptTypes(gateSource, { mode: 'strip' })).toString('base64')}`;
  const gateModule = await import(gateUrl);
  const trackerSource = await readFile(
    new URL('../entry/src/main/ets/common/main/GenerationTaskTracker.ets', import.meta.url), 'utf8');
  const trackerUrl = `data:text/javascript;base64,${Buffer.from(stripTypeScriptTypes(trackerSource, { mode: 'strip' })).toString('base64')}`;
  const trackerModule = await import(trackerUrl);
  const apiSource = await readFile(
    new URL('../entry/src/main/ets/common/main/DocumentApi.ets', import.meta.url), 'utf8');
  const apiCode = stripTypeScriptTypes(apiSource
    .replace("'../network/ApiClient'", `'${clientUrl}'`)
    .replace("'./DraftEditSession'", `'${sessionUrl}'`)
    .replace("'./DraftValidationGate'", `'${gateUrl}'`)
    .replace("'./GenerationTaskTracker'", `'${trackerUrl}'`), { mode: 'strip' });
  const apiModule = await import(`data:text/javascript;base64,${Buffer.from(apiCode).toString('base64')}`);
  return { ...clientModule, ...sessionModule, ...gateModule, ...trackerModule, ...apiModule };
}

const modules = await loadModules();

function makeApi(handler, authenticated = true) {
  const requests = [];
  const transport = {
    async send(request) {
      requests.push(request);
      return handler(request, requests.length);
    }
  };
  const session = new modules.MemorySession();
  if (authenticated) {
    session.setToken('https://example.test', 'token-1');
  }
  const client = new modules.ApiClient('https://example.test', transport, session);
  const api = new modules.DocumentApi(client, session, 'https://example.test');
  return { api, session, requests };
}

function jsonResponse(body, status = 200) {
  return { status, body: JSON.stringify(body), contentType: 'application/json' };
}

test('court extraction accepts the optional core list and retains compatibility with old result payloads', async () => {
  const original = { code: 'facts.loan.agreedAmount', value: '5万元', source: { kind: 'INPUT' } };
  const core = { code: 'claims.principal.amount', value: '3万元', source: { kind: 'INPUT' } };
  const { api } = makeApi(async (_request, index) => jsonResponse({ data: { status: 'SUCCEEDED', result: {
    sourceRevision: 4, elements: [original], ...(index <= 2 ? { courtPrefillElements: [core] } : {}),
  } } }));
  assert.deepEqual(await api.getExtractionResult('fake-task', 4), [original]);
  assert.deepEqual(await api.getExtractionResult('fake-task', 4, true), [original, core]);
  assert.deepEqual(await api.getExtractionResult('fake-task', 4, true), [original]);
  await assert.rejects(() => api.getExtractionResult('fake-task', 5, true), { code: 'STALE_INPUT' });
});

test('registration carries no session and does not create one', async () => {
  const { api, requests, session } = makeApi(async () =>
    jsonResponse({ data: { status: 'PENDING_ACTIVATION' } }, 202), false);
  await api.register('pending-test-user', 'synthetic-password');
  assert.equal(requests[0].url, 'https://example.test/api/v1/accounts');
  assert.equal(requests[0].token, '');
  assert.deepEqual(JSON.parse(requests[0].jsonBody),
    { loginName: 'pending-test-user', password: 'synthetic-password' });
  assert.equal(session.getToken('https://example.test'), '');
});

test('reads advisory arrays without putting them in the quotation list and defaults historical results to empty arrays', async () => {
  const derived = [{ code: 'facts.term.isDue', value: '是', origin: 'DERIVED', rule: 'DEADLINE_BEFORE_AS_OF',
    basedOn: ['f1'], asOf: '2026-12-07' }];
  const gaps = [{ path: 'facts.guarantee.signed', label: '保证合同', reason: 'CONFIRM_DEFAULT',
    defaultValue: '否', origin: 'DEFAULT' }];
  const { api } = makeApi(async (_, index) => jsonResponse({ data: { status: 'SUCCEEDED', result: {
    sourceRevision: 4, elements: [], ...(index === 1 ? { derivedElements: derived, gaps } : {})
  } } }));
  assert.deepEqual(await api.getCourtExtractionReview('fake-task', 4),
    { candidates: [], facts: [], coverage: [], derived, gaps, complete: true });
  assert.deepEqual(await api.getCourtExtractionReview('fake-task', 4),
    { candidates: [], facts: [], coverage: [], derived: [], gaps: [], complete: true });
});

test('template preview, AI preview, and explicit draft save carry the same revision and snapshot', async () => {
  const expectedRevision = 5;
  const snapshotId = 'snapshot-1';
  const preview = { sourceRevision: expectedRevision, snapshotId, sections: [] };
  const { api, requests } = makeApi(async (request, index) => {
    if (index === 1) return jsonResponse({ data: preview });
    if (index === 2) return jsonResponse({ data: { taskId: 'task-1' } }, 202);
    if (index === 3) return jsonResponse({ data: { kind: 'PREVIEW', status: 'SUCCEEDED', result: preview } });
    return jsonResponse({ data: { revision: 6, status: 'CONFIRMED' } });
  });
  assert.deepEqual(await api.previewTemplate('doc-1', 'version-1', expectedRevision, snapshotId), preview);
  assert.equal(await api.startDraftPreview('doc-1', 'version-1', expectedRevision, snapshotId, 'preview-key'),
    'task-1');
  assert.deepEqual((await api.getDraftPreviewTask('task-1')).result, preview);
  await api.saveDraftSection('doc-1', 'version-1', expectedRevision, snapshotId, 'facts', '虚构正文');
  assert.deepEqual(JSON.parse(requests[0].jsonBody), { expectedRevision, snapshotId });
  assert.deepEqual(JSON.parse(requests[1].jsonBody), { expectedRevision, snapshotId, mode: 'PREVIEW' });
  assert.equal(requests[1].idempotencyKey, 'preview-key');
  assert.deepEqual(JSON.parse(requests[3].jsonBody), {
    expectedRevision, draftSnapshotId: snapshotId, draftSections: { facts: '虚构正文' }
  });
});

test('bound form reads and manual review submissions use their exact version routes', async () => {
  const task = '902c4076-1edb-438a-af9e-237c9b82d0e6';
  const form = { templateVersionId: 'template-1', fields: [{ code: 'facts', required: true }] };
  const result = { versionId: 'v1', reviewTaskId: task, status: 'PENDING_REVIEW', revision: 4 };
  const { api, requests } = makeApi(async (request) => jsonResponse({ data: request.method === 'GET' ? form : result }));
  assert.deepEqual(await api.readFormFields('d1', 'v1'), form);
  assert.equal(requests[0].url, 'https://example.test/api/v1/documents/d1/versions/v1/form-fields');
  const expected = { expectedRevision: 3, snapshotId: 's1', reviewerId: 'r1' };
  assert.deepEqual(await api.submitForReview('d1', 'v1', expected), result);
  assert.equal(requests[1].url, 'https://example.test/api/v1/documents/d1/versions/v1/review-submissions');
  assert.deepEqual(JSON.parse(requests[1].jsonBody), expected);
  const stale = makeApi(async () => jsonResponse({ data: { ...result, versionId: 'other' } }));
  await assert.rejects(stale.api.submitForReview('d1', 'v1', expected), { code: 'INVALID_RESPONSE' });
});

test('court copy, source and structured saves stay bound to the requested versions', async () => {
  const { api, requests } = makeApi(async (request) => {
    if (request.url.endsWith('/court-form-source')) return jsonResponse({ error: { code: 'NOT_FOUND' } }, 404);
    if (request.url.endsWith('/court-form-fields')) return jsonResponse({ data: { fields: [], inputs: [] } });
    if (request.method === 'PATCH') return jsonResponse({ data: { versionId: 'new-v1', revision: 2, status: 'DRAFT' } });
    return jsonResponse({ data: { documentId: 'new-d1', versionId: 'new-v1' } }, 201);
  });
  const copied = await api.copyToCourtDraft('old-d1', 'old-v1', 'court-template', 'copy-key-01');
  assert.equal(copied.versionId, 'new-v1');
  assert.equal(requests[0].url, 'https://example.test/api/v1/documents/old-d1/versions/old-v1/court-form-drafts');
  assert.equal(requests[0].idempotencyKey, 'copy-key-01');
  assert.deepEqual(JSON.parse(requests[0].jsonBody), { templateVersionId: 'court-template' });
  assert.equal(await api.courtFormSource('new-d1', 'new-v1'), null);
  assert.deepEqual(await api.courtFormFields('new-d1', 'new-v1'), { fields: [], inputs: [] });
  assert.equal(requests[1].url, 'https://example.test/api/v1/documents/new-d1/versions/new-v1/court-form-source');
  assert.equal(requests[2].url, 'https://example.test/api/v1/documents/new-d1/versions/new-v1/court-form-fields');
  const elements = '[{"code":"claims","value":{"amount":9007199254740993.17},"source":{"kind":"MANUAL"}}]';
  assert.equal((await api.saveCourtFields('new-d1', 'new-v1', 1, elements)).revision, 2);
  assert.equal(requests[3].jsonBody, '{"expectedRevision":1,"elements":' + elements + '}');
});

test('login stores the returned token in the memory session', async () => {
  const { api, session, requests } = makeApi(async () => jsonResponse({
    requestId: 'r1', data: { accessToken: 'opaque-token', tokenType: 'Bearer', expiresAt: null }
  }), false);
  const result = await api.login('demo', 'secret');
  assert.equal(result.accessToken, 'opaque-token');
  assert.equal(session.getToken('https://example.test'), 'opaque-token');
  assert.equal(requests[0].method, 'POST');
  assert.equal(requests[0].url, 'https://example.test/api/v1/sessions');
  assert.deepEqual(JSON.parse(requests[0].jsonBody), { loginName: 'demo', password: 'secret' });
});

test('a failed login surfaces the API error code without storing a token', async () => {
  const { api, session } = makeApi(async () => jsonResponse({
    requestId: 'r1', error: { code: 'INVALID_CREDENTIALS', message: '登录信息无效' }
  }, 401), false);
  await assert.rejects(api.login('demo', 'wrong'), (error) => {
    assert.equal(error.status, 401);
    assert.equal(error.code, 'INVALID_CREDENTIALS');
    return true;
  });
  assert.equal(session.getToken('https://example.test'), '');
});

test('the current account UUID comes from the authenticated identity response', async () => {
  const accountId = '902c4076-1edb-438a-af9e-237c9b82d0e6';
  const { api, requests } = makeApi(async () => jsonResponse({ data: { userId: accountId, roles: [] } }));
  assert.equal(await api.currentAccountId(), accountId);
  assert.equal(requests[0].method, 'GET');
  assert.equal(requests[0].url, 'https://example.test/api/v1/me');
  assert.equal(requests[0].token, 'token-1');

  const malformed = makeApi(async () => jsonResponse({ data: { userId: 'unknown' } }));
  await assert.rejects(malformed.api.currentAccountId(), { code: 'INVALID_RESPONSE' });
});

test('authorization audit uses the document scope and rejects cross-document results', async () => {
  const doc = 'c4cef122-e13a-4785-ae7e-bb6fed103042';
  const event = '902c4076-1edb-438a-af9e-237c9b82d0e6';
  const { api, requests } = makeApi(async () => jsonResponse({
    data: { events: [{ documentId: doc, eventId: event }], nextCursor: null }
  }));
  assert.equal((await api.listGrantAudit(doc, event)).events[0].eventId, event);
  assert.equal(requests[0].method, 'GET');
  assert.equal(requests[0].token, 'token-1');
  assert.equal(requests[0].url,
    'https://example.test/api/v1/admin/audit-events?documentId=' + doc + '&cursor=' + event);
  await assert.rejects(api.listGrantAudit(event), { code: 'INVALID_RESPONSE' });
  await assert.rejects(api.listGrantAudit(doc, '../other'), /UUID/);
  const forbidden = makeApi(async () => jsonResponse({ error: { code: 'ACTION_FORBIDDEN', message: 'denied' } }, 403));
  await assert.rejects(forbidden.api.listGrantAudit(doc), { status: 403, code: 'ACTION_FORBIDDEN' });
});

test('grant and revoke write the requested state for the exact document and account', async () => {
  const doc = 'c4cef122-e13a-4785-ae7e-bb6fed103042';
  const user = '902c4076-1edb-438a-af9e-237c9b82d0e6';
  const { api, requests } = makeApi(async (request) => jsonResponse({ data: JSON.parse(request.jsonBody) }));
  await api.setDocumentGrant(doc, user, 'MANAGE_GRANTS', true);
  await api.setDocumentGrant(doc, user, 'MANAGE_GRANTS', false);
  assert.deepEqual(requests.map((request) => request.method), ['PUT', 'PUT']);
  assert.ok(requests.every((request) =>
    request.url === 'https://example.test/api/v1/admin/documents/' + doc + '/grants/' + user + '/MANAGE_GRANTS' &&
      request.token === 'token-1'));
  assert.deepEqual(requests.map((request) => JSON.parse(request.jsonBody)), [{ active: true }, { active: false }]);

  await assert.rejects(api.setDocumentGrant('../other', user, 'MANAGE_GRANTS', true), /UUID/);
  await assert.rejects(api.setDocumentGrant(doc, user + '\n', 'MANAGE_GRANTS', true), /UUID/);
  assert.equal(requests.length, 2);
});

test('a grant denied by the service is sent once and a mismatched success is rejected', async () => {
  const doc = 'c4cef122-e13a-4785-ae7e-bb6fed103042';
  const user = '902c4076-1edb-438a-af9e-237c9b82d0e6';
  const denied = makeApi(async () => jsonResponse({ error: { code: 'FORBIDDEN', message: 'denied' } }, 403));
  await assert.rejects(denied.api.setDocumentGrant(doc, user, 'REVIEW', true), { status: 403, code: 'FORBIDDEN' });
  assert.equal(denied.requests.length, 1);

  const mismatch = makeApi(async () => jsonResponse({ data: { active: false } }));
  await assert.rejects(mismatch.api.setDocumentGrant(doc, user, 'VIEW', true), { code: 'INVALID_RESPONSE' });
});

test('creating a document returns the new version context', async () => {
  const { api } = makeApi(async () => jsonResponse({
    requestId: 'r2',
    data: { documentId: 'doc-1', versionId: 'ver-1', versionNo: 1, revision: 1, status: 'DRAFT' }
  }, 201));
  const created = await api.createDocument('tpl-1');
  assert.deepEqual(created, {
    documentId: 'doc-1', versionId: 'ver-1', versionNo: 1, revision: 1, status: 'DRAFT'
  });
});

test('saving a draft sends expectedRevision and maps 409 to a revision conflict', async () => {
  const { api, requests } = makeApi(async () => jsonResponse({
    requestId: 'r3', error: { code: 'REVISION_CONFLICT', message: '版本已更新' }
  }, 409));
  await assert.rejects(
    api.saveDraft('doc-1', 'ver-1', { factText: '事实', expectedRevision: 3 }),
    (error) => {
      assert.equal(error.status, 409);
      assert.equal(error.name, 'DraftSaveFailure');
      return true;
    }
  );
  assert.equal(requests[0].method, 'PATCH');
  assert.equal(requests[0].url, 'https://example.test/api/v1/documents/doc-1/versions/ver-1/draft');
  assert.deepEqual(JSON.parse(requests[0].jsonBody), { factText: '事实', expectedRevision: 3 });
});

test('a successful draft save returns the new revision', async () => {
  const { api } = makeApi(async () => jsonResponse({
    requestId: 'r4', data: { revision: 4, status: 'DRAFT' }
  }));
  const saved = await api.saveDraft('doc-1', 'ver-1', { factText: '事实', expectedRevision: 3 });
  assert.deepEqual(saved, { revision: 4, status: 'DRAFT' });
});

test('validation returns missing fields and conflicts for display', async () => {
  const { api } = makeApi(async () => jsonResponse({
    requestId: 'r5',
    data: {
      valid: false,
      issues: [{ code: 'plaintiffName', kind: 'MISSING', message: '缺少原告姓名' }],
      revision: 3
    }
  }));
  const result = await api.validate('doc-1', 'ver-1', 3);
  assert.equal(result.valid, false);
  assert.equal(result.issues[0].code, 'plaintiffName');
  assert.equal(result.revision, 3);
});

test('confirmation returns the immutable snapshot id', async () => {
  const { api, requests } = makeApi(async () => jsonResponse({
    requestId: 'r6', data: { snapshotId: 'snap-1', status: 'CONFIRMED', revision: 4 }
  }));
  const result = await api.confirm('doc-1', 'ver-1', 3);
  assert.equal(result.snapshotId, 'snap-1');
  assert.equal(result.revision, 4);
  assert.equal(requests[0].method, 'POST');
  assert.equal(requests[0].url, 'https://example.test/api/v1/documents/doc-1/versions/ver-1/confirmations');
});

test('generation requests carry an idempotency key and the snapshot', async () => {
  const { api, requests } = makeApi(async () => jsonResponse({ requestId: 'r7', data: { taskId: 'task-1' } }, 202));
  const result = await api.createGenerationTask('doc-1', 'ver-1',
    { snapshotId: 'snap-1', reviewerId: 'reviewer-1' }, 'idem-key-1');
  assert.equal(result.taskId, 'task-1');
  assert.equal(requests[0].method, 'POST');
  assert.equal(requests[0].idempotencyKey, 'idem-key-1');
  assert.equal(requests[0].url, 'https://example.test/api/v1/documents/doc-1/versions/ver-1/generation-tasks');
});

test('task status is read back from the ai-tasks endpoint', async () => {
  const { api } = makeApi(async () => jsonResponse({
    requestId: 'r8', data: { taskId: 'task-1', status: 'FAILED', failureCode: 'MODEL_ERROR' }
  }));
  const status = await api.getTaskStatus('task-1');
  assert.equal(status.status, 'FAILED');
  assert.equal(status.failureCode, 'MODEL_ERROR');
});

test('generation validation 422 is mapped to a terminal failed task', async () => {
  const { api } = makeApi(async () => jsonResponse({
    requestId: 'r8-invalid',
    error: { code: 'RESULT_VALIDATION_FAILED', message: 'Generated content does not satisfy the bound template' }
  }, 422));

  assert.deepEqual(await api.getTaskStatus('task-1'), {
    status: 'FAILED', failureCode: 'RESULT_VALIDATION_FAILED'
  });
});

test('a 401 during a business call is surfaced as an API failure', async () => {
  const { api } = makeApi(async () => jsonResponse({
    requestId: 'r9', error: { code: 'UNAUTHORIZED', message: '会话失效' }
  }, 401));
  await assert.rejects(api.listDocuments(), (error) => {
    assert.equal(error.status, 401);
    assert.equal(error.code, 'UNAUTHORIZED');
    return true;
  });
});

test('session restoration verifies the stored token through /me', async () => {
  const { api, requests } = makeApi(async () => jsonResponse({
    requestId: 'r10', data: { userId: 'user-1', roles: ['DRAFTER'] }
  }));
  await api.getMe();
  assert.equal(requests[0].method, 'GET');
  assert.equal(requests[0].url, 'https://example.test/api/v1/me');
  assert.equal(requests[0].token, 'token-1');
});

test('a rejected restored token is reported as a 401 failure', async () => {
  const { api } = makeApi(async () => jsonResponse({
    requestId: 'r11', error: { code: 'UNAUTHENTICATED', message: 'Authentication required' }
  }, 401));
  await assert.rejects(api.getMe(), (error) => {
    assert.equal(error.status, 401);
    assert.equal(error.code, 'UNAUTHENTICATED');
    return true;
  });
});

test('a draft patch omits untouched fields and replaces the whole element set', async () => {
  const { api, requests } = makeApi(async () => jsonResponse({
    requestId: 'r12', data: { revision: 4, status: 'DRAFT' }
  }));
  await api.patchDraft('doc-1', 'ver-1', {
    elements: [{ code: 'plaintiffName', value: '张三', sourceKind: 'MANUAL', pending: false }]
  }, 3);
  const body = JSON.parse(requests[0].jsonBody);
  assert.equal(body.expectedRevision, 3);
  assert.equal(body.factText, undefined);
  assert.equal(body.manualBody, undefined);
  assert.equal(body.elements.length, 1);
  assert.equal(body.elements[0].code, 'plaintiffName');
});

test('an explicit null manualBody is preserved instead of being dropped', async () => {
  const { api, requests } = makeApi(async () => jsonResponse({
    requestId: 'r13', data: { revision: 4, status: 'DRAFT' }
  }));
  await api.patchDraft('doc-1', 'ver-1', { manualBody: null }, 3);
  const body = JSON.parse(requests[0].jsonBody);
  assert.equal(body.manualBody, null);
  assert.equal('factText' in body, false);
});

test('a patch conflict still maps to a revision conflict without overwriting locally', async () => {
  const { api } = makeApi(async () => jsonResponse({
    requestId: 'r14', error: { code: 'REVISION_CONFLICT', message: '版本已更新' }
  }, 409));
  await assert.rejects(
    api.patchDraft('doc-1', 'ver-1', { elements: [] }, 3),
    (error) => {
      assert.equal(error.status, 409);
      assert.equal(error.name, 'DraftSaveFailure');
      return true;
    }
  );
});

test('forwards the V3 review contract only when the result includes a ledger', async () => {
  const fixture = JSON.parse(await readFile(new URL('fixtures/d01-ledger-review.json', import.meta.url), 'utf8'));
  const { review } = fixture;
  const { api } = makeApi(async (_, index) => jsonResponse({ data: { status: 'SUCCEEDED', result: {
    sourceRevision: 4, elements: [], courtPrefillElements: review.candidates, sourceFacts: review.facts,
    coverage: review.coverage, derivedElements: review.derived, gaps: review.gaps, complete: true,
    ...(index === 1 ? { ledger: review.ledger, unusedEntities: review.unusedEntities, rejections: review.rejections } : {})
  } } }));
  assert.deepEqual(await api.getCourtExtractionReview('fake-task', 4), review);
  const { ledger, unusedEntities, rejections, ...legacy } = review;
  assert.deepEqual(await api.getCourtExtractionReview('fake-task', 4), legacy);
});

test('reports the reason when the court template does not match the extraction binding', async () => {
  const { api } = makeApi(async () => jsonResponse({
    data: { status: 'FAILED', failureCode: 'TEMPLATE_DIGEST_MISMATCH' }
  }));
  await assert.rejects(() => api.getCourtExtractionReview('fake-task', 4), {
    code: 'TEMPLATE_DIGEST_MISMATCH',
    message: '当前法院模板与要素提取配置不一致。请联系管理员核对模板版本，也可直接填写。'
  });
});
