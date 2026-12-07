import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const sourceDirectory = new URL('../entry/src/main/ets/common/main/', import.meta.url);
const moduleUrl = (source) => 'data:text/javascript;base64,' +
  Buffer.from(stripTypeScriptTypes(source, { mode: 'strip' })).toString('base64');
const draftUrl = moduleUrl(await readFile(new URL('CourtFormDraft.ets', sourceDirectory), 'utf8'));
const source = await readFile(new URL('CourtFormPrefill.ets', sourceDirectory), 'utf8');
const { adoptCourtPrefill, courtPrefill } = await import(moduleUrl(source.replace("'./CourtFormDraft'", JSON.stringify(draftUrl))));

const fields = [
  { path: 'parties.plaintiff.*.name', label: '姓名或名称', type: 'TEXT' },
  { path: 'parties.defendant.*.name', label: '姓名或名称', type: 'TEXT' },
  { path: 'claims.principal.amount', label: '尚欠本金', type: 'AMOUNT' },
  { path: 'claims.principal.asOfDate', label: '本金计算截止日期', type: 'DATE' },
  { path: 'facts.loan.agreedAmount', label: '约定借款金额', type: 'AMOUNT' },
];
const emptyParties = [
  { path: 'parties.plaintiff.0.id', value: 'plaintiff-1' },
  { path: 'parties.defendant.0.id', value: 'defendant-1' },
];

function quoted(text, code, value) {
  const startUtf16 = text.indexOf(value);
  return { code, value, source: { kind: 'INPUT', startUtf16, endUtf16: startUtf16 + value.length } };
}

test('court prefill parses exact UTF-16 quotations and applies the chosen subset without overwriting manual values', () => {
  const text = '📄原告虚构甲向被告虚构乙提供借款，双方约定5万元，截至2026年12月1日尚欠本金3万元。';
  const candidates = [
    quoted(text, 'parties.plaintiff.0.name', '虚构甲'),
    quoted(text, 'parties.defendant.0.name', '虚构乙'),
    quoted(text, 'claims.principal.amount', '3万元'),
    quoted(text, 'claims.principal.asOfDate', '2026年12月1日'),
    quoted(text, 'facts.loan.agreedAmount', '5万元'),
  ];
  const inputs = [...emptyParties, { path: 'parties.defendant.0.name', value: '手填名称' }];
  const result = courtPrefill(fields, inputs, text, candidates);
  assert.deepEqual(result.map(({value}) => value), ['虚构甲', '虚构乙', '30000', '2026-12-01', '50000']);
  assert.equal(result[1].current, '手填名称');
  assert.match(result[2].context, /尚欠本金3万元/);
  const values = Object.fromEntries(adoptCourtPrefill(inputs, result, result.slice(0, 4).map(({path}) => path))
    .map(({path, value}) => [path, value]));
  assert.equal(values['parties.plaintiff.0.name'], '虚构甲');
  assert.equal(values['parties.defendant.0.name'], '手填名称');
  assert.equal(values['claims.principal.amount'], '30000');
  assert.equal(values['facts.loan.agreedAmount'], undefined);
});

test('court prefill rejects unsupported values, stale quotes, and guesses about multiple parties', () => {
  const text = '原告虚构甲、虚构丙。还款后大约欠3万多，日期为2026年2月30日。';
  const wrongQuote = quoted(text, 'facts.loan.agreedAmount', '3万多');
  wrongQuote.source.startUtf16--;
  const result = courtPrefill(fields, [...emptyParties, { path: 'parties.plaintiff.1.id', value: 'p2' }], text, [
    quoted(text, 'parties.plaintiff.0.name', '虚构甲'),
    quoted(text, 'claims.principal.amount', '3万多'),
    quoted(text, 'claims.principal.asOfDate', '2026年2月30日'),
    wrongQuote,
  ]);
  assert.deepEqual(result, []);
});

test('court prefill keeps string precision for large currency amounts', () => {
  const text = '尚欠本金人民币9,007,199,254,740,993.17元。';
  const result = courtPrefill(fields, emptyParties, text, [
    quoted(text, 'claims.principal.amount', '人民币9,007,199,254,740,993.17元'),
  ]);
  assert.equal(result[0].value, '9007199254740993.17');
});
