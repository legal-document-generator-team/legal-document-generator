import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

async function loadModule(relativePath, replacements = {}) {
  let source = await readFile(
    new URL(relativePath, import.meta.url), 'utf8');
  for (const [from, to] of Object.entries(replacements)) {
    source = source.split(from).join(to);
  }
  const javascript = stripTypeScriptTypes(source, { mode: 'strip' });
  const url = `data:text/javascript;base64,${Buffer.from(javascript).toString('base64')}`;
  return { module: await import(url), url };
}

const elementModule = await loadModule('../entry/src/main/ets/common/main/ElementReviewModel.ets');
const draftModule = await loadModule('../entry/src/main/ets/common/main/DraftEditSession.ets');
const gateModule = await loadModule('../entry/src/main/ets/common/main/DraftValidationGate.ets');
const confirmationModule = await loadModule('../entry/src/main/ets/common/main/ConfirmationCoordinator.ets');
const trackerModule = await loadModule('../entry/src/main/ets/common/main/GenerationTaskTracker.ets');
const sessionModule = await loadModule('../entry/src/main/ets/common/main/SessionRestorer.ets');
const viewModule = await loadModule('../entry/src/main/ets/common/main/MainFlowViewState.ets');

const contractsModule = await loadModule('../entry/src/main/ets/common/main/D01FlowContracts.ets', {
  "'./ElementReviewModel'": `'${elementModule.url}'`,
  "'./DraftEditSession'": `'${draftModule.url}'`,
  "'./DraftValidationGate'": `'${gateModule.url}'`,
  "'./ConfirmationCoordinator'": `'${confirmationModule.url}'`,
  "'./GenerationTaskTracker'": `'${trackerModule.url}'`,
  "'./SessionRestorer'": `'${sessionModule.url}'`
});

const caseReviewModule = await loadModule('../entry/src/main/ets/common/main/CaseFactReview.ets');
const flowModule = await loadModule('../entry/src/main/ets/common/main/D01FlowModel.ets', {
  "'./CaseFactReview'": `'${caseReviewModule.url}'`,
  "'./D01FlowContracts'": `'${contractsModule.url}'`,
  "'./DraftEditSession'": `'${draftModule.url}'`,
  "'./DraftValidationGate'": `'${gateModule.url}'`,
  "'./ConfirmationCoordinator'": `'${confirmationModule.url}'`,
  "'./GenerationTaskTracker'": `'${trackerModule.url}'`,
  "'./ElementReviewModel'": `'${elementModule.url}'`,
  "'./SessionRestorer'": `'${sessionModule.url}'`,
  "'./MainFlowViewState'": `'${viewModule.url}'`
});

const fakeModule = await loadModule('./fixtures/FakeD01Backend.ets', {
  "'../main/D01FlowContracts'": `'${contractsModule.url}'`,
  "'../main/ElementReviewModel'": `'${elementModule.url}'`,
  "'../main/DraftEditSession'": `'${draftModule.url}'`,
  "'../main/DraftValidationGate'": `'${gateModule.url}'`,
  "'../main/ConfirmationCoordinator'": `'${confirmationModule.url}'`,
  "'../main/GenerationTaskTracker'": `'${trackerModule.url}'`,
  "'../main/SessionRestorer'": `'${sessionModule.url}'`
});

const { D01FlowModel } = flowModule.module;
const { FakeD01Backend, FakeSessionContext, FakeToken, FakeTokenStorage } = fakeModule.module;

function createFlow(token, backend, manualReview) {
  const storage = new FakeTokenStorage(token);
  const context = new FakeSessionContext(token);
  let counter = 0;
  const model = new D01FlowModel({
    auth: backend,
    documents: backend,
    draft: backend,
    validation: backend,
    confirmation: backend,
    generation: backend,
    manualReview,
    storage: storage,
    sessionContext: context,
    templateVersionId: 'tpl-d01-v1',
    idempotencyKey: () => {
      counter += 1;
      return `idem-${counter}`;
    }
  });
  return { model, storage, context };
}

function setup() {
  const token = new FakeToken();
  const backend = new FakeD01Backend(token);
  const flow = createFlow(token, backend);
  return { token, backend, model: flow.model, storage: flow.storage, context: flow.context };
}

async function loginAndOpen(flow) {
  await flow.model.login('demo', 'demo123');
  await flow.model.openDocument('doc-d01-1', 'ver-d01-1');
}

