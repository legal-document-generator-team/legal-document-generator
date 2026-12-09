import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const ets = new URL('../entry/src/main/ets/common/main/', import.meta.url);
const moduleUrl = (source) => 'data:text/javascript;base64,' +
  Buffer.from(stripTypeScriptTypes(source, { mode: 'strip' })).toString('base64');
const draft = moduleUrl(await readFile(new URL('CourtFormDraft.ets', ets), 'utf8'));
const prefill = moduleUrl((await readFile(new URL('CourtFormPrefill.ets', ets), 'utf8'))
  .replace("'./CourtFormDraft'", JSON.stringify(draft)));
const model = (await readFile(new URL('CourtLedgerReview.ets', ets), 'utf8'))
  .replaceAll("'./CourtFormPrefill'", JSON.stringify(prefill));
const { adoptCourtLedger, courtLedgerReview, courtSentenceExcerpt, selectCourtLedgerConflict } =
  await import(moduleUrl(model));
const scenario = JSON.parse(await readFile(new URL('fixtures/d01-ledger-review.json', import.meta.url), 'utf8'));
const actual = 'facts.loan.actualAmount';
const provision = 'facts.provision.date';
const fallbackDate = 'facts.contract.signDate';
const defaultPath = 'preservation.hasPriorPreservation';
const fee = 'claims.litigationCosts';

const rows = view => view.groups.flatMap(group => group.rows);
const byPath = (view, path) => rows(view).find(row => row.path === path);
const viewOf = ({ fields, source, review }, inputs = []) => courtLedgerReview(fields, inputs, source, review);

test('shows all review states and keeps the fourth date as read-only unused information', () => {
  const view = viewOf(scenario);
  assert.equal(view.available, true);
  assert.equal(rows(view).length, scenario.fields.length);
  assert.equal(new Set(rows(view).map(row => row.path)).size, rows(view).length);
  assert.deepEqual(view.groups.map(group => group.state), ['CONFLICT', 'DERIVED', 'DEFAULT', 'EXTRACTED', 'ASK']);
  assert.deepEqual(byPath(view, provision).dependencyLabels, ['借条签订日期']);
  assert.equal(byPath(view, fee).reason, 'REQUIRED_MISSING');
  assert.equal(byPath(view, fallbackDate).value, '2026-01-10');
  assert.deepEqual(view.unused.map(item => [item.type, item.label]), [['DATE', '2026-07-15']]);
  assert.equal(view.unused[0].excerpt.quote, '2026年7月15日');
  assert.match(view.unused[0].excerpt.after, /已还本金5,000元。$/);
  assert.equal(adoptCourtLedger([], view, ['2026-07-15'], scenario.fields).length, 0);
  assert.equal(adoptCourtLedger([], view, view.selected, scenario.fields)
    .some(input => input.value === '2026-07-15'), false);
});

test('conflict alternatives display their own evidence and require one explicit selection', () => {
  const view = viewOf(scenario);
  const [first, second] = byPath(view, actual).choices;
  assert.deepEqual(first.excerpts.map(excerpt => excerpt.quote), ['30,000元']);
  assert.deepEqual(second.excerpts.map(excerpt => excerpt.quote), ['25,000元']);
  assert.deepEqual(adoptCourtLedger([], view, [actual], scenario.fields), []);
  assert.deepEqual(adoptCourtLedger([], view, [first.key, second.key], scenario.fields), []);
  const firstSelected = selectCourtLedgerConflict(view, [], first.key);
  const selection = selectCourtLedgerConflict(view, firstSelected, second.key);
  assert.deepEqual(selection, [second.key]);
  assert.deepEqual(adoptCourtLedger([], view, selection, scenario.fields), [{ path: actual, value: '25000' }]);
  assert.deepEqual(adoptCourtLedger([{ path: actual, value: '31000' }], view, selection, scenario.fields),
    [{ path: actual, value: '31000' }]);
});

