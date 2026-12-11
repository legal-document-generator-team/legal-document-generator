import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const source = await readFile(new URL('../entry/src/main/ets/common/main/D01CourtNarrative.ets', import.meta.url), 'utf8');
const js = stripTypeScriptTypes(source, { mode: 'strip' });
const { buildCourtClaims, courtCurrencyDefault, COURT_CNY } =
  await import(`data:text/javascript;base64,${Buffer.from(js).toString('base64')}`);
const entries = (values) => Object.entries(values).map(([path, value]) => ({ path, value }));

test('suggests CNY only for an empty currency without foreign currency clues', () => {
  assert.equal(courtCurrencyDefault([], '欠款25,000元'), COURT_CNY);
  assert.equal(courtCurrencyDefault([], '甲称人民币，乙称 USD'), '');
  assert.equal(courtCurrencyDefault(entries({ 'claims.totalCurrency': 'EUR' }), ''), '');
});


test('builds a claim suggestion from reviewed fields without editing the AI facts statement', () => {
  const inputs = entries({
    'parties.defendant.0.name': '周宁',
    'facts.contract.borrower': '周宁',
    'claims.principal.amount': '40000',
    'claims.interest.requested': '否',
    'claims.totalCurrency': COURT_CNY,
    'facts.statement': '已采用的 AI 原文',
  });
  assert.equal(buildCourtClaims(inputs), '请求判令被告周宁偿还借款本金人民币 40,000 元。\n不主张利息。');
  assert.equal(inputs.at(-1).value, '已采用的 AI 原文');
  assert.equal(buildCourtClaims([]), '');
});
