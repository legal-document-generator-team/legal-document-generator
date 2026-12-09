import type { CourtExtractionReview, CourtField, CourtInput, CourtLedgerEntry, CourtLedgerEvidence,
  CourtLedgerState, CourtLedgerValue, CourtSourceFact, CourtSourceReference, CourtUnusedEntity } from './DocumentApi';
import type { CourtPrefill } from './CourtFormPrefill';
import { adoptCourtPrefill, boundField, courtFactReview, courtGapReview, matchesExistingRow,
  normalizedValue } from './CourtFormPrefill';

export interface CourtLedgerExcerpt {
  before: string;
  quote: string;
  after: string;
  start: number;
}

export interface CourtLedgerChoice {
  key: string;
  value: string;
  excerpts: CourtLedgerExcerpt[];
  proposal?: CourtPrefill;
}

export interface CourtLedgerRow {
  path: string;
  label: string;
  state: CourtLedgerState;
  value: string;
  current: string;
  excerpts: CourtLedgerExcerpt[];
  fallback: string;
  dependencyLabels: string[];
  asOf: string;
  reason: string;
  choices: CourtLedgerChoice[];
  proposal?: CourtPrefill;
}

export interface CourtLedgerGroup {
  state: CourtLedgerState;
  rows: CourtLedgerRow[];
}

export interface CourtLedgerUnused {
  type: string;
  label: string;
  excerpt: CourtLedgerExcerpt;
}

export interface CourtLedgerReviewView {
  groups: CourtLedgerGroup[];
  unused: CourtLedgerUnused[];
  selected: string[];
  available: boolean;
}

interface VerifiedProof {
  reference: CourtSourceReference;
  excerpt: CourtLedgerExcerpt;
}

const STATES: CourtLedgerState[] = ['CONFLICT', 'DERIVED', 'DEFAULT', 'EXTRACTED', 'ASK'];
const OWN_PATH = /^(.*?)\.([0-9]+)\./;

function digit(value: string): boolean {
  return /[0-9０-９]/.test(value);
}

function sentenceBreak(source: string, index: number): boolean {
  const char = source.charAt(index);
  if ('。！？!?；;\r\n'.includes(char)) return true;
  if (char !== '.' && char !== '．') return false;
  let left = index - 1;
  let right = index + 1;
  while (left >= 0 && /[ \t\u3000]/.test(source.charAt(left))) left--;
  while (right < source.length && /[ \t\u3000]/.test(source.charAt(right))) right++;
  return !digit(source.charAt(left)) || !digit(source.charAt(right));
}

function atCharacterBoundary(source: string, index: number): boolean {
  if (index <= 0 || index >= source.length) return true;
  const previous = source.charCodeAt(index - 1);
  const next = source.charCodeAt(index);
  return !(previous >= 0xD800 && previous <= 0xDBFF && next >= 0xDC00 && next <= 0xDFFF);
}

export function courtSentenceExcerpt(source: string, ref: CourtSourceReference): CourtLedgerExcerpt | undefined {
  const start = ref.startUtf16;
  const end = ref.endUtf16;
  if (!Number.isInteger(start) || !Number.isInteger(end) || start < 0 || end <= start || end > source.length ||
    !atCharacterBoundary(source, start) || !atCharacterBoundary(source, end) ||
    source.slice(start, end) !== ref.quote || ref.quote.trim() === '') return undefined;
  let first = start;
  let last = end;
  while (first > 0 && !sentenceBreak(source, first - 1)) first--;
  if (!sentenceBreak(source, end - 1)) {
    while (last < source.length && !sentenceBreak(source, last)) last++;
    if (last < source.length && source.charAt(last) !== '\r' && source.charAt(last) !== '\n') last++;
  }
  return { before: source.slice(first, start).trimStart(), quote: ref.quote,
    after: source.slice(end, last).trimEnd(), start };
}

function factIndex(facts: CourtSourceFact[]): Map<string, CourtSourceFact> {
  const found = new Map<string, CourtSourceFact>();
  const duplicates = new Set<string>();
  for (const fact of facts) {
    if (found.has(fact.id)) duplicates.add(fact.id);
    found.set(fact.id, fact);
  }
  duplicates.forEach((id: string): void => { found.delete(id); });
  return found;
}

function resolveProof(ref: CourtLedgerEvidence, facts: Map<string, CourtSourceFact>,
  source: string): VerifiedProof | undefined {
  if (ref === null || !Number.isSafeInteger(ref.factId) || ref.factId < 1) return undefined;
  const fact = facts.get('F' + ref.factId.toString());
  const reference = fact?.evidence.find((item: CourtSourceReference): boolean =>
    item.startUtf16 === ref.start && item.endUtf16 === ref.end);
  if (reference === undefined) return undefined;
  const excerpt = courtSentenceExcerpt(source, reference);
  return excerpt === undefined ? undefined : { reference, excerpt };
}