test('never assigns pooled conflict evidence by array position', () => {
  const altered = structuredClone(scenario);
  const conflict = altered.review.ledger.entries.find(row => row.path === actual);
  conflict.evidence.reverse();
  conflict.candidates[0] = 26000;
  const view = viewOf(altered);
  const [unmatched, matched] = byPath(view, actual).choices;
  assert.equal(unmatched.excerpts.length, 0);
  assert.deepEqual(matched.excerpts.map(excerpt => excerpt.quote), ['25,000元']);
  assert.deepEqual(selectCourtLedgerConflict(view, [], unmatched.key), []);
  assert.deepEqual(adoptCourtLedger([], view, [unmatched.key], scenario.fields), []);
});

test('derived and default suggestions can only be adopted after being selected', () => {
  const view = viewOf(scenario);
  assert.equal(view.selected.includes(defaultPath), false);
  assert.equal(view.selected.includes(provision), false);
  const defaults = adoptCourtLedger([], view, view.selected, scenario.fields);
  assert.equal(defaults.some(row => row.path === provision || row.path === defaultPath), false);
  assert.deepEqual(adoptCourtLedger([], view, [provision, defaultPath], scenario.fields),
    [{ path: provision, value: '2026-01-10' }, { path: defaultPath, value: '否' }]);
});

test('discards altered suggested values even when the excerpt itself is valid', () => {
  const altered = structuredClone(scenario);
  altered.review.candidates.find(item => item.code === fallbackDate).suggestedValue = '2026-02-10';
  const changed = viewOf(altered);
  assert.equal(byPath(changed, fallbackDate).excerpts[0].quote, '2026.1.10');
  assert.equal(changed.selected.includes(fallbackDate), false);
  assert.deepEqual(adoptCourtLedger([], changed, [fallbackDate], scenario.fields), []);

  const money = structuredClone(scenario);
  const principal = 'claims.principal.amount';
  money.review.ledger.entries.find(item => item.path === principal).value = 5000;
  assert.equal(byPath(viewOf(money), principal).proposal, undefined);
});

test('invalid UTF-16 references only use verified legacy context for display', () => {
  const altered = structuredClone(scenario);
  altered.review.ledger.entries.find(entry => entry.path === fallbackDate).evidence[0].start += 1;
  const view = viewOf(altered);
  const item = byPath(view, fallbackDate);
  assert.equal(item.excerpts.length, 0);
  assert.match(item.fallback, /2026\.1\.10/);
  assert.deepEqual(adoptCourtLedger([], view, [fallbackDate], scenario.fields), []);
});

test('sentence excerpts preserve dotted dates, decimals and supplementary Unicode characters', () => {
  const source = '前句。📄签约日为2026.1.10，金额为1,000.50元。再核对。';
  const quote = '1,000.50元';
  const start = source.indexOf(quote);
  assert.deepEqual(courtSentenceExcerpt(source, { quote, startUtf16: start, endUtf16: start + quote.length }),
    { quote, start, before: '📄签约日为2026.1.10，金额为', after: '。' });
  const split = source.indexOf('📄') + 1;
  assert.equal(courtSentenceExcerpt(source, { quote: source.slice(split, split + 1),
    startUtf16: split, endUtf16: split + 1 }), undefined);
});

test('fails closed for duplicate ledger paths and unsupported schemas', () => {
  const duplicate = structuredClone(scenario);
  duplicate.review.ledger.entries.push(duplicate.review.ledger.entries[0]);
  assert.equal(viewOf(duplicate).available, false);
  const unsupported = structuredClone(scenario);
  unsupported.review.ledger.schemaVersion = 99;
  assert.equal(viewOf(unsupported).available, false);
});

test('legacy default and source evidence behavior remains independent of the ledger', async () => {
  const { courtFactReview, courtGapReview, initiallySelectedCourtPrefill } = await import(prefill);
  const { ledger, unusedEntities, rejections, ...old } = scenario.review;
  assert.equal(viewOf({ ...scenario, review: old }).available, false);
  const quotes = courtFactReview(scenario.fields, [], scenario.source, old.candidates, old.facts,
    old.complete, old.derived);
  assert.equal(quotes.find(row => row.path === fallbackDate).value, '2026-01-10');
  assert.equal(initiallySelectedCourtPrefill(quotes).includes(provision), false);
  assert.equal(courtGapReview(scenario.fields, [], old.gaps).defaults[0].path, defaultPath);
});