test('login lists the seeded document and opens the draft', async () => {
  const flow = setup();
  assert.equal(flow.model.sessionState, 'unknown');
  await flow.model.login('demo', 'demo123');
  assert.equal(flow.model.sessionState, 'authenticated');
  assert.equal(flow.model.step, 'documents');
  assert.equal(flow.model.documents.length, 1);
  await flow.model.openDocument('doc-d01-1', 'ver-d01-1');
  assert.equal(flow.model.step, 'draft');
  assert.match(flow.model.draftText, /虚构示例/);
});

test('the wrong password is rejected without changing the session', async () => {
  const flow = setup();
  await assert.rejects(flow.model.login('demo', 'wrong'), /登录名或密码错误/);
  assert.equal(flow.model.sessionState, 'unknown');
  assert.equal(flow.model.step, 'login');
});

test('saving an edited draft advances to a saved state', async () => {
  const flow = setup();
  await loginAndOpen(flow);
  flow.model.editText('补充的虚构事实');
  assert.equal(flow.model.draftState, 'dirty');
  assert.equal(flow.model.canExtract, true);
  await flow.model.saveDraft();
  assert.equal(flow.model.draftState, 'saved');
});

test('extract auto-saves a dirty draft and marks unresolved fields pending', async () => {
  const flow = setup();
  await loginAndOpen(flow);
  flow.model.editText('补充的虚构事实');
  await flow.model.extract();
  assert.equal(flow.model.step, 'elements');
  assert.equal(flow.model.elements.length, 4);
  const facts = flow.model.elements.find((item) => item.code === 'facts');
  assert.equal(facts.pending, false);
  const party = flow.model.elements.find((item) => item.code === 'party');
  assert.equal(party.pending, true);
  assert.deepEqual(flow.model.pendingCodes.sort(), ['claim', 'evidence', 'party']);
});

test('reopening a draft can resume review of its saved elements', async () => {
  const flow = setup();
  await loginAndOpen(flow);
  await flow.model.extract();
  flow.model.setElement('party', '虚构当事人');
  await flow.model.saveElements();
  await flow.model.openDocument('doc-d01-1', 'ver-d01-1');

  flow.model.editText('尚未保存的虚构事实');
  flow.model.resumeElementReview();
  assert.equal(flow.model.step, 'draft');

  await flow.model.openDocument('doc-d01-1', 'ver-d01-1');
  flow.model.resumeElementReview();
  assert.equal(flow.model.step, 'elements');
  assert.equal(flow.model.elements.find((element) => element.code === 'party').value, '虚构当事人');
});

test('validation reports missing fields and blocks confirmation', async () => {
  const flow = setup();
  await loginAndOpen(flow);
  await flow.model.extract();
  await assert.rejects(flow.model.validate(), /校验未通过/);
  assert.equal(flow.model.validationState, 'invalid');
  assert.equal(flow.model.issues.length, 3);
  assert.equal(flow.model.canConfirm, false);
});

test('filling all elements passes validation and creates a confirmable snapshot', async () => {
  const flow = setup();
  await loginAndOpen(flow);
  await flow.model.extract();
  flow.model.setElement('party', '张某');
  flow.model.setElement('claim', '返还货款');
  flow.model.setElement('evidence', '合同与转账记录');
  await flow.model.validate();
  assert.equal(flow.model.validationState, 'valid');
  assert.equal(flow.model.canConfirm, true);
  await flow.model.confirm();
  assert.match(flow.model.snapshotId, /^snap-d01-/);
  assert.equal(flow.model.reviewers.length, 1);
  assert.equal(flow.model.selectedReviewerId, '');
  assert.equal(flow.model.canGenerate, false);
  flow.model.selectReviewer(flow.model.reviewers[0].reviewerId);
  assert.equal(flow.model.selectedReviewerId, 'reviewer-1');
  assert.equal(flow.model.canGenerate, true);
});

test('repeating confirmation reuses the snapshot without a second request', async () => {
  const flow = setup();
  await loginAndOpen(flow);
  await flow.model.extract();
  flow.model.setElement('party', '张某');
  flow.model.setElement('claim', '返还货款');
  flow.model.setElement('evidence', '合同与转账记录');
  await flow.model.validate();
  await flow.model.confirm();
  const first = flow.model.snapshotId;
  await flow.model.confirm();
  assert.equal(flow.model.snapshotId, first);
  assert.equal(flow.backend.confirmCalls, 1);
});

