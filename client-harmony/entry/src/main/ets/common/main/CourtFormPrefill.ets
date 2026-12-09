import type { CourtDerivedElement, CourtField, CourtFieldGap, CourtInput, CourtSourceFact,
  CourtSourceReference } from './DocumentApi';
import type { CandidateElement } from './ElementReviewModel';
import { appliesToCourtField, courtRows } from './CourtFormDraft';

export interface CourtPrefill {
  kind: 'EXTRACTED' | 'DERIVED' | 'DEFAULT';
  path: string;
  label: string;
  value: string;
  context: string;
  current: string;
  canApply: boolean;
  canSupplement?: boolean;
  factIds?: string[];
  asOf?: string;
}

const OTHER_MATTERS: string = 'facts.otherMatters';

function amount(raw: string): string {
  const match = /^(?:(?:人民币|[￥¥])\s*)?([0-9]{1,3}(?:[,，][0-9]{3})+|[0-9]+)(?:\.([0-9]{1,6}))?\s*(万)?\s*元?$/.exec(raw);
  if (match === null) return '';
  const integer = match[1].replace(/[,，]/g, '');
  const fraction = match[2] ?? '';
  const shift = match[3] === '万' ? 4 : 0;
  const whole = (integer + fraction.slice(0, shift).padEnd(shift, '0')).replace(/^0+(?=\d)/, '');
  const remainder = fraction.slice(shift);
  if (whole.length > 16 || remainder.length > 2) return '';
  return remainder === '' ? whole : whole + '.' + remainder;
}

function date(raw: string, partial: boolean): string {
  const full = /^([0-9]{4})\s*(?:-\s*([0-9]{1,2})\s*-\s*([0-9]{1,2})|年\s*([0-9]{1,2})\s*月\s*([0-9]{1,2})\s*日)$/.exec(raw);
  if (full !== null) {
    const normalized = full[1] + '-' + (full[2] ?? full[4]).padStart(2, '0') + '-' +
      (full[3] ?? full[5]).padStart(2, '0');
    const parsed = new Date(normalized + 'T00:00:00Z');
    return !isNaN(parsed.getTime()) && parsed.toISOString().slice(0, 10) === normalized ? normalized : '';
  }
  if (!partial) return '';
  const month = /^([0-9]{4})\s*(?:-\s*([0-9]{1,2})|年\s*([0-9]{1,2})\s*月)$/.exec(raw);
  if (month === null) return '';
  const digits = (month[2] ?? month[3]).padStart(2, '0');
  return digits >= '01' && digits <= '12' ? month[1] + '-' + digits : '';
}

export function normalizedValue(field: CourtField, quote: string, suggested?: string): string {
  const numeric = quote.normalize('NFKC').replace(/[\u200b\ufeff]/g, '').trim();
  switch (field.type) {
    case 'AMOUNT': return amount(numeric) || amount(suggested ?? '');
    case 'DATE': return date(numeric, false) || date(suggested ?? '', false);
    case 'PARTIAL_DATE': return date(numeric, true) || date(suggested ?? '', true);
    case 'RATE': {
      const rate = numeric.replace(/%$/, '').trim();
      return /^(0|[1-9][0-9]{0,15})(\.[0-9]{1,4})?$/.test(rate) && Number(rate) <= 100 ? rate : '';
    }
    case 'CHOICE':
    case 'MULTIPLE': {
      const value = suggested ?? quote;
      const choices = value.split('\n');
      if (field.type === 'CHOICE' && choices.length !== 1) return '';
      return choices.every((option: string): boolean => field.options.includes(option)) ? value : '';
    }
    case 'TEXT': return suggested ?? quote;
    default: return '';
  }
}

export function boundField(fields: CourtField[], path: string): CourtField | undefined {
  if (path.includes('*')) return undefined;
  return fields.find((item: CourtField) => item.path === path.replace(/\.[0-9]+\./, '.*.'));
}

