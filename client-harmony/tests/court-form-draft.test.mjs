import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const source = await readFile(new URL('../entry/src/main/ets/common/main/CourtFormDraft.ets', import.meta.url), 'utf8');
const code = stripTypeScriptTypes(source, { mode: 'strip' });
const { courtFieldReuse, encodeCourtFields, showsCourtField } =
  await import('data:text/javascript;base64,' + Buffer.from(code).toString('base64'));

test('court form offers a single party as an explicit copy and preserves existing values', () => {
  const inputs = [
    { path: 'parties.plaintiff.0.name', value: '虚构原告甲' },
    { path: 'parties.defendant.0.name', value: '虚构被告乙' },
  ];
  assert.deepEqual(courtFieldReuse('facts.contract.lender', inputs), { label: '带入原告姓名或名称', value: '虚构原告甲' });
  assert.equal(courtFieldReuse('facts.contract.borrower', inputs).value, '虚构被告乙');
  assert.equal(courtFieldReuse('signatures.0.signatory', inputs).value, '虚构原告甲');
  assert.equal(courtFieldReuse('facts.contract.lender', inputs.concat([
    { path: 'parties.plaintiff.1.id', value: 'second-plaintiff' },
  ])), undefined);
  assert.equal(courtFieldReuse('facts.contract.lender', inputs.concat([
    { path: 'facts.contract.lender', value: '另有出借人' },
  ])), undefined);
});

test('court form copies decimal strings and allows independent claim values', () => {
  const inputs = [
    { path: 'facts.loan.agreedAmount', value: '1000.00' },
    { path: 'facts.loan.actualAmount', value: '9007199254740993.17' },
    { path: 'claims.principal.asOfDate', value: '2026-12-01' },
  ];
  assert.equal(courtFieldReuse('facts.loan.actualAmount', inputs.slice(0, 1)).value, '1000.00');
  assert.equal(courtFieldReuse('facts.provision.amount', inputs).value, '9007199254740993.17');
  assert.equal(courtFieldReuse('claims.interest.asOfDate', inputs).value, '2026-12-01');
  assert.equal(courtFieldReuse('claims.principal.amount', inputs), undefined);
});

test('compact court form keeps required and filled fields visible and honors applicability', () => {
  const choice = { path: 'facts.security.presence', required: false };
  const detail = { path: 'facts.security.detail', required: true, when: choice.path, equalsValue: '是' };
  const optional = { path: 'parties.plaintiff.*.phone', required: false };
  const inputs = [{ path: choice.path, value: '否' }, { path: 'parties.plaintiff.1.phone', value: '虚构号码' }];
  const fields = [choice, detail, optional];
  assert.equal(showsCourtField(choice, 0, inputs, fields, false), true);
  assert.equal(showsCourtField(detail, 0, inputs, fields, true), false);
  assert.equal(showsCourtField(detail, 0, [{ path: choice.path, value: '是' }], fields, false), true);
  assert.equal(showsCourtField(optional, 0, inputs, fields, false), false);
  assert.equal(showsCourtField(optional, 0, inputs, fields, true), true);
  assert.equal(showsCourtField(optional, 1, inputs, fields, false), true);
});

test('court fields keep decimal digits, repeat order and only the selected branch', () => {
  const schema = [
    { path: 'parties.plaintiff.*.name', type: 'TEXT' },
    { path: 'facts.amount', label: '金额', type: 'AMOUNT' },
    { path: 'facts.presence', type: 'CHOICE' },
    { path: 'facts.details', type: 'TEXT', when: 'facts.presence', equalsValue: '是' }
  ];
  const inputs = [
    { path: 'parties.plaintiff.1.name', value: '虚构乙' },
    { path: 'parties.plaintiff.0.name', value: '虚构甲' },
    { path: 'facts.amount', value: '9007199254740993.17' },
    { path: 'facts.presence', value: '否' },
    { path: 'facts.details', value: '未采用的虚构说明' }
  ];
  const result = encodeCourtFields(schema, inputs);
  assert.match(result, /"amount":9007199254740993\.17/);
  assert.doesNotMatch(result, /"details"/);
  assert.deepEqual(JSON.parse(result)[0].value.plaintiff.map((party) => party.name), ['虚构甲', '虚构乙']);
  assert.equal(JSON.parse(result)[1].value.presence, '否');
  assert.throws(() => encodeCourtFields(schema, [{ path: 'facts.amount', value: '1.003' }]), /金额/);
});
