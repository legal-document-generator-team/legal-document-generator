import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const code = await readFile(new URL('../entry/src/main/ets/common/main/CaseFactReview.ets', import.meta.url), 'utf8');
const js = stripTypeScriptTypes(code, { mode: 'strip' });
const { contractFactRows, selectFactRow, appendCaseFacts, appendSelectedCaseFacts, caseProgress, pendingSourceRows,
  excerptWindows, excerptPieces, reviewDisplayValue } =
  await import(`data:text/javascript;base64,${Buffer.from(js).toString('base64')}`);

const source = '📄月租1700元。另称月租1800元。交接时双方共同核对照片。';
const quote = (text) => ({ quote: text, startUtf16: source.indexOf(text), endUtf16: source.indexOf(text) + text.length });
const sourced = (code, text, id) => {
  const span = quote(text);
  return { code, value: text, factIds: [id], source: { kind: 'INPUT', ...span } };
};
const review = {
  candidates: [], complete: true, derived: [], gaps: [], coverage: [],
  facts: [
    { id: 'f1', label: '租金', evidence: [quote('1700元')] },
    { id: 'f2', label: '另一租金', evidence: [quote('1800元')] },
    { id: 'f3', label: '核对照片', evidence: [quote('交接时双方共同核对照片。')] }
  ],
  conflicts: [{ path: 'rent', candidates: [sourced('rent', '1700元', 'f1'), sourced('rent', '1800元', 'f2')] }],
  unmappedFactIds: ['f3'],
  narrativePath: 'additionalTerms',
};
const fields = [{ code: 'rent', label: '月租', required: true }, { code: 'additionalTerms', required: false }];

test('renders party options in Chinese and prioritizes exact spans in one overlapping context', () => {
  const first = quote('1700元');
  const second = quote('1800元');
  const windows = excerptWindows(source, [quote('月租1700元。另称月租1800元。'), first, first, second]);
  assert.equal(windows.length, 1);
  assert.deepEqual(windows[0].highlights, [first, second]);
  assert.equal(excerptPieces(source, windows[0]).join(''), source);
  assert.equal(reviewDisplayValue('parties.defendant.0.kind', 'natural'), '自然人');
  assert.equal(reviewDisplayValue('parties.plaintiff.0.kind', 'organization'), '法人或非法人组织');
});

test('appends overlapping approved excerpts once without rewriting current text', () => {
  const rows = [{ evidence: [quote('月租1700元。另称月租1800元。')] }, { evidence: [quote('另称月租1800元。')] }];
  assert.equal(appendSelectedCaseFacts('  手填内容  ', rows, source), '  手填内容  \n月租1700元。另称月租1800元。');
});

test('conflicts show separately verified UTF-16 evidence and selecting a replacement keeps one choice', () => {
  const rows = contractFactRows(review, fields, [], source);
  assert.deepEqual(rows.map(row => row.action), ['choice', 'choice', 'supplement']);
  assert.deepEqual(rows.slice(0, 2).map(row => row.evidence[0].quote), ['1700元', '1800元']);
  const selected = selectFactRow(rows, selectFactRow(rows, [], rows[0], true), rows[1], true);
  assert.deepEqual(selected, [rows[1].id]);
  assert.equal(rows[2].path, 'additionalTerms');
});

test('invalid evidence, saved values, and pending raw facts are ineligible for adoption', () => {
  const invalid = { ...review, conflicts: undefined, pendingFactIds: ['f3'],
    candidates: [{ ...sourced('rent', '1700元', 'f1'), value: '900元' }] };
  const partialRows = contractFactRows(invalid, fields, [], source);
  assert.deepEqual(partialRows.map(row => row.action), ['view', 'view']);
  assert.equal(partialRows[1].group, '待匹配');
  assert.deepEqual(contractFactRows(review, fields, [{ code: 'rent', value: '当前人工填写' }], source)
    .map(row => row.action), ['view', 'view', 'supplement']);
});

test('append preserves manual text, does not duplicate lines, and keeps original ordering', () => {
  assert.equal(appendCaseFacts('人工条款', ['   人工条款   ', '核对照片。', '签署交割单。\n核对照片。']),
    '人工条款\n核对照片。\n签署交割单。');
});

test('incomplete progress exposes actual pending segments and unmatched work', () => {
  const span = quote('交接时双方共同核对照片。');
  const partial = { ...review, complete: false, pendingFactIds: ['f3'],
    coverage: [{ ...span, segmentId: 's3', status: 'PENDING' }] };
  assert.match(caseProgress({ running: false, phase: 'MAP', review: partial }), /1 段待核对.*1 条事实待匹配/);
  assert.equal(pendingSourceRows(partial, source)[0].value, span.quote);
});

test('keeps normalized contract suggestions tied to their verified original text', () => {
  const result = { ...review, conflicts: [], candidates: [], unmappedFactIds: [],
    derived: [{ code: 'rent', value: '1700', origin: 'DERIVED', basedOn: ['f1'] }] };
  const row = contractFactRows(result, fields, [], source).at(0);
  assert.equal(row.action, 'derived');
  assert.equal(row.value, '1700');
  assert.equal(row.evidence[0].quote, '1700元');
  assert.deepEqual(selectFactRow([row], [], row, true), [row.id]);
  assert.equal(contractFactRows(result, fields, [{ code: 'rent', value: '人工租金' }], source).at(0).action, 'view');
  assert.equal(contractFactRows({ ...result, facts: [] }, fields, [], source).at(0).action, 'fill');
});
