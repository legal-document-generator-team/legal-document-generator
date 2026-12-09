import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const sourceDirectory = new URL('../entry/src/main/ets/common/main/', import.meta.url);
const moduleUrl = (source) => 'data:text/javascript;base64,' +
  Buffer.from(stripTypeScriptTypes(source, { mode: 'strip' })).toString('base64');
const draftUrl = moduleUrl(await readFile(new URL('CourtFormDraft.ets', sourceDirectory), 'utf8'));
const source = await readFile(new URL('CourtFormPrefill.ets', sourceDirectory), 'utf8');
const { adoptCourtPrefill, courtPrefill, courtFactReview, courtGapReview, initiallySelectedCourtPrefill } =
  await import(moduleUrl(source.replace("'./CourtFormDraft'", JSON.stringify(draftUrl))));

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

test('uses a typed normalization from the server only for a verified source excerpt', () => {
  const text = '📄本金叁万元整，计算日为２０２６．１．１０。原约定4万元。';
  const candidates = [
    { ...quoted(text, 'claims.principal.amount', '叁万元整'), suggestedValue: '30000' },
    { ...quoted(text, 'claims.principal.asOfDate', '２０２６．１．１０'), suggestedValue: '2026-01-10' },
    { ...quoted(text, 'facts.loan.agreedAmount', '4万元'), suggestedValue: '50000' },
  ];
  const review = courtPrefill(fields, [], text, candidates);
  assert.deepEqual(review.map(({value}) => value), ['30000', '2026-01-10', '40000']);
  assert.match(review[0].context, /叁万元整/);
  assert.equal(courtPrefill(fields, [], text, [{ ...candidates[0], value: '伍万元整' }]).length, 0);
  assert.equal(courtPrefill(fields, [], text, [{ ...candidates[0], suggestedValue: '三万元' }])[0].canApply, false);
});

test('shows required and optional questions and applies a default only after explicit selection', () => {
  const guarantee = { path: 'facts.guarantee.signed', label: '是否签订保证合同', type: 'CHOICE',
    required: false, options: ['是', '否'] };
  const costs = { ...guarantee, path: 'claims.litigationCosts', label: '诉讼费用', required: true };
  const mediation = { ...guarantee, path: 'mediation.willingness', label: '调解意愿', options: ['是', '否', '暂不确定'] };
  const signDate = { path: 'facts.guarantee.signDate', label: '保证合同日期', type: 'DATE', required: true,
    options: [], when: guarantee.path, equalsValue: '是' };
  const template = [guarantee, costs, mediation, signDate];
  const gaps = [
    { path: guarantee.path, reason: 'CONFIRM_DEFAULT', defaultValue: '否', origin: 'DEFAULT' },
    { path: costs.path, reason: 'REQUIRED_MISSING', defaultValue: '否' },
    { path: mediation.path, reason: 'NOT_MENTIONED' },
  ];
  const review = courtGapReview(template, [], gaps);
  assert.deepEqual(review.questions, [
    { path: costs.path, label: costs.label, reason: 'REQUIRED_MISSING' },
    { path: mediation.path, label: mediation.label, reason: 'NOT_MENTIONED' },
  ]);
  assert.equal(review.defaults[0].kind, 'DEFAULT');
  assert.deepEqual(initiallySelectedCourtPrefill(review.defaults), []);
  assert.deepEqual(adoptCourtPrefill([], review.defaults, [], template), []);
  assert.deepEqual(adoptCourtPrefill([], review.defaults, [guarantee.path], template),
    [{ path: guarantee.path, value: '否' }]);
  const filled = [{ path: guarantee.path, value: '否' }];
  const checked = courtGapReview(template, filled, gaps.concat({ path: signDate.path, reason: 'REQUIRED_MISSING' }));
  assert.equal(checked.defaults.length, 0);
  assert.equal(checked.questions.some(({path}) => path === signDate.path), false);
});

