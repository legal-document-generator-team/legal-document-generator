import type { CourtField, CourtInput } from './DocumentApi';
import type { CandidateElement } from './ElementReviewModel';
import { appliesToCourtField, courtRows } from './CourtFormDraft';

export interface CourtPrefill {
  path: string;
  label: string;
  value: string;
  context: string;
  current: string;
  canApply: boolean;
}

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

function normalizedValue(field: CourtField, quote: string, suggested?: string): string {
  switch (field.type) {
    case 'AMOUNT': return amount(quote.trim());
    case 'DATE': return date(quote.trim(), false);
    case 'PARTIAL_DATE': return date(quote.trim(), true);
    case 'RATE': {
      const rate = quote.trim().replace(/[%％]$/, '').trim();
      return /^(0|[1-9][0-9]{0,15})(\.[0-9]{1,4})?$/.test(rate) ? rate : '';
    }
    case 'CHOICE':
    case 'MULTIPLE': {
      const value = suggested ?? quote;
      const choices = value.split('\n');
      if (field.type === 'CHOICE' && choices.length !== 1) return '';
      return choices.every((option: string): boolean => field.options.includes(option)) ? value : '';
    }
    case 'TEXT': return quote;
    default: return '';
  }
}

function boundField(fields: CourtField[], path: string): CourtField | undefined {
  if (path.includes('*')) return undefined;
  return fields.find((item: CourtField) => item.path === path.replace(/\.[0-9]+\./, '.*.'));
}

function unlinked(start: number, end: number, value: string, context: string): CourtPrefill {
  return { path: 'excerpt.' + start + '.' + end, label: '原文摘录', value, context, current: '', canApply: false };
}

export function courtPrefill(fields: CourtField[], inputs: CourtInput[],
  description: string, candidates: CandidateElement[]): CourtPrefill[] {
  const reviewed: CourtPrefill[] = [];
  for (const candidate of candidates) {
    const start = candidate.source.startUtf16 ?? -1;
    const end = candidate.source.endUtf16 ?? -1;
    if (candidate.pending === true || candidate.source.kind !== 'INPUT' || !Number.isInteger(start) ||
      !Number.isInteger(end) || start < 0 || end <= start || end > description.length ||
      description.slice(start, end) !== candidate.value || candidate.value.trim() === '') continue;

    const context = description.slice(Math.max(0, start - 30), Math.min(description.length, end + 30));
    const row = /^(.*?)\.([0-9]+)\./.exec(candidate.code);
    const field = boundField(fields, candidate.code);
    let value = field === undefined ? '' : normalizedValue(field, candidate.value, candidate.suggestedValue);
    if (row !== null) {
      const rows = courtRows(row[1], inputs);
      if (rows.length !== 1 || rows[0].toString() !== row[2]) value = '';
    }
    if (field === undefined || value === '' || field.type === 'REFERENCES') {
      reviewed.push(unlinked(start, end, candidate.value, context));
      continue;
    }

    const partyLabel = row?.[1] === 'parties.plaintiff' ? '原告 · ' :
      row?.[1] === 'parties.defendant' ? '被告 · ' : row?.[1] === 'parties.thirdParty' ? '第三人 · ' : '';
    reviewed.push({
      path: candidate.code,
      label: partyLabel + field.label,
      value,
      context,
      current: inputs.find((input: CourtInput) => input.path === candidate.code)?.value ?? '',
      canApply: true
    });
  }
  const unique: CourtPrefill[] = [];
  for (let index = 0; index < reviewed.length; index++) {
    const item = reviewed[index];
    if (item.canApply && reviewed.some((other: CourtPrefill): boolean =>
      other.path === item.path && other.value !== item.value)) {
      unique.push({ path: 'conflict.' + index, label: item.label + ' · 待人工核对', value: item.value,
        context: item.context, current: item.current, canApply: false });
    } else if (!unique.some((other: CourtPrefill): boolean => other.path === item.path)) {
      unique.push(item);
    }
  }
  return unique;
}

export function adoptCourtPrefill(inputs: CourtInput[], reviewed: CourtPrefill[], selected: string[],
  fields: CourtField[] = []): CourtInput[] {
  const proposed = reviewed.filter((item: CourtPrefill) => item.canApply && selected.includes(item.path) &&
    !inputs.some((input: CourtInput) => input.path === item.path && input.value.trim() !== ''))
    .map((item: CourtPrefill): CourtInput => ({ path: item.path, value: item.value }));
  const prospective = inputs.filter((input: CourtInput) => !proposed.some((item: CourtInput) => item.path === input.path))
    .concat(proposed);
  const newValues = proposed.filter((item: CourtInput): boolean => {
    if (fields.length === 0) return true;
    const field = boundField(fields, item.path);
    const row = /\.([0-9]+)\./.exec(item.path);
    return field !== undefined && appliesToCourtField(field, row === null ? 0 : Number(row[1]), prospective, fields);
  });
  return inputs.filter((input: CourtInput) => !newValues.some((item: CourtInput) => item.path === input.path))
    .concat(newValues);
}
