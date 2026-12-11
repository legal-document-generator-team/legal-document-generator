import type { CaseExtractionStatus, CourtExtractionReview, CourtSourceReference } from './DocumentApi';
import type { CandidateElement } from './ElementReviewModel';
import type { FormField } from './D01FlowContracts';
import type { ReviewedElement } from './ElementReviewModel';

export type FactAction = 'apply' | 'derived' | 'default' | 'choice' | 'fill' | 'supplement' | 'view';
export type FactTab = 'ready' | 'review' | 'additional';

export interface FactReviewRow {
  id: string;
  path: string;
  label: string;
  group: string;
  value: string;
  current: string;
  action: FactAction;
  evidence: CourtSourceReference[];
}

export interface FactExcerpt {
  start: number;
  end: number;
  highlights: CourtSourceReference[];
}

export function reviewDisplayValue(path: string, value: string): string {
  if (!path.startsWith('parties.') || !path.endsWith('.kind')) return value;
  if (value === 'natural') return '自然人';
  if (value === 'organization') return '法人或非法人组织';
  return value;
}

export function excerptWindows(source: string, refs: CourtSourceReference[]): FactExcerpt[] {
  const verified = verifiedEvidence(source, refs);
  const precise = verified.filter((ref: CourtSourceReference): boolean => !verified.some(
    (other: CourtSourceReference): boolean => other.startUtf16 >= ref.startUtf16 && other.endUtf16 <= ref.endUtf16 &&
      (other.startUtf16 !== ref.startUtf16 || other.endUtf16 !== ref.endUtf16)));
  return evidenceWindows(source, precise, 28);
}

function evidenceWindows(source: string, refs: CourtSourceReference[], context: number): FactExcerpt[] {
  const output: FactExcerpt[] = [];
  const ordered = verifiedEvidence(source, refs).sort((a: CourtSourceReference, b: CourtSourceReference): number =>
    a.startUtf16 - b.startUtf16 || b.endUtf16 - a.endUtf16);
  for (const ref of ordered) {
    const start = Math.max(0, ref.startUtf16 - context);
    const end = Math.min(source.length, ref.endUtf16 + context);
    const last = output[output.length - 1];
    if (last === undefined || last.end < start) {
      output.push({ start, end, highlights: [ref] });
      continue;
    }
    last.end = Math.max(last.end, end);
    const previous = last.highlights[last.highlights.length - 1];
    if (previous.endUtf16 <= ref.startUtf16) {
      last.highlights.push(ref);
    } else if (previous.endUtf16 < ref.endUtf16) {
      last.highlights[last.highlights.length - 1] = { startUtf16: previous.startUtf16, endUtf16: ref.endUtf16,
        quote: source.slice(previous.startUtf16, ref.endUtf16) };
    }
  }
  return output;
}

export function excerptPieces(source: string, window: FactExcerpt): string[] {
  const pieces: string[] = [];
  let cursor = window.start;
  for (const ref of window.highlights) {
    pieces.push(source.slice(cursor, ref.startUtf16), ref.quote);
    cursor = ref.endUtf16;
  }
  pieces.push(source.slice(cursor, window.end));
  return pieces;
}

export function appendSelectedCaseFacts(current: string, rows: FactReviewRow[], source: string): string {
  const excerpts = evidenceWindows(source, rows.flatMap((row: FactReviewRow): CourtSourceReference[] => row.evidence), 0);
  return appendCaseFacts(current, excerpts.map((excerpt: FactExcerpt): string => source.slice(excerpt.start, excerpt.end)));
}

export function verifiedEvidence(source: string, refs: CourtSourceReference[]): CourtSourceReference[] {
  return refs.filter((ref: CourtSourceReference): boolean => Number.isInteger(ref.startUtf16) &&
    Number.isInteger(ref.endUtf16) && ref.startUtf16 >= 0 && ref.endUtf16 > ref.startUtf16 &&
    ref.endUtf16 <= source.length && source.slice(ref.startUtf16, ref.endUtf16) === ref.quote);
}

