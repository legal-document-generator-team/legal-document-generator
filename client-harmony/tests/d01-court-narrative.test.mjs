import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const source = await readFile(new URL('../entry/src/main/ets/common/main/D01CourtNarrative.ets', import.meta.url), 'utf8');
const js = stripTypeScriptTypes(source, { mode: 'strip' });
const { buildCourtNarratives, courtCurrencyDefault, COURT_CNY } =
  await import(`data:text/javascript;base64,${Buffer.from(js).toString('base64')}`);
const entries = (values) => Object.entries(values).map(([path, value]) => ({ path, value }));

test('suggests CNY only for an empty currency without foreign currency clues', () => {
  assert.equal(courtCurrencyDefault([], '欠款25,000元'), COURT_CNY);
  assert.equal(courtCurrencyDefault([], '甲称人民币，乙称 USD'), '');
  assert.equal(courtCurrencyDefault(entries({ 'claims.totalCurrency': 'EUR' }), ''), '');
});

test('uses the current reviewed form to draft two statements and keeps approved evidence once', () => {
  const inputs = entries({
    'parties.defendant.0.name': '周宁',
    'facts.contract.lender': '陈明',
    'facts.contract.borrower': '周宁',
    'facts.contract.signDate': '2026-01-10',
    'facts.loan.agreedAmount': '30000',
    'facts.provision.date': '2026-01-10',
    'facts.loan.actualAmount': '30000',
    'facts.loan.provisionMethod': '转账',
    'facts.term.endDate': '2026-06-30',
    'facts.repayment.principalPaid': '5000',
    'claims.principal.amount': '25000',
    'claims.principal.asOfDate': '2026-12-07',
    'claims.interest.requested': '否',
    'claims.totalCurrency': COURT_CNY,
    'facts.otherMatters': '周宁于 2026 年 7 月 15 日归还本金 5,000 元。',
    'facts.evidenceList': '借条\n借款转账记录\n还款转账记录',
    'facts.statement': '已经手填的内容',
  });
  const draft = buildCourtNarratives(inputs);
  assert.equal(draft.claims, '请求判令被告周宁偿还借款本金人民币 25,000 元。\n不主张利息。');
  assert.match(draft.facts, /周宁向陈明借款人民币 30,000 元/);
  assert.match(draft.facts, /陈明通过转账实际交付款项人民币 30,000 元/);
  assert.match(draft.facts, /约定还款期限至2026年6月30日/);
  assert.match(draft.facts, /截至2026年12月7日，尚欠本金人民币 25,000 元/);
  assert.match(draft.facts, /证据包括借条、借款转账记录、还款转账记录/);
  assert.equal(draft.facts.match(/周宁于 2026 年 7 月 15 日归还本金 5,000 元/g).length, 1);
  assert.equal(inputs.at(-1).value, '已经手填的内容');
  assert.doesNotMatch(buildCourtNarratives([]).facts, /2026|利息|证据/);
});
