import type { CourtExtractionReview, CourtField, CourtInput, CourtSourceReference } from './DocumentApi';
import { courtLedgerReview } from './CourtLedgerReview';
import type { CourtLedgerExcerpt } from './CourtLedgerReview';
import { boundField, courtFactReview, courtGapReview, courtPrefill } from './CourtFormPrefill';
import type { CourtPrefill } from './CourtFormPrefill';
import { additionalFacts, candidateEvidence, factEvidence, verifiedEvidence } from './CaseFactReview';
import type { FactAction, FactReviewRow } from './CaseFactReview';

export interface CourtCaseReview {
  rows: FactReviewRow[];
  proposals: Map<string, CourtPrefill>;
}

function group(path: string): string {
  if (path.startsWith('parties.plaintiff.')) return '原告';
  if (path.startsWith('parties.defendant.')) return '被告';
  if (path.startsWith('parties.thirdParty.')) return '第三人';
  if (path.startsWith('parties.agents.')) return '委托诉讼代理人';
  if (path.startsWith('claims.')) return '诉讼请求';
  if (path.startsWith('facts.')) return '借款与还款';
  if (path.startsWith('signatures.')) return '署名';
  return '';
}

function legacyEvidence(excerpts: CourtLedgerExcerpt[], source: string): CourtSourceReference[] {
  return verifiedEvidence(source, excerpts.map((excerpt: CourtLedgerExcerpt): CourtSourceReference => {
    return { quote: excerpt.quote, startUtf16: excerpt.start,
      endUtf16: excerpt.start + excerpt.quote.length };
  }));
}

function proposalAction(item: CourtPrefill): FactAction {
  if (!item.canApply || item.current.trim() !== '') return 'view';
  if (item.kind === 'DERIVED') return 'derived';
  if (item.kind === 'DEFAULT') return 'default';
  return 'apply';
}

export function buildCourtCaseReview(fields: CourtField[], inputs: CourtInput[], source: string,
  review: CourtExtractionReview): CourtCaseReview {
  const result: CourtCaseReview = { rows: [], proposals: new Map<string, CourtPrefill>() };
  if (review.ledger !== undefined) {
    const legacy = courtLedgerReview(fields, inputs, source, review);
    for (const section of legacy.groups) {
      for (const row of section.rows) {
        if (row.state === 'CONFLICT') {
          for (const choice of row.choices) {
            const proposal = choice.proposal;
            if (proposal !== undefined) result.proposals.set(choice.key, proposal);
            result.rows.push({ id: choice.key, path: row.path, label: row.label, group: group(row.path),
              value: choice.value, current: row.current, action: proposal === undefined ? 'view' : 'choice',
              evidence: legacyEvidence(choice.excerpts, source) });
          }
        } else {
          const proposal = row.proposal;
          if (proposal !== undefined) result.proposals.set(row.path, proposal);
          result.rows.push({ id: row.path, path: row.path, label: row.label, group: group(row.path),
            value: row.value, current: row.current, action: row.state === 'ASK' ? 'fill' :
              proposal === undefined ? 'view' : proposalAction(proposal), evidence: legacyEvidence(row.excerpts, source) });
        }
      }
    }
    for (const item of legacy.unused) {
      result.rows.push({ id: 'fact:legacy:' + item.excerpt.start.toString() + ':' + item.type, path: '',
        label: item.label, group: '原文事实', value: item.excerpt.quote, current: '', action: 'view',
        evidence: legacyEvidence([item.excerpt], source) });
    }
    return result;
  }

  const rows = courtFactReview(fields, inputs, source, review.candidates, review.facts, true, review.complete ? review.derived : []);
  const gaps = courtGapReview(fields, inputs, review.complete ? review.gaps : []);
  for (const item of rows.concat(gaps.defaults)) {
    if (item.path.startsWith('source.')) {
      if (review.unmappedFactIds === undefined) {
        const id = item.path.substring('source.'.length);
        result.rows.push({ id: 'fact:' + id, path: 'facts.otherMatters', label: item.label, group: '补充事实',
          value: item.value, current: '', action: item.canSupplement === true && review.complete ? 'supplement' : 'view',
          evidence: factEvidence(review, [id], source) });
      }
      continue;
    }
    const candidate = review.candidates.find(value => value.code === item.path);
    const evidence = item.kind === 'EXTRACTED' && candidate !== undefined
      ? candidateEvidence(review, candidate, source) : factEvidence(review, item.factIds ?? [], source);
    const action = item.kind === 'EXTRACTED' && evidence.length === 0 ? 'view' : proposalAction(item);
    if (action !== 'view') result.proposals.set(item.path, item);
    result.rows.push({ id: item.path, path: item.path, label: item.label, group: group(item.path),
      value: item.value, current: item.current, action: action, evidence: evidence });
  }
  for (const gap of gaps.questions) {
    result.rows.push({ id: 'fill:' + gap.path, path: gap.path, label: gap.label, group: group(gap.path),
      value: '', current: '', action: 'fill', evidence: [] });
  }
  for (const conflict of review.conflicts ?? []) {
    const field = boundField(fields, conflict.path);
    if (field === undefined) continue;
    const current = inputs.find((item: CourtInput): boolean => item.path === conflict.path)?.value ?? '';
    for (let index = 0; index < conflict.candidates.length; index++) {
      const candidate = conflict.candidates[index];
      const id = 'choice:' + conflict.path + ':' + index.toString();
      const evidence = candidateEvidence(review, candidate, source);
      const proposal = courtPrefill(fields, inputs, source, [candidate]).find(item => item.path === conflict.path);
      const usable = proposal !== undefined && proposal.canApply && current.trim() === '' && evidence.length > 0;
      if (proposal !== undefined && usable) result.proposals.set(id, proposal);
      result.rows.push({ id: id, path: conflict.path, label: field.label, group: group(conflict.path),
        value: proposal?.value ?? candidate.value, current: current, action: usable ? 'choice' : 'view',
        evidence: evidence });
    }
  }
  result.rows = result.rows.concat(additionalFacts(review, source, review.narrativePath ?? ''));
  return result;
}