export function factEvidence(review: CourtExtractionReview, ids: string[], source: string): CourtSourceReference[] {
  const found: CourtSourceReference[] = [];
  const seen = new Set<string>();
  for (const fact of review.facts) {
    if (!ids.includes(fact.id)) continue;
    for (const ref of verifiedEvidence(source, fact.evidence)) {
      const key = ref.startUtf16.toString() + ':' + ref.endUtf16.toString();
      if (seen.has(key)) continue;
      seen.add(key);
      found.push(ref);
    }
  }
  return found.sort((a: CourtSourceReference, b: CourtSourceReference): number => a.startUtf16 - b.startUtf16);
}

export function candidateEvidence(review: CourtExtractionReview, item: CandidateElement,
  source: string): CourtSourceReference[] {
  const start = item.source.startUtf16;
  const end = item.source.endUtf16;
  if (item.source.kind !== 'INPUT' || start === undefined || end === undefined) return [];
  const direct: CourtSourceReference = { startUtf16: start, endUtf16: end, quote: item.value };
  if (verifiedEvidence(source, [direct]).length === 0) return [];
  const facts = factEvidence(review, item.factIds ?? [], source);
  return [direct].concat(facts.filter((ref: CourtSourceReference): boolean =>
    ref.startUtf16 !== start || ref.endUtf16 !== end));
}

export function additionalFacts(review: CourtExtractionReview, source: string,
  path: string): FactReviewRow[] {
  const output: FactReviewRow[] = [];
  if (review.unmappedFactIds === undefined) return output;
  for (const fact of review.facts) {
    if (!review.unmappedFactIds.includes(fact.id)) continue;
    const evidence = verifiedEvidence(source, fact.evidence);
    if (evidence.length === 0) continue;
    const value = Array.from(new Set<string>(evidence.map((ref: CourtSourceReference): string => ref.quote))).join('\n');
    const pending = review.pendingFactIds?.includes(fact.id) === true;
    const group = pending ? '待匹配' : path === '' ? '原文事实' : '可补入正文';
    output.push({ id: 'fact:' + fact.id, path: path, label: fact.label, group: group, value: value,
      current: '', action: path !== '' && !pending ? 'supplement' : 'view', evidence: evidence });
  }
  return output.sort((a: FactReviewRow, b: FactReviewRow): number =>
    a.evidence[0].startUtf16 - b.evidence[0].startUtf16);
}

export function contractFactRows(review: CourtExtractionReview, fields: FormField[],
  saved: ReviewedElement[], source: string): FactReviewRow[] {
  const output: FactReviewRow[] = [];
  for (const field of fields) {
    const current = saved.find((item: ReviewedElement): boolean => item.code === field.code)?.value ?? '';
    const conflicts = review.conflicts?.find(item => item.path === field.code);
    const candidates = conflicts?.candidates ?? review.candidates.filter(item => item.code === field.code && item.value !== '');
    if (candidates.length === 0) {
      const derived = review.derived.find(item => item.code === field.code && item.origin === 'DERIVED');
      const proof = derived === undefined ? [] : factEvidence(review, derived.basedOn, source);
      if (derived !== undefined && derived.basedOn.length > 0 &&
        derived.basedOn.every((id: string): boolean => factEvidence(review, [id], source).length > 0) &&
        (field.options === undefined || field.options === null || field.options.includes(derived.value))) {
        output.push({ id: 'derived:' + field.code, path: field.code, label: field.label ?? field.code,
          group: field.group ?? '', value: derived.value, current: current,
          action: current.trim() === '' ? 'derived' : 'view', evidence: proof });
        continue;
      }
      if (field.required && current.trim() === '') {
        output.push({ id: 'fill:' + field.code, path: field.code, label: field.label ?? field.code, group: field.group ?? '',
          value: '', current: '', action: 'fill', evidence: [] });
      }
      continue;
    }
    for (let index = 0; index < candidates.length; index++) {
      const item = candidates[index];
      const evidence = candidateEvidence(review, item, source);
      const parts = item.parts ?? [item.value];
      const valid = evidence.length > 0 && parts.length > 0 && parts.every((part: string): boolean =>
        part.trim() !== '' && evidence.some((ref: CourtSourceReference): boolean => ref.quote.includes(part)));
      const value = valid ? parts.join('\n') : item.value;
      const action: FactAction = valid && current.trim() === '' &&
        (field.options === undefined || field.options === null || field.options.includes(value))
        ? (candidates.length > 1 ? 'choice' : 'apply') : 'view';
      output.push({ id: field.code + ':' + index.toString(), path: field.code, label: field.label ?? field.code,
        group: field.group ?? '', value: value, current: current, action: action, evidence: evidence });
    }
  }
  return output.concat(additionalFacts(review, source, review.narrativePath ?? ''));
}

