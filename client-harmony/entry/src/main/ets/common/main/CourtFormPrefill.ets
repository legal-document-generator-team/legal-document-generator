import type { CourtField, CourtInput } from './DocumentApi';
import type { CandidateElement } from './ElementReviewModel';
import { appliesToCourtField, courtRows } from './CourtFormDraft';

export interface CourtPrefill {
  path: string;
  label: string;
  value: string;
  context: string;
  current: string;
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
  const full = /^([0-9]{4})(?:-([0-9]{1,2})-([0-9]{1,2})|年([0-9]{1,2})月([0-9]{1,2})日)$/.exec(raw);
  if (full !== null) {
    const normalized = full[1] + '-' + (full[2] ?? full[4]).padStart(2, '0') + '-' +
      (full[3] ?? full[5]).padStart(2, '0');
    const parsed = new Date(normalized + 'T00:00:00Z');
    return !isNaN(parsed.getTime()) && parsed.toISOString().slice(0, 10) === normalized ? normalized : '';
  }
  if (!partial) return '';
  const month = /^([0-9]{4})(?:-([0-9]{1,2})|年([0-9]{1,2})月)$/.exec(raw);
  if (month === null) return '';
  const digits = (month[2] ?? month[3]).padStart(2, '0');
  return digits >= '01' && digits <= '12' ? month[1] + '-' + digits : '';
}

function normalizedValue(field: CourtField, quote: string): string {
  switch (field.type) {
    case 'AMOUNT': return amount(quote.trim());
    case 'DATE': return date(quote.trim(), false);
    case 'PARTIAL_DATE': return date(quote.trim(), true);
    case 'TEXT': return quote;
    default: return '';
  }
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

    const row = /^(parties\.(?:plaintiff|defendant))\.0\.name$/.exec(candidate.code);
    if (row !== null) {
      const rows = courtRows(row[1], inputs);
      if (rows.length !== 1 || rows[0] !== 0) continue;
    }
    const path = row === null ? candidate.code : row[1] + '.*.name';
    const field = fields.find((item: CourtField) => item.path === path);
    if (field === undefined || !appliesToCourtField(field, 0, inputs, fields) ||
      reviewed.some((item: CourtPrefill) => item.path === candidate.code)) continue;
    const value = normalizedValue(field, candidate.value);
    if (value === '') continue;

    const partyLabel = row === null ? '' : row[1] === 'parties.plaintiff' ? '原告 · ' : '被告 · ';
    reviewed.push({
      path: candidate.code,
      label: partyLabel + field.label,
      value,
      context: description.slice(Math.max(0, start - 12), Math.min(description.length, end + 12)),
      current: inputs.find((input: CourtInput) => input.path === candidate.code)?.value ?? ''
    });
  }
  return reviewed;
}

export function adoptCourtPrefill(inputs: CourtInput[], reviewed: CourtPrefill[], selected: string[]): CourtInput[] {
  const newValues = reviewed.filter((item: CourtPrefill) => selected.includes(item.path) &&
    !inputs.some((input: CourtInput) => input.path === item.path && input.value.trim() !== ''));
  return inputs.filter((input: CourtInput) => !newValues.some((item: CourtPrefill) => item.path === input.path))
    .concat(newValues.map((item: CourtPrefill): CourtInput => ({ path: item.path, value: item.value })));
}