test('manual form keeps saved values, avoids duplicate writes and reads back an uncertain submission', async () => {
  const token = new FakeToken();
  const backend = new FakeD01Backend(token);
  const loadDocument = backend.loadDocument.bind(backend);
  const saveElements = backend.saveElements.bind(backend);
  let writes = 0;
  let submission;
  backend.loadDocument = async (...args) => {
    const draft = await loadDocument(...args);
    if (submission) return { ...draft, templateVersionId: 'tpl-d01-v1', status: 'PENDING_REVIEW',
      revision: submission.expectedRevision + 1, reviewTaskId: 'review-task-1' };
    return { ...draft, templateVersionId: 'tpl-d01-v1',
      elements: [{ code: 'facts', value: '已保存的虚构事实', source: { kind: 'INPUT' } }] };
  };
  backend.saveElements = async (...args) => {
    writes++;
    if (writes === 1) throw new Error('write failed');
    return saveElements(...args);
  };
  const review = {
    async readFormFields() {
      return { templateVersionId: 'tpl-d01-v1',
        fields: ['party', 'claim', 'facts', 'evidence'].map(code => ({ code, required: true })) };
    },
    async submitForReview(doc, version, request) {
      assert.deepEqual([doc, version], ['doc-d01-1', 'ver-d01-1']);
      submission = request;
      throw new Error('acknowledgement lost');
    }
  };
  const flow = createFlow(token, backend, review);
  await loginAndOpen(flow);
  await flow.model.openManualForm();
  assert.equal(flow.model.elements.find(e => e.code === 'facts').value, '已保存的虚构事实');
  flow.model.setElement('party', '虚构当事人');
  flow.model.setElement('claim', '虚构诉请');
  flow.model.setElement('evidence', '虚构证据');
  await assert.rejects(flow.model.saveElements(), /write failed/);
  assert.equal(flow.model.elements.find(e => e.code === 'party').value, '虚构当事人');
  await flow.model.saveElements();
  await flow.model.validate();
  assert.equal(writes, 2);
  await flow.model.confirm();
  assert.equal(flow.model.canSubmitReview, false);
  flow.model.selectReviewer('reviewer-1');
  assert.equal(flow.model.canSubmitReview, true);
  await assert.rejects(flow.model.submitReview(), /已进入审核流程/);
  assert.equal(submission.reviewerId, 'reviewer-1');
  assert.ok(submission.snapshotId.startsWith('snap-d01-'));
  assert.equal(flow.model.step, 'done');
  assert.equal(flow.model.reviewTaskId, 'review-task-1');
  assert.equal(flow.model.canSubmitReview, false);
});

test('generation succeeds after two status polls', async () => {
  const flow = setup();
  await loginAndOpen(flow);
  await flow.model.extract();
  flow.model.setElement('party', '张某');
  flow.model.setElement('claim', '返还货款');
  flow.model.setElement('evidence', '合同与转账记录');
  await flow.model.validate();
  await flow.model.confirm();
  flow.model.selectReviewer(flow.model.reviewers[0].reviewerId);
  await flow.model.generate();
  assert.equal(flow.model.step, 'generating');
  assert.equal(flow.model.generationState, 'queued');
  await flow.model.pollGeneration();
  assert.equal(flow.model.generationState, 'running');
  await flow.model.pollGeneration();
  assert.equal(flow.model.generationState, 'succeeded');
  assert.equal(flow.model.step, 'done');
});

test('a failed generation can be retried and then succeeds', async () => {
  const flow = setup();
  await loginAndOpen(flow);
  await flow.model.extract();
  flow.model.setElement('party', '张某');
  flow.model.setElement('claim', '返还货款');
  flow.model.setElement('evidence', '合同与转账记录');
  await flow.model.validate();
  await flow.model.confirm();
  flow.model.selectReviewer(flow.model.reviewers[0].reviewerId);
  await flow.model.generate();
  flow.backend.failNextGeneration();
  await flow.model.pollGeneration();
  await flow.model.pollGeneration();
  assert.equal(flow.model.generationState, 'failed');
  assert.equal(flow.model.generationFailureCode, 'SIMULATED_MODEL_ERROR');
  assert.equal(flow.model.canRetry, true);
  await flow.model.retryGeneration();
  assert.equal(flow.model.step, 'generating');
  await flow.model.pollGeneration();
  await flow.model.pollGeneration();
  assert.equal(flow.model.generationState, 'succeeded');
  assert.equal(flow.model.step, 'done');
});

test('a stored token restores the session for a new model instance', async () => {
  const flow = setup();
  await flow.model.login('demo', 'demo123');
  const second = createFlow(flow.token, flow.backend);
  await second.model.restore();
  assert.equal(second.model.sessionState, 'authenticated');
  assert.equal(second.model.step, 'documents');
  assert.equal(second.model.documents.length, 1);
});

