// D01 candidate element review (SPEC-03 / AC03).
// Fields without input evidence stay pending; manual corrections are marked MANUAL
// and a confirmed snapshot is an immutable copy.

export type ElementSourceKind = 'INPUT' | 'MANUAL' | 'UNKNOWN';

export interface ElementSource {
  kind: ElementSourceKind;
  startUtf16?: number;
  endUtf16?: number;
}

export interface CandidateElement {
  code: string;
  value: string;
  suggestedValue?: string;
  factIds?: string[];
  parts?: string[];
  source: ElementSource;
  pending?: boolean;
}

export interface ReviewedElement {
  code: string;
  value: string;
  sourceKind: ElementSourceKind;
  pending: boolean;
}

export class ElementReviewModel {
  private items: ReviewedElement[] = [];

  constructor(candidates: CandidateElement[]) {
    for (const candidate of candidates) {
      this.items.push({
        code: candidate.code,
        value: candidate.value,
        sourceKind: candidate.source.kind,
        pending: candidate.pending ?? (candidate.value.trim() === '' || candidate.source.kind === 'UNKNOWN')
      });
    }
  }

  get elements(): ReviewedElement[] {
    return this.items;
  }

  pendingCodes(): string[] {
    const result: string[] = [];
    for (const item of this.items) {
      if (item.pending) {
        result.push(item.code);
      }
    }
    return result;
  }

  isComplete(): boolean {
    return this.pendingCodes().length === 0;
  }

  setValue(code: string, value: string): void {
    const item: ReviewedElement | undefined = this.find(code);
    if (item === undefined) {
      throw new Error('unknown element: ' + code);
    }
    item.value = value;
    item.sourceKind = 'MANUAL';
    item.pending = value.trim() === '';
  }

  // Returns a copy so a later edit cannot change an already confirmed set.
  snapshot(): ReviewedElement[] {
    const copy: ReviewedElement[] = [];
    for (const item of this.items) {
      copy.push({
        code: item.code,
        value: item.value,
        sourceKind: item.sourceKind,
        pending: item.pending
      });
    }
    return copy;
  }

  private find(code: string): ReviewedElement | undefined {
    for (const item of this.items) {
      if (item.code === code) {
        return item;
      }
    }
    return undefined;
  }
}
