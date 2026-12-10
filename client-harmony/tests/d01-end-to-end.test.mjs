import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

// Re-runnable fictional D01 case: login → draft save → extract/confirm → generate →
// review-passed export → download → save → open. All data is fictional; the review
// step is represented by a mock approved version because review is a server concern.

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
const exportModule = await loadModule('../entry/src/main/ets/common/main/ExportDownload.ets');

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
const { ExportDownload, DOCX_CONTENT_TYPE } = exportModule.module;

function createFlow() {
  const token = new FakeToken();
  const backend = new FakeD01Backend(token);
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
    storage: storage,
    sessionContext: context,
    templateVersionId: 'tpl-d01-v1',
    idempotencyKey: () => {
      counter += 1;
      return `idem-${counter}`;
    }
  });
  return { model, backend, storage, context };
}

test('fictional D01 case covers login, save, extract, confirm, generate, download, save and open', async () => {
  const { model } = createFlow();

  // 1. 登录（虚构账号）
  await model.login('demo', 'demo123');
  assert.equal(model.sessionState, 'authenticated');

  // 2. 打开种子文书并录入虚构事实
  await model.openDocument('doc-d01-1', 'ver-d01-1');
  model.editText('原告张三与被告李四系虚构当事人，因虚构借款合同发生争议。');
  await model.saveDraft();
  assert.equal(model.draftState, 'saved');

  // 3. 提取候选要素并人工补齐缺失项
  await model.extract();
  assert.equal(model.step, 'elements');
  model.setElement('party', '张三');
  model.setElement('claim', '返还虚构借款');
  model.setElement('evidence', '虚构借条一份');
  await model.saveElements();

  // 4. 校验通过
  await model.validate();
  assert.equal(model.validationState, 'valid');
  assert.equal(model.canConfirm, true);

  // 5. 确认不可变快照
  await model.confirm();
  assert.notEqual(model.snapshotId, '');

  // 6. 提交生成任务并轮询（虚构模型可能先返回 running）
  model.selectReviewer(model.reviewers[0].reviewerId);
  await model.generate();
  for (let i = 0; i < 5 && model.generationState !== 'succeeded'; i += 1) {
    await model.pollGeneration();
  }
  assert.equal(model.generationState, 'succeeded');

  // 7. 审核通过（服务端职责）：客户端以"指定通过版本"为下载目标
  const approvedVersionId = 'ver-approved-1';

  // 8. 下载指定通过版本 DOCX
  const docxBytes = new Uint8Array([0x50, 0x4b, 0x03, 0x04]).buffer;
  const exportRequests = [];
  const gateway = {
    async downloadExport(documentId, versionId) {
      exportRequests.push({ documentId, versionId });
      return {
        bytes: docxBytes,
        contentType: DOCX_CONTENT_TYPE,
        contentDisposition: 'attachment; filename="D01-v1.docx"',
        contentLength: docxBytes.byteLength
      };
    }
  };
  const download = new ExportDownload(gateway, 'doc-d01-1', approvedVersionId);
  await download.download();
  assert.equal(download.stage, 'downloaded');
  assert.equal(download.filename, 'D01-v1.docx');
  assert.equal(download.byteLength, 4);
  assert.deepEqual(exportRequests, [{ documentId: 'doc-d01-1', versionId: 'ver-approved-1' }]);

  // 9. 系统保存（mock 替代原生 picker 与文件写入）
  let saved = null;
  await download.save({
    async save(filename, bytes) {
      saved = { filename, size: bytes.byteLength };
    }
  });
  assert.equal(download.stage, 'saved');
  assert.deepEqual(saved, { filename: 'D01-v1.docx', size: 4 });

  // 10. 系统打开（mock 替代文档应用）
  let opened = '';
  await download.open({
    async open(filename) {
      opened = filename;
    }
  });
  assert.equal(download.stage, 'opened');
  assert.equal(opened, 'D01-v1.docx');
});

test('the same fictional case rejects an export that is not a complete DOCX', async () => {
  const gateway = {
    async downloadExport() {
      return {
        bytes: new TextEncoder().encode('{"error":{"code":"ILLEGAL_STATE"}}').buffer,
        contentType: 'application/json',
        contentDisposition: '',
        contentLength: 0
      };
    }
  };
  const download = new ExportDownload(gateway, 'doc-d01-1', 'ver-approved-1');
  await download.download();
  assert.equal(download.stage, 'failed');
  assert.match(download.error, /不是 DOCX/);
  await assert.rejects(download.save({ async save() {} }), /尚未取得完整 DOCX/);
});