test('requires a separate choice for a derived provision date and keeps the quoted evidence', () => {
  const text = '２０２６ 年 1 月 10 日借款，借款当天付清。';
  const field = { path: 'facts.provision.date', label: '借款提供日期', type: 'DATE' };
  const dateCandidate = quoted(text, field.path, '２０２６ 年 1 月 10 日');
  dateCandidate.factIds = ['f1', 'f2'];
  const facts = [
    { id: 'f1', label: '借款日', evidence: [{ quote: dateCandidate.value, ...dateCandidate.source }] },
    { id: 'f2', label: '支付', evidence: [{ quote: '借款当天', startUtf16: text.indexOf('借款当天'),
      endUtf16: text.indexOf('借款当天') + '借款当天'.length }] },
  ];
  const derived = [{ origin: 'DERIVED', rule: 'PROVISION_ON_LOAN_DATE', code: field.path,
    value: '2026-01-10', basedOn: ['f1', 'f2'] }];
  const reviewed = courtFactReview([field], [], text, [dateCandidate], facts, true, derived);
  assert.equal(reviewed[0].kind, 'DERIVED');
  assert.match(reviewed[0].context, /借款当天/);
  assert.deepEqual(initiallySelectedCourtPrefill(reviewed), []);
  assert.deepEqual(adoptCourtPrefill([], reviewed, [], [field]), []);
  assert.deepEqual(adoptCourtPrefill([], reviewed, [field.path], [field]), [{ path: field.path, value: '2026-01-10' }]);
  assert.equal(courtFactReview([field], [], text, [], facts, true,
    [{ ...derived[0], basedOn: ['unknown'] }]).some(({kind}) => kind === 'DERIVED'), false);
});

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
  assert.equal(result[1].canApply, false);
  assert.match(result[2].context, /尚欠本金3万元/);
  const values = Object.fromEntries(adoptCourtPrefill(inputs, result, result.slice(0, 4).map(({path}) => path))
    .map(({path, value}) => [path, value]));
  assert.equal(values['parties.plaintiff.0.name'], '虚构甲');
  assert.equal(values['parties.defendant.0.name'], '手填名称');
  assert.equal(values['claims.principal.amount'], '30000');
  assert.equal(values['facts.loan.agreedAmount'], undefined);
});

test('maps addresses for same-role parties only when their known names match the cited identity', () => {
  const text = '原告虚构甲，住所地为清和路12号。原告虚构乙，住所地为安平路28号。';
  const inputs = [...emptyParties, { path: 'parties.plaintiff.0.name', value: '虚构甲' },
    { path: 'parties.plaintiff.1.name', value: '虚构乙' }];
  const form = fields.concat([{ path: 'parties.plaintiff.*.domicile', label: '住所地', type: 'TEXT' }]);
  const models = [
    quoted(text, 'parties.plaintiff.0.name', '虚构甲'),
    quoted(text, 'parties.plaintiff.0.domicile', '清和路12号'),
    quoted(text, 'parties.plaintiff.1.name', '虚构乙'),
    quoted(text, 'parties.plaintiff.1.domicile', '安平路28号')
  ];
  const reviewed = courtPrefill(form, inputs, text, models);
  assert.equal(reviewed.find(({ path }) => path === 'parties.plaintiff.0.domicile').value, '清和路12号');
  assert.equal(reviewed.find(({ path }) => path === 'parties.plaintiff.1.domicile').value, '安平路28号');
  models[2] = quoted(text, 'parties.plaintiff.1.name', '虚构甲');
  assert.equal(courtPrefill(form, inputs, text, models).some(
    ({ path, canApply }) => path === 'parties.plaintiff.1.domicile' && canApply), false);
});

test('court prefill preserves unsupported excerpts without accepting stale quotes or changing ambiguous party rows', () => {
  const text = '原告虚构甲、虚构丙。还款后大约欠3万多，日期为2026年2月30日。';
  const wrongQuote = quoted(text, 'facts.loan.agreedAmount', '3万多');
  wrongQuote.source.startUtf16--;
  const result = courtPrefill(fields, [...emptyParties, { path: 'parties.plaintiff.1.id', value: 'p2' }], text, [
    quoted(text, 'parties.plaintiff.0.name', '虚构甲'),
    quoted(text, 'claims.principal.amount', '3万多'),
    quoted(text, 'claims.principal.asOfDate', '2026年2月30日'),
    wrongQuote,
  ]);
  assert.deepEqual(result.map(({ value, canApply }) => [value, canApply]),
    [['虚构甲', false], ['3万多', false], ['2026年2月30日', false]]);
});

