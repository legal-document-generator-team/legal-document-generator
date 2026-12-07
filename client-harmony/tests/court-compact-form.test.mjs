import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const main = new URL('../entry/src/main/ets/common/main/', import.meta.url);
const urlFor = (source) => 'data:text/javascript;base64,' +
  Buffer.from(stripTypeScriptTypes(source, { mode: 'strip' })).toString('base64');
const draftUrl = urlFor(await readFile(new URL('CourtFormDraft.ets', main), 'utf8'));
const { encodeCourtFields } = await import(draftUrl);
const source = await readFile(new URL('CourtCompactForm.ets', main), 'utf8');
const { canShareLoanAmount, compactDetail, compactSection, compactTotalSuggestion, samePartyRoles } =
  await import(urlFor(source.replace("'./CourtFormDraft'", JSON.stringify(draftUrl))));

const inputs = (values) => Object.entries(values).map(([path, value]) => ({ path, value }));

test('one explicit role reuse only fills missing facts for an unambiguous single plaintiff and defendant', () => {
  const parties = {
    'parties.plaintiff.0.name': '虚构甲', 'parties.defendant.0.name': '虚构乙',
  };
  assert.deepEqual(samePartyRoles(inputs(parties)), inputs({
    'facts.contract.lender': '虚构甲', 'facts.contract.borrower': '虚构乙',
  }));
  assert.deepEqual(samePartyRoles(inputs({ ...parties, 'facts.contract.lender': '另有出借人' })), []);
  assert.deepEqual(samePartyRoles(inputs({ ...parties, 'parties.defendant.1.id': 'second' })), []);
});

test('single amount mode preserves distinct disbursements and allows equivalent decimal spelling', () => {
  assert.equal(canShareLoanAmount(inputs({})), true);
  assert.equal(canShareLoanAmount(inputs({
    'facts.loan.agreedAmount': '100.00', 'facts.loan.actualAmount': '100', 'facts.provision.amount': '100.0',
  })), true);
  assert.equal(canShareLoanAmount(inputs({
    'facts.loan.agreedAmount': '1000', 'facts.loan.actualAmount': '800', 'facts.provision.amount': '500',
  })), false);
});

test('total suggestion is exact and only applies to principal or explicitly fixed CNY interest', () => {
  const fixed = {
    'claims.principal.amount': '9007199254740993.99',
    'claims.interest.requested': '是',
    'claims.interest.amount': '0.02',
    'claims.interest.asOfDate': '2026-12-07',
    'claims.interest.calculation': '虚构计算方式',
    'claims.interest.toActualPayment': '否',
  };
  assert.equal(compactTotalSuggestion(inputs(fixed)), '9007199254740994.01');
  assert.equal(compactTotalSuggestion(inputs({ ...fixed, 'claims.interest.requested': '否' })), fixed['claims.principal.amount']);
  assert.equal(compactTotalSuggestion(inputs({ ...fixed, 'claims.interest.requested': '' })), '');
  assert.equal(compactTotalSuggestion(inputs({ ...fixed, 'claims.interest.toActualPayment': '是' })), '');
  assert.equal(compactTotalSuggestion(inputs({ ...fixed, 'claims.enforcementCosts.presence': '是' })), '');
  assert.equal(compactTotalSuggestion(inputs({ ...fixed, 'claims.totalCurrency': 'USD' })), '');
  assert.equal(compactTotalSuggestion(inputs({ ...fixed, 'claims.principal.currencyNote': '混合币种' })), '');
  assert.equal(compactTotalSuggestion(inputs({ ...fixed, 'claims.otherRequests': '否' })), '');
});

test('unanswered copied interest survives an ordinary save while an explicit no omits the detail', () => {
  const schema = [
    { path: 'claims.interest.requested', type: 'CHOICE' },
    { path: 'claims.interest.amount', type: 'AMOUNT', when: 'claims.interest.requested', equalsValue: '是' },
  ];
  assert.match(encodeCourtFields(schema, inputs({ 'claims.interest.amount': '9.01' })), /"amount":9\.01/);
  assert.doesNotMatch(encodeCourtFields(schema, inputs({
    'claims.interest.amount': '9.01', 'claims.interest.requested': '否',
  })), /"amount"/);
  assert.equal(compactSection('facts.guarantee.signDate'), 'facts');
  assert.equal(compactDetail('facts.guarantee.signDate'), 'security');
  assert.equal(compactSection('preservation.time'), 'claims');
});