function unlinked(start: number, end: number, value: string, context: string): CourtPrefill {
  return { kind: 'EXTRACTED', path: 'excerpt.' + start + '.' + end, label: '原文摘录', value, context,
    current: '', canApply: false };
}

function hasOriginalEvidence(candidate: CandidateElement, description: string): boolean {
  const start = candidate.source.startUtf16 ?? -1;
  const end = candidate.source.endUtf16 ?? -1;
  return candidate.pending !== true && candidate.source.kind === 'INPUT' && Number.isInteger(start) &&
    Number.isInteger(end) && start >= 0 && end > start && end <= description.length &&
    description.slice(start, end) === candidate.value && candidate.value.trim() !== '';
}

export function matchesExistingRow(group: string, index: string, inputs: CourtInput[], description: string,
  candidates: CandidateElement[]): boolean {
  const rows = courtRows(group, inputs);
  if (!rows.some((row: number): boolean => row.toString() === index)) return false;
  const identity = group + '.' + index + (group === 'signatures' ? '.signatory' : '.name');
  const current = inputs.find((item: CourtInput): boolean => item.path === identity)?.value.trim() ?? '';
  const proposed = new Set<string>(candidates.filter((item: CandidateElement): boolean =>
    item.code === identity && hasOriginalEvidence(item, description)).map((item: CandidateElement): string =>
    item.value.trim()));
  if (current !== '' && proposed.size > 0 && (proposed.size !== 1 || !proposed.has(current))) return false;
  return rows.length === 1 || (current !== '' && proposed.size === 1 && proposed.has(current));
}

export function courtPrefill(fields: CourtField[], inputs: CourtInput[],
  description: string, candidates: CandidateElement[]): CourtPrefill[] {
  const reviewed: CourtPrefill[] = [];
  for (const candidate of candidates) {
    if (!hasOriginalEvidence(candidate, description)) continue;
    const start = candidate.source.startUtf16 ?? -1;
    const end = candidate.source.endUtf16 ?? -1;

    const context = description.slice(Math.max(0, start - 30), Math.min(description.length, end + 30));
    const row = /^(.*?)\.([0-9]+)\./.exec(candidate.code);
    const field = boundField(fields, candidate.code);
    let value = field === undefined ? '' : normalizedValue(field, candidate.value, candidate.suggestedValue);
    if (row !== null && !matchesExistingRow(row[1], row[2], inputs, description, candidates)) value = '';
    if (field === undefined || value === '' || field.type === 'REFERENCES') {
      reviewed.push(unlinked(start, end, candidate.value, context));
      continue;
    }

    const partyLabel = row?.[1] === 'parties.plaintiff' ? '原告 · ' :
      row?.[1] === 'parties.defendant' ? '被告 · ' : row?.[1] === 'parties.thirdParty' ? '第三人 · ' : '';
    reviewed.push({
      kind: 'EXTRACTED',
      path: candidate.code,
      label: partyLabel + field.label,
      value,
      context,
      current: inputs.find((input: CourtInput) => input.path === candidate.code)?.value ?? '',
      canApply: true,
      factIds: candidate.factIds
    });
  }
  const unique: CourtPrefill[] = [];
  for (let index = 0; index < reviewed.length; index++) {
    const item = reviewed[index];
    if (item.canApply && reviewed.some((other: CourtPrefill): boolean =>
      other.path === item.path && other.value !== item.value)) {
      unique.push({ kind: 'EXTRACTED', path: 'conflict.' + index, label: item.label + ' · 待人工核对', value: item.value,
        context: item.context, current: item.current, canApply: false, factIds: item.factIds });
    } else if (!unique.some((other: CourtPrefill): boolean => other.path === item.path)) {
      unique.push(item);
    }
  }
  return unique;
}