test('court prefill maps cited addresses, spaced dates and declared choices while retaining unmatched facts', () => {
  const text = '原告住所地为虚构清河路12号。被告住所地为虚构平安路28号。'
    + '截至 2026 年 12 月 7 日尚欠本金25,000 元。不主张利息。对账保留了微信记录。';
  const form = fields.concat([
    { path: 'parties.plaintiff.*.domicile', label: '住所地', type: 'TEXT' },
    { path: 'parties.defendant.*.domicile', label: '住所地', type: 'TEXT' },
    { path: 'claims.interest.requested', label: '是否主张利息', type: 'CHOICE', options: ['是', '否'] },
    { path: 'claims.interest.amount', label: '利息金额', type: 'AMOUNT', when: 'claims.interest.requested',
      equalsValue: '是' },
  ]);
  const candidates = [
    quoted(text, 'parties.plaintiff.0.domicile', '虚构清河路12号'),
    quoted(text, 'parties.defendant.0.domicile', '虚构平安路28号'),
    quoted(text, 'claims.principal.asOfDate', '2026 年 12 月 7 日'),
    quoted(text, 'claims.principal.amount', '25,000 元'),
    { ...quoted(text, 'claims.interest.requested', '不主张利息'), suggestedValue: '否' },
    quoted(text, 'claims.interest.amount', '25,000 元'),
    quoted(text, '', '对账保留了微信记录'),
  ];
  const result = courtPrefill(form, emptyParties, text, candidates);
  const values = Object.fromEntries(adoptCourtPrefill(emptyParties, result, result.map(({ path }) => path), form)
    .map(({ path, value }) => [path, value]));
  assert.equal(values['parties.plaintiff.0.domicile'], '虚构清河路12号');
  assert.equal(values['parties.defendant.0.domicile'], '虚构平安路28号');
  assert.equal(values['claims.principal.asOfDate'], '2026-12-07');
  assert.equal(values['claims.principal.amount'], '25000');
  assert.equal(values['claims.interest.requested'], '否');
  assert.equal(values['claims.interest.amount'], undefined);
  assert.equal(result.at(-1).value, '对账保留了微信记录');
  assert.equal(result.at(-1).canApply, false);
  assert.equal(values[result.at(-1).path], undefined);
});

test('conflicting model values for one field stay in review with neither selected for import', () => {
  const text = '先写尚欠本金5万元，后写尚欠本金3万元。';
  const result = courtPrefill(fields, [], text, ['5万元', '3万元'].map(
    (value) => quoted(text, 'claims.principal.amount', value)));
  assert.equal(result.length, 2);
  assert.ok(result.every(({ canApply }) => !canApply));
});

test('review keeps the original evidence, explicitly appends unmatched facts, and never duplicates existing text', () => {
  const text = '虚构甲于2026 年 7 月 15 日归还本金5,000 元。原告住所地为示例市清和路12号。';
  const repayment = '虚构甲于2026 年 7 月 15 日归还本金5,000 元';
  const address = '示例市清和路12号';
  const form = fields.concat([
    { path: 'parties.plaintiff.*.domicile', label: '住所地', type: 'TEXT' },
    { path: 'facts.otherMatters', label: '其他需要说明的内容', type: 'TEXT' },
  ]);
  const evidence = (quote) => ({ quote, startUtf16: text.indexOf(quote), endUtf16: text.indexOf(quote) + quote.length });
  const facts = [
    { id: 'f1', label: '还款经过', evidence: [evidence(repayment)] },
    { id: 'f2', label: '住所', evidence: [evidence(address)] },
    { id: 'f3', label: '伪造摘录', evidence: [{ quote: '错误', startUtf16: 0, endUtf16: 2 }] },
  ];
  const candidates = [{ ...quoted(text, 'parties.plaintiff.0.domicile', address), factIds: ['f2'] }];
  const start = [...emptyParties, { path: 'facts.otherMatters', value: '已经手填的案情。' }];
  const reviewed = courtFactReview(form, start, text, candidates, facts, true);
  assert.equal(reviewed.length, 2);
  assert.match(reviewed[0].context, /原告住所地为示例市清和路12号/);
  assert.equal(reviewed[1].canSupplement, true);
  assert.equal(courtFactReview(form, start, text, [], facts, false).some((item) => item.canSupplement), false);

  const selected = ['parties.plaintiff.0.domicile', 'source.f1'];
  const adopted = adoptCourtPrefill(start, reviewed, selected, form);
  assert.equal(adopted.find((item) => item.path.endsWith('.domicile')).value, address);
  assert.equal(adopted.find((item) => item.path === 'facts.otherMatters').value, '已经手填的案情。\n' + repayment);
  assert.deepEqual(adoptCourtPrefill(adopted, reviewed, selected, form), adopted);
});

test('court prefill keeps string precision for large currency amounts', () => {
  const text = '尚欠本金人民币9,007,199,254,740,993.17元。';
  const result = courtPrefill(fields, emptyParties, text, [
    quoted(text, 'claims.principal.amount', '人民币9,007,199,254,740,993.17元'),
  ]);
  assert.equal(result[0].value, '9007199254740993.17');
});
