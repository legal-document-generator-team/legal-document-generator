// T09.2 / SPEC-07: assigned-reviewer task list and decision action.
// Routing belongs to 陶; this file is the page component and its contracts only.
// Real backend adapter will be supplied when 徐 exposes the review APIs.

export type ReviewTaskStatus = 'OPEN' | 'DECIDED';
export type ReviewDecision = 'APPROVED' | 'REJECTED';

export interface MyReviewTaskSummary {
  reviewTaskId: string;
  documentId: string;
  versionId: string;
  versionNo: number;
  documentType: string; // e.g. 'D01'
  status: ReviewTaskStatus;
  assignedReviewerId: string;
  currentRevision: number;
  decidedAt?: string;
  decision?: ReviewDecision;
  opinion?: string;
}

export interface ReviewListGateway {
  /**
   * Fetch the caller's assigned review tasks. Supports pagination through nextCursor.
   * Only returns tasks the caller has the right to see (SPEC-07 D-17).
   */
  fetchMyTasks(nextCursor?: string): Promise<{
    tasks: MyReviewTaskSummary[];
    nextCursor?: string;
  }>;
}

export interface ReviewDecisionGateway {
  /**
   * Submit an approve or reject decision. REJECTED requires a non-blank opinion.
   * The server will re-check reviewer eligibility, version revision and permissions
   * inside its own transaction (徐's JdbcReviewService.decide()).
   */
  decide(
    reviewTaskId: string,
    expectedRevision: number,
    decision: ReviewDecision,
    opinion?: string
  ): Promise<{
    reviewTaskId: string;
    versionId: string;
    newRevision: number;
    status: ReviewDecision;
  }>;
}