export function courtFactReview(fields: CourtField[], inputs: CourtInput[], description: string,
  candidates: CandidateElement[], facts: CourtSourceFact[], complete: boolean,
  derived: CourtDerivedElement[] = []): CourtPrefill[] {
  const result = courtPrefill(fields, inputs, description, candidates);
  if (facts.length === 0) return result;
  const sources = new Map<string, string>();
  const contexts = new Map<string, string>();
  const canAppend = complete && fields.some((field: CourtField): boolean =>
    field.path === OTHER_MATTERS && field.type === 'TEXT');
  for (const fact of facts) {
    const verified = fact.evidence.filter((ref: CourtSourceReference): boolean =>
      ref.startUtf16 >= 0 && ref.endUtf16 > ref.startUtf16 && ref.endUtf16 <= description.length &&
      description.slice(ref.startUtf16, ref.endUtf16) === ref.quote);
    if (verified.length === 0) continue;
    sources.set(fact.id, Array.from(new Set<string>(verified.map((ref: CourtSourceReference): string => ref.quote)))
      .join('\n'));
    const excerpts = verified.map((ref: CourtSourceReference): string =>
      description.slice(Math.max(0, ref.startUtf16 - 18), Math.min(description.length, ref.endUtf16 + 18)));
    contexts.set(fact.id, Array.from(new Set<string>(excerpts)).join('\n'));
  }
  if (complete) {
    for (const item of derived) {
      const field = boundField(fields, item.code);
      if (item.origin !== 'DERIVED' || field === undefined || item.basedOn.length === 0 ||
        !item.basedOn.every((id: string): boolean => contexts.has(id))) continue;
      const value = normalizedValue(field, item.value);
      if (value === '') continue;
      const previous = result.findIndex((row: CourtPrefill) => row.path === item.code);
      // A relative date may also have a legacy mapping that quotes the exact date.
      if (previous >= 0 && (item.rule !== 'PROVISION_ON_LOAN_DATE' || result[previous].value !== value)) continue;
      const proposal: CourtPrefill = { kind: 'DERIVED', path: item.code, label: field.label, value, context: '',
        current: inputs.find((input: CourtInput) => input.path === item.code)?.value ?? '',
        canApply: true, factIds: item.basedOn, asOf: item.asOf };
      if (previous < 0) result.push(proposal);
      else result[previous] = proposal;
    }
  }
  const mapped = new Set<string>();
  for (const item of result) {
    const quotes: string[] = [];
    for (const id of item.factIds ?? []) {
      const source = contexts.get(id);
      if (source === undefined) continue;
      quotes.push(source);
      if (item.canApply) mapped.add(id);
    }
    if (quotes.length > 0) item.context = quotes.join('\n');
  }
  for (const fact of facts) {
    const source = sources.get(fact.id);
    if (source === undefined || mapped.has(fact.id)) continue;
    const related = candidates.some((item: CandidateElement): boolean => item.factIds?.includes(fact.id) === true);
    result.push({ kind: 'EXTRACTED', path: 'source.' + fact.id, label: fact.label, value: source,
      context: contexts.get(fact.id) ?? '', current: '', canApply: false, canSupplement: canAppend && !related });
  }
  return result;
}

export function initiallySelectedCourtPrefill(reviewed: CourtPrefill[]): string[] {
  return reviewed.filter((item: CourtPrefill) => item.kind === 'EXTRACTED' && item.canApply && item.current.trim() === '')
    .map((item: CourtPrefill) => item.path);
}

export interface CourtGapReview {
  questions: CourtFieldGap[];
  defaults: CourtPrefill[];
}

