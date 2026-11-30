import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const source = await readFile(
  new URL('../entry/src/main/ets/common/main/ElementReviewModel.ets', import.meta.url), 'utf8');
const javascript = stripTypeScriptTypes(source, { mode: 'strip' });
const moduleUrl = `data:text/javascript;base64,${Buffer.from(javascript).toString('base64')}`;
const { ElementReviewModel } = await import(moduleUrl);

function candidates() {
  return [
    { code: 'plaintiffName', value: '张三', source: { kind: 'INPUT', startUtf16: 0, endUtf16: 2 } },
    { code: 'courtName', value: '某人民法院', source: { kind: 'INPUT', startUtf16: 10, endUtf16: 15 } },
    { code: 'claimAmount', value: '', source: { kind: 'UNKNOWN' } }
  ];
}

test('candidates are shown with their source and unsupported fields stay pending', () => {
  const model = new ElementReviewModel(candidates());
  const elements = model.elements;
  assert.equal(elements.length, 3);
  assert.equal(elements[0].value, '张三');
  assert.equal(elements[0].sourceKind, 'INPUT');
  assert.equal(elements[2].pending, true);
  assert.deepEqual(model.pendingCodes(), ['claimAmount']);
  assert.equal(model.isComplete(), false);
});

test('a manual correction replaces the candidate value and is marked as manual input', () => {
  const model = new ElementReviewModel(candidates());
  model.setValue('plaintiffName', '李四');
  const element = model.elements.find((item) => item.code === 'plaintiffName');
  assert.equal(element.value, '李四');
  assert.equal(element.sourceKind, 'MANUAL');
  assert.equal(element.pending, false);
});

test('filling a missing field clears its pending state', () => {
  const model = new ElementReviewModel(candidates());
  model.setValue('claimAmount', '10000');
  assert.deepEqual(model.pendingCodes(), []);
  assert.equal(model.isComplete(), true);
});

test('clearing a value makes the field pending again', () => {
  const model = new ElementReviewModel(candidates());
  model.setValue('plaintiffName', '');
  assert.equal(model.elements.find((item) => item.code === 'plaintiffName').pending, true);
  assert.equal(model.isComplete(), false);
});

test('a confirmed snapshot is a copy that later edits do not mutate', () => {
  const model = new ElementReviewModel(candidates());
  model.setValue('claimAmount', '10000');
  const snapshot = model.snapshot();
  model.setValue('plaintiffName', '王五');
  assert.equal(snapshot.find((item) => item.code === 'plaintiffName').value, '张三');
  assert.equal(model.elements.find((item) => item.code === 'plaintiffName').value, '王五');
});

test('unknown codes cannot be edited', () => {
  const model = new ElementReviewModel(candidates());
  assert.throws(() => model.setValue('notAField', 'x'), /unknown element/);
});

test('an empty candidate list is complete but yields no elements', () => {
  const model = new ElementReviewModel([]);
  assert.deepEqual(model.elements, []);
  assert.equal(model.isComplete(), true);
});