function verifiedProofs(entry: CourtLedgerEntry, facts: Map<string, CourtSourceFact>, source: string): VerifiedProof[] {
  const proofs: VerifiedProof[] = [];
  for (const evidence of entry.evidence) {
    const proof = resolveProof(evidence, facts, source);
    if (proof !== undefined) proofs.push(proof);
  }
  return proofs;
}

function display(value: CourtLedgerValue): string {
  if (Array.isArray(value)) return value.every((item: string): boolean => typeof item === 'string') ?
    value.join('\n') : '';
  if (typeof value === 'number') return Number.isFinite(value) ? value.toString() : '';
  return typeof value === 'string' ? value : '';
}

// Existing field normalization supplies both sides. Decimal zero padding is display-only.
function equalsValue(field: CourtField, first: string, second: string): boolean {
  if (first === '' || second === '') return false;
  if (field.type !== 'AMOUNT' && field.type !== 'RATE') return first === second;
  const left = first.includes('.') ? first.replace(/0+$/, '').replace(/\.$/, '') : first;
  const right = second.includes('.') ? second.replace(/0+$/, '').replace(/\.$/, '') : second;
  return left === right;
}

function rowLabel(field: CourtField, path: string): string {
  const match = OWN_PATH.exec(path);
  if (match === null) return field.label;
  const index = (Number(match[2]) + 1).toString();
  return field.label + ' · ' + index;
}

function caseReason(entry: CourtLedgerEntry, review: CourtExtractionReview): string {
  if (entry.state === 'ASK' && entry.askKey === entry.path) {
    const gap = review.gaps.find(item => item.path === entry.path);
    if (gap?.reason === 'REQUIRED_MISSING' || gap?.reason === 'NOT_MENTIONED') return gap.reason;
  }
  const rejected = (review.rejections ?? []).find(item => item.path === entry.path && !item.repaired);
  return entry.reasonCode ?? rejected?.reasonCode ?? '';
}

function sameFacts(left: string[], right: number[]): boolean {
  return left.length > 0 && left.length === right.length &&
    left.every((id: string): boolean => right.some((number: number): boolean => id === 'F' + number.toString()));
}

function proposalFor(entry: CourtLedgerEntry, field: CourtField, expected: string, proofs: VerifiedProof[],
  legacy: CourtPrefill | undefined, defaults: CourtPrefill[], review: CourtExtractionReview): CourtPrefill | undefined {
  if (entry.state === 'DEFAULT') {
    const proposal = defaults.find((item: CourtPrefill): boolean => item.path === entry.path);
    return entry.needsConfirmation && proposal?.value === expected ? proposal : undefined;
  }
  if (legacy === undefined || !legacy.canApply || legacy.kind !== entry.state ||
    proofs.length === 0 || proofs.length !== entry.evidence.length || !equalsValue(field, legacy.value, expected)) {
    return undefined;
  }
  if (entry.state === 'EXTRACTED' && !entry.needsConfirmation) {
    const linked = review.candidates.some(candidate => candidate.code === entry.path && candidate.source.kind === 'INPUT' &&
      proofs.some(proof => proof.reference.startUtf16 === candidate.source.startUtf16 &&
        proof.reference.endUtf16 === candidate.source.endUtf16 && proof.reference.quote === candidate.value) &&
      (candidate.suggestedValue === undefined || equalsValue(field, candidate.suggestedValue, expected)));
    return linked ? legacy : undefined;
  }
  if (entry.state === 'DERIVED' && entry.needsConfirmation && sameFacts(legacy.factIds ?? [], entry.basedOnFacts)) {
    return legacy;
  }
  return undefined;
}

function conflictChoices(entry: CourtLedgerEntry, field: CourtField, proofs: VerifiedProof[], current: string,
  inputs: CourtInput[], source: string, review: CourtExtractionReview): CourtLedgerChoice[] {
  if (!Array.isArray(entry.candidates)) return [];
  const found: CourtLedgerChoice[] = [];
  const match = OWN_PATH.exec(entry.path);
  const rowMatches = match === null || matchesExistingRow(match[1], match[2], inputs, source, review.candidates);
  for (const item of entry.candidates) {
    const normalized = normalizedValue(field, display(item));
    if (normalized === '' || found.some(choice => equalsValue(field, choice.value, normalized))) continue;
    // V1 gives pooled spans. Only independently matching excerpts can authorize a particular alternative.
    const excerpts = proofs.filter(proof =>
      equalsValue(field, normalizedValue(field, proof.reference.quote), normalized)).map(proof => proof.excerpt);
    const choice: CourtLedgerChoice = { key: entry.path + '#' + found.length.toString(), value: normalized, excerpts };
    if (rowMatches && current.trim() === '' && excerpts.length > 0 && !entry.needsConfirmation) {
      choice.proposal = { path: entry.path, kind: 'EXTRACTED', label: field.label, value: normalized, current,
        context: '', canApply: true };
    }
    found.push(choice);
  }
  return found;
}