export function courtGapReview(fields: CourtField[], inputs: CourtInput[], gaps: CourtFieldGap[]): CourtGapReview {
  const questions: CourtFieldGap[] = [];
  const defaults: CourtPrefill[] = [];
  const seen = new Set<string>();
  for (const gap of gaps) {
    if (seen.has(gap.path) || inputs.some((input: CourtInput) => input.path === gap.path && input.value.trim() !== '')) {
      continue;
    }
    const field = boundField(fields, gap.path);
    if (field === undefined) continue;
    const match = /^(.*?)\.([0-9]+)\./.exec(gap.path);
    const row = match === null ? 0 : Number(match[2]);
    const condition = field.when?.replace('.*.', '.' + row.toString() + '.');
    const currentCondition = inputs.find((input: CourtInput) => input.path === condition)?.value.trim() ?? '';
    if (currentCondition !== '' && !appliesToCourtField(field, row, inputs, fields)) continue;
    seen.add(gap.path);
    const group = match?.[1];
    const title = group === 'parties.plaintiff' ? '原告' : group === 'parties.defendant' ? '被告' :
      group === 'parties.thirdParty' ? '第三人' : group === 'signatures' ? '签署人' : '';
    const label = title === '' ? field.label : title + ' ' + (row + 1).toString() + ' · ' + field.label;
    if ((gap.reason === 'REQUIRED_MISSING' && field.required) || gap.reason === 'NOT_MENTIONED') {
      questions.push({ path: gap.path, label, reason: gap.reason });
    } else if (gap.reason === 'CONFIRM_DEFAULT' && gap.origin === 'DEFAULT' && gap.defaultValue === '否' &&
      !field.required && field.type === 'CHOICE' && field.options.length === 2 &&
      field.options.includes('是') && field.options.includes('否')) {
      defaults.push({ kind: 'DEFAULT', path: gap.path, label, value: gap.defaultValue, context: '', current: '',
        canApply: true });
    }
  }
  return { questions, defaults };
}

export function adoptCourtPrefill(inputs: CourtInput[], reviewed: CourtPrefill[], selected: string[],
  fields: CourtField[] = []): CourtInput[] {
  const proposed = reviewed.filter((item: CourtPrefill) => item.canApply && selected.includes(item.path) &&
    !inputs.some((input: CourtInput) => input.path === item.path && input.value.trim() !== ''))
    .map((item: CourtPrefill): CourtInput => ({ path: item.path, value: item.value }));
  const prospective = inputs.filter((input: CourtInput) => !proposed.some((item: CourtInput) => item.path === input.path))
    .concat(proposed);
  const newValues = proposed.filter((item: CourtInput): boolean => {
    const role = item.path === 'facts.contract.lender' || item.path === 'facts.contract.borrower';
    if (role && reviewed.some((row: CourtPrefill) => row.path === item.path && row.kind === 'DERIVED') &&
      !prospective.some((entry: CourtInput) => /^parties\.(plaintiff|defendant|thirdParty)\.[0-9]+\.name$/.test(entry.path) &&
        entry.value.trim() === item.value.trim())) return false;
    if (fields.length === 0) return true;
    const field = boundField(fields, item.path);
    const row = /\.([0-9]+)\./.exec(item.path);
    return field !== undefined && appliesToCourtField(field, row === null ? 0 : Number(row[1]), prospective, fields);
  });
  const updated = inputs.filter((input: CourtInput) => !newValues.some((item: CourtInput) => item.path === input.path))
    .concat(newValues);
  const extras = reviewed.filter((item: CourtPrefill): boolean =>
    item.canSupplement === true && selected.includes(item.path));
  if (extras.length === 0) return updated;
  const note = updated.find((item: CourtInput): boolean => item.path === OTHER_MATTERS)?.value ?? '';
  const seen = new Set<string>(note.split('\n').map((line: string): string => line.trim()));
  const additions: string[] = [];
  for (const item of extras) {
    for (const line of item.value.split('\n')) {
      const key = line.trim();
      if (key === '' || seen.has(key)) continue;
      seen.add(key);
      additions.push(line);
    }
  }
  if (additions.length === 0) return updated;
  const prefix = note === '' || note.endsWith('\n') ? note : note + '\n';
  return updated.filter((item: CourtInput): boolean => item.path !== OTHER_MATTERS)
    .concat({ path: OTHER_MATTERS, value: prefix + additions.join('\n') });
}