export function appendCaseFacts(current: string, snippets: string[]): string {
  const seen = new Set<string>(current.split(/\r?\n/).map((line: string): string => line.trim()));
  const appended: string[] = [];
  for (const snippet of snippets) {
    for (const line of snippet.split(/\r?\n/)) {
      const key = line.trim();
      if (key === '' || seen.has(key)) continue;
      seen.add(key);
      appended.push(line);
    }
  }
  if (appended.length === 0) return current;
  return current + (current === '' || current.endsWith('\n') ? '' : '\n') + appended.join('\n');
}

export function factTab(row: FactReviewRow): FactTab {
  if (row.id.startsWith('fact:')) return 'additional';
  return row.action === 'apply' ? 'ready' : 'review';
}

export function selectFactRow(rows: FactReviewRow[], selected: string[], row: FactReviewRow, checked: boolean): string[] {
  const retained = selected.filter((id: string): boolean => id !== row.id &&
    (row.action !== 'choice' || !rows.some((other: FactReviewRow): boolean =>
      other.id === id && other.path === row.path && other.action === 'choice')));
  return checked && row.action !== 'view' && row.action !== 'fill' ? retained.concat(row.id) : retained;
}

export function caseProgress(state: CaseExtractionStatus): string {
  const coverage = state.review?.coverage ?? [];
  const processed = coverage.filter(item => item.status !== 'PENDING').length;
  if (state.running) {
    const stage = state.phase === 'MAP' ? '正在匹配表单' : state.phase === 'AUDIT' ? '正在逐段查漏' : '正在提取原文事实';
    return stage + (coverage.length === 0 ? '…' : ' · 已核对 ' + processed.toString() + '/' + coverage.length.toString() + ' 段');
  }
  if (state.review?.complete === true) return '';
  const pending = coverage.length - processed;
  const unmapped = state.review?.pendingFactIds?.length ?? 0;
  const details = pending > 0 ? ' · ' + pending.toString() + ' 段待核对' : '';
  const mapping = unmapped > 0 ? ' · ' + unmapped.toString() + ' 条事实待匹配' : '';
  return '提取未完成，可先采用已有结果' + details + mapping;
}

export function pendingSourceRows(review: CourtExtractionReview, source: string): FactReviewRow[] {
  return review.coverage.filter(item => item.status === 'PENDING').flatMap((item): FactReviewRow[] => {
    const quote = source.slice(item.startUtf16, item.endUtf16);
    const proof: CourtSourceReference = { quote: quote,
      startUtf16: item.startUtf16, endUtf16: item.endUtf16 };
    if (verifiedEvidence(source, [proof]).length === 0) return [];
    return [{ id: 'pending:' + item.segmentId, path: '', label: '尚待核对的原文', group: '未处理段落',
      value: quote, current: '', action: 'view', evidence: [proof] }];
  });
}