export function courtLedgerReview(fields: CourtField[], inputs: CourtInput[], source: string,
  review: CourtExtractionReview): CourtLedgerReviewView {
  const view: CourtLedgerReviewView = { groups: [], unused: [], selected: [], available: false };
  const ledger = review.ledger;
  if (!review.complete || ledger === undefined || ledger === null || ledger.schemaVersion !== 1 ||
    ledger.templateVersion !== 'v3' || !Array.isArray(ledger.entries)) return view;
  const facts = factIndex(review.facts);
  const legacy = courtFactReview(fields, inputs, source, review.candidates, review.facts, true, review.derived);
  const defaults = courtGapReview(fields, inputs, review.gaps).defaults;
  const seen = new Set<string>();
  const rows: CourtLedgerRow[] = [];
  for (const entry of ledger.entries) {
    if (entry === null || typeof entry.path !== 'string' || !Array.isArray(entry.evidence) ||
      !Array.isArray(entry.basedOnFacts) || !Array.isArray(entry.basedOnPaths) || seen.has(entry.path)) return view;
    seen.add(entry.path);
    if (entry.state === 'NOT_APPLICABLE') continue;
    if (!STATES.includes(entry.state)) return view;
    const field = boundField(fields, entry.path);
    if (field === undefined || field.type === 'REFERENCES') continue;
    const proofs = verifiedProofs(entry, facts, source);
    const old = legacy.find((item: CourtPrefill): boolean => item.path === entry.path);
    const expected = display(entry.value);
    const current = inputs.find(input => input.path === entry.path)?.value ?? '';
    const proposal = proposalFor(entry, field, expected, proofs, old, defaults, review);
    const dependencyLabels: string[] = [];
    for (const path of entry.basedOnPaths) {
      const dependency = boundField(fields, path);
      if (dependency !== undefined) dependencyLabels.push(rowLabel(dependency, path));
    }
    rows.push({
      path: entry.path, label: rowLabel(field, entry.path), state: entry.state, value: expected, current,
      excerpts: proofs.map(proof => proof.excerpt), fallback: proofs.length === 0 ? old?.context ?? '' : '',
      dependencyLabels, asOf: entry.state === 'DERIVED' ? old?.asOf ?? '' : '',
      reason: caseReason(entry, review), proposal,
      choices: entry.state === 'CONFLICT' ? conflictChoices(entry, field, proofs, current, inputs, source, review) : []
    });
  }
  for (const state of STATES) {
    const matching = rows.filter(row => row.state === state);
    if (matching.length > 0) view.groups.push({ state, rows: matching });
  }
  view.selected = rows.filter(row => row.state === 'EXTRACTED' && row.proposal !== undefined &&
    row.current.trim() === '').map(row => row.path);
  for (const item of review.unusedEntities ?? []) {
    appendUnused(view.unused, item, facts, source);
  }
  view.available = true;
  return view;
}

function appendUnused(target: CourtLedgerUnused[], item: CourtUnusedEntity, facts: Map<string, CourtSourceFact>,
  source: string): void {
  if (item === null || typeof item.normalized !== 'string' || item.normalized.trim() === '') return;
  const proof = resolveProof(item.evidence, facts, source);
  if (proof === undefined) return;
  const label = item.normalized + (item.currency === undefined ? '' : ' ' + item.currency);
  target.push({ type: item.type, label, excerpt: proof.excerpt });
}

export function selectCourtLedgerConflict(view: CourtLedgerReviewView, selected: string[], key: string): string[] {
  for (const group of view.groups) {
    for (const row of group.rows) {
      const option = row.choices.find(choice => choice.key === key && choice.proposal !== undefined);
      if (option === undefined) continue;
      return selected.filter(id => !row.choices.some(choice => choice.key === id)).concat(option.key);
    }
  }
  return selected;
}

export function adoptCourtLedger(inputs: CourtInput[], view: CourtLedgerReviewView, selected: string[],
  fields: CourtField[]): CourtInput[] {
  const proposed: CourtPrefill[] = [];
  for (const group of view.groups) {
    for (const row of group.rows) {
      if (row.proposal !== undefined && selected.includes(row.path)) proposed.push(row.proposal);
      const choices = row.choices.filter(choice => choice.proposal !== undefined && selected.includes(choice.key));
      if (choices.length === 1 && choices[0].proposal !== undefined) proposed.push(choices[0].proposal);
    }
  }
  return adoptCourtPrefill(inputs, proposed, proposed.map(item => item.path), fields);
}
