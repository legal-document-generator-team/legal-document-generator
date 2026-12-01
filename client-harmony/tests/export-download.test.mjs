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

function docxResponse(overrides = {}) {
  const bytes = new Uint8Array([0x50, 0x4b, 0x03, 0x04]).buffer;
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

test('a JSON body with 200 status is rejected instead of being saved', async () => {
  const gateway = makeGateway(async () => ({
    bytes: new TextEncoder().encode('{"error":{"code":"X"}}').buffer,
    contentType: 'application/json',
    contentDisposition: '',
    contentLength: 0
  }));
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();
  assert.equal(download.stage, 'failed');
  assert.match(download.error, /DOCX/);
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

test('a byte count that disagrees with Content-Length is treated as truncated', async () => {
  const gateway = makeGateway(async () => docxResponse({ contentLength: 99 }));
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();
  assert.equal(download.stage, 'failed');
  assert.match(download.error, /Content-Length/);
});

test('an empty body is rejected', async () => {
  const gateway = makeGateway(async () => docxResponse({
    bytes: new ArrayBuffer(0),
    contentLength: 0
  }));
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();
  assert.equal(download.stage, 'failed');
});

test('a transport error is recorded without any saved file', async () => {
  const gateway = makeGateway(async () => { throw new ExportFailure('NETWORK', '连接中断'); });
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();
  assert.equal(download.stage, 'failed');
  assert.match(download.error, /连接中断/);
});

test('saving transitions to saved and opening transitions to opened', async () => {
  const gateway = makeGateway(async () => docxResponse());
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();

  let saved = null;
  const saver = { async save(filename, bytes) { saved = { filename, size: bytes.byteLength }; } };
  await download.save(saver);
  assert.equal(download.stage, 'saved');
  assert.deepEqual(saved, { filename: 'D01-v3.docx', size: 4 });

  let opened = '';
  const opener = { async open(filename) { opened = filename; } };
  await download.open(opener);
  assert.equal(download.stage, 'opened');
  assert.equal(opened, 'D01-v3.docx');
});

test('a save failure is not reported as saved and cannot be opened', async () => {
  const gateway = makeGateway(async () => docxResponse());
  const download = new ExportDownload(gateway, 'doc-1', 'ver-1');
  await download.download();
  await download.save({ async save() { throw new Error('没有写入权限'); } });
  assert.equal(download.stage, 'failed');
  await assert.rejects(download.open({ async open() {} }), /尚未保存/);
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
