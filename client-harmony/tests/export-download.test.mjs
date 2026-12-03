import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const source = await readFile(
  new URL('../entry/src/main/ets/common/main/ExportDownload.ets', import.meta.url), 'utf8');
const javascript = stripTypeScriptTypes(source, { mode: 'strip' });
const moduleUrl = `data:text/javascript;base64,${Buffer.from(javascript).toString('base64')}`;
const {
  ExportDownload,
  ExportFailure,
  parseAttachmentFilename,
  isValidExportFilename,
  DOCX_CONTENT_TYPE
} = await import(moduleUrl);

function docxBytes(size = 4) {
  return new Uint8Array(size).buffer;
}

function docxResponse(overrides = {}) {
  const bytes = docxBytes();
  return {
    bytes,
    contentType: DOCX_CONTENT_TYPE,
    contentDisposition: 'attachment; filename="D01-v3.docx"',
    contentLength: bytes.byteLength,
    ...overrides
  };
}

function makeGateway(handler) {
  const calls = [];
  return {
    calls,
    async downloadExport(documentId, versionId) {
      calls.push({ documentId, versionId });
      return handler(calls.length);
    }
  };
}

test('a complete DOCX response is accepted and recorded as downloaded', async () => {
  const gateway = makeGateway(async () => docxResponse());
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();
  assert.equal(download.stage, 'downloaded');
  assert.equal(download.filename, 'D01-v3.docx');
  assert.equal(download.byteLength, 4);
  assert.deepEqual(gateway.calls, [{ documentId: 'doc-1', versionId: 'ver-1' }]);
});

test('an empty response body is rejected', async () => {
  const gateway = makeGateway(async () => docxResponse({ bytes: new ArrayBuffer(0), contentLength: 0 }));
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();
  assert.equal(download.stage, 'failed');
  assert.match(download.error, /没有文件内容/);
});

test('a non-DOCX content type is rejected', async () => {
  const gateway = makeGateway(async () => docxResponse({ contentType: 'application/pdf' }));
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();
  assert.equal(download.stage, 'failed');
  assert.match(download.error, /不是 DOCX/);
});

test('a filename outside the frozen rule is rejected', async () => {
  const gateway = makeGateway(async () => docxResponse({
    contentDisposition: 'attachment; filename="arbitrary.docx"'
  }));
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();
  assert.equal(download.stage, 'failed');
  assert.match(download.error, /文件名/);
});

test('a missing Content-Length is not treated as a valid file', async () => {
  const gateway = makeGateway(async () => docxResponse({ contentLength: 0 }));
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();
  assert.equal(download.stage, 'failed');
  assert.match(download.error, /Content-Length/);
});

test('a Content-Length that disagrees with the body is treated as truncated', async () => {
  const gateway = makeGateway(async () => docxResponse({ contentLength: 99 }));
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();
  assert.equal(download.stage, 'failed');
  assert.match(download.error, /不一致/);
});

test('a JSON error body with 200 status is never saved as a file', async () => {
  const json = new TextEncoder().encode('{"requestId":"r","error":{"code":"ILLEGAL_STATE"}}').buffer;
  const gateway = makeGateway(async () => ({
    bytes: json,
    contentType: 'application/json',
    contentDisposition: '',
    contentLength: json.byteLength
  }));
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();
  assert.equal(download.stage, 'failed');
  assert.match(download.error, /不是 DOCX/);
});

test('a truncated body is rejected before it can be saved', async () => {
  const gateway = makeGateway(async () => docxResponse({ bytes: docxBytes(2), contentLength: 4 }));
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();
  assert.equal(download.stage, 'failed');
  await assert.rejects(download.save({ async save() {} }), /尚未取得完整 DOCX/);
});

test('a cancelled download stays cancelled even if the response arrives later', async () => {
  let complete;
  const pending = new Promise((resolve) => { complete = resolve; });
  const gateway = makeGateway(async () => pending);
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  const running = download.download();
  download.cancel();
  complete(docxResponse());
  await running;
  assert.equal(download.stage, 'failed');
  assert.match(download.error, /取消/);
  assert.equal(download.filename, '');
});

test('a save failure is recorded and the file cannot be opened', async () => {
  const gateway = makeGateway(async () => docxResponse());
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();
  await download.save({ async save() { throw new Error('没有写入权限'); } });
  assert.equal(download.stage, 'downloaded');
  assert.match(download.error, /写入权限/);
  await assert.rejects(download.open({ async open() {} }), /尚未保存/);
  await download.save({ async save() {} });
  assert.equal(download.stage, 'saved');
  assert.equal(download.error, '');
});

test('an open failure is recorded without claiming the file was opened', async () => {
  const gateway = makeGateway(async () => docxResponse());
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();
  await download.save({ async save() {} });
  assert.equal(download.stage, 'saved');
  await download.open({ async open() { throw new Error('没有可用的文档应用'); } });
  assert.equal(download.stage, 'saved');
  assert.match(download.error, /文档应用/);
  await download.open({ async open() {} });
  assert.equal(download.stage, 'opened');
  assert.equal(download.error, '');
});

test('saving or opening out of order is refused', async () => {
  const gateway = makeGateway(async () => docxResponse());
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await assert.rejects(download.save({ async save() {} }), /尚未取得完整 DOCX/);
  await download.download();
  await assert.rejects(download.open({ async open() {} }), /尚未保存/);
});

test('filename parsing and validation follow the fixed contract', () => {
  assert.equal(parseAttachmentFilename('attachment; filename="D01-v1.docx"'), 'D01-v1.docx');
  assert.equal(parseAttachmentFilename('attachment'), '');
  assert.equal(isValidExportFilename('D01-v1.docx'), true);
  assert.equal(isValidExportFilename('D01-v0.docx'), false);
  assert.equal(isValidExportFilename('D01-v1.doc'), false);
  assert.equal(isValidExportFilename('D02-v1.docx'), false);
});

test('an export failure keeps its machine-readable code', async () => {
  const gateway = makeGateway(async () => { throw new ExportFailure('NETWORK', '连接中断'); });
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();
  assert.equal(download.stage, 'failed');
  assert.match(download.error, /连接中断/);
});
