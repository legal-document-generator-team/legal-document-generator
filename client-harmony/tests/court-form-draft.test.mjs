import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const source = await readFile(new URL('../entry/src/main/ets/common/main/CourtFormDraft.ets', import.meta.url), 'utf8');
const code = stripTypeScriptTypes(source, { mode: 'strip' });
const { encodeCourtFields } = await import('data:text/javascript;base64,' + Buffer.from(code).toString('base64'));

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