test('logout clears the session and a new model restores anonymously', async () => {
  const flow = setup();
  await flow.model.login('demo', 'demo123');
  await flow.model.logout();
  assert.equal(flow.model.sessionState, 'anonymous');
  assert.equal(flow.model.step, 'login');
  const second = createFlow(flow.token, flow.backend);
  await second.model.restore();
  assert.equal(second.model.sessionState, 'anonymous');
});

test('an unknown document cannot be opened', async () => {
  const flow = setup();
  await flow.model.login('demo', 'demo123');
  await assert.rejects(flow.model.openDocument('missing', 'ver'), /未找到/);
});

test('creating a document adds it to the list and opens it', async () => {
  const flow = setup();
  await flow.model.login('demo', 'demo123');
  await flow.model.createDocument();
  assert.equal(flow.model.documents.length, 2);
  assert.equal(flow.model.step, 'draft');
  assert.match(flow.model.currentDocument.label, /新建/);
});

test('create forwards the selected type and the court editor requires both D01 and a court template', async () => {
  const flow = setup();
  const realCreate = flow.backend.createDocument.bind(flow.backend);
  const realLoad = flow.backend.loadDocument.bind(flow.backend);
  flow.backend.createDocument = async (template, title, type) => {
    assert.equal(template, 'tpl-d01-v1');
    assert.equal(title, '示例');
    const created = await realCreate(template);
    return { ...created, documentType: type, title };
  };
  flow.backend.loadDocument = async (...args) => ({ ...await realLoad(...args), courtForm: true });
  await flow.model.login('demo', 'demo123');
  for (const [type, courtForm] of [['D01', true], ['D09', false], ['D10', false]]) {
    await flow.model.createDocument('tpl-d01-v1', '示例', type);
    assert.equal(flow.model.currentDocument.documentType, type);
    assert.equal(flow.model.currentDocument.courtForm, courtForm);
  }
});

for (const type of ['D09', 'D10']) {
  test(type + ' adoption preserves saved fields and the supplemental note when reopening', async () => {
    const token = new FakeToken();
    const backend = new FakeD01Backend(token);
    const load = backend.loadDocument.bind(backend);
    let seedFirstOpen = true;
    backend.loadDocument = async (...args) => {
      const draft = await load(...args);
      const seeded = seedFirstOpen ? [
        { code: 'party', value: '手填的虚构当事人', source: { kind: 'MANUAL' } },
        { code: 'facts', value: '已保存的手填约定。', source: { kind: 'MANUAL' } }
      ] : draft.elements;
      seedFirstOpen = false;
      return { ...draft, templateVersionId: 'tpl-d01-v1', elements: seeded, documentType: type };
    };
    const fields = ['party', 'claim', 'facts', 'evidence'].map(code => ({ code, required: code !== 'evidence' }));
    const flow = createFlow(token, backend, {
      async readFormFields() { return { templateVersionId: 'tpl-d01-v1', fields }; }
    });
    await loginAndOpen(flow);
    assert.equal(flow.model.step, 'draft');
    const revision = flow.model.caseRevision;
    const rows = [
      { id: 'candidate:party', path: 'party', action: 'apply', value: '模型候选当事人' },
      { id: 'candidate:claim', path: 'claim', action: 'apply', value: '交货后验收' },
      { id: 'fact:1', path: 'facts', action: 'supplement', value: '已保存的手填约定。' },
      { id: 'fact:2', path: 'facts', action: 'supplement', value: '交接时双方核对照片。' }
    ];
    await flow.model.adoptCaseRows(revision, rows);
    assert.equal(flow.model.step, 'elements');
    assert.ok(flow.model.caseRevision > revision);
    assert.equal(flow.model.snapshotId, '');
    const written = await backend.loadDocument('doc-d01-1', 'ver-d01-1');
    assert.deepEqual(written.elements.find(item => item.code === 'facts'), {
      code: 'facts', value: '已保存的手填约定。\n交接时双方核对照片。', source: { kind: 'MANUAL' }
    });
    await flow.model.openDocument('doc-d01-1', 'ver-d01-1');
    assert.equal(flow.model.elements.find(item => item.code === 'party').value, '手填的虚构当事人');
    assert.equal(flow.model.elements.find(item => item.code === 'claim').value, '交货后验收');
    assert.match(flow.model.elements.find(item => item.code === 'facts').value, /核对照片/);
    await assert.rejects(flow.model.adoptCaseRows(revision, rows), /草稿内容已变动/);
  });
}
