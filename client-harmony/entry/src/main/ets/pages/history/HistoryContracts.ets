// T09.2 / SPEC-08: document version history with review outcome per version.
// API target: GET /documents/{documentId}/versions +
//             GET /documents/{documentId}/versions/{versionId}/trace

export type DocumentVersionStatus =
  | 'DRAFT' | 'CONFIRMED' | 'PENDING_REVIEW' | 'APPROVED' | 'REJECTED';

export interface HistoryVersionSummary {
  versionId: string;
  versionNo: number;
  status: DocumentVersionStatus;
  revision: number;
  parentVersionId?: string;
  reviewTaskId?: string;
  decision?: 'APPROVED' | 'REJECTED';
  opinion?: string;
  reviewDecidedAt?: string;
}

export interface HistoryGateway {
  /**
   * Fetch the caller's permitted version list for one document.
   * Server filters out versions whose current status would not be visible
   * to the caller under current permissions (SPEC-08 / AC08).
   */
  fetchVersions(documentId: string): Promise<HistoryVersionSummary[]>;
}

// Demo-only implementation. Real adapter will be wired once 徐 / 吕 expose
// the version read and trace endpoints.
export class FakeHistoryGateway implements HistoryGateway {
  private scenario: string;
  constructor(scenario: string = 'ready') {
    this.scenario = scenario;
  }

  async fetchVersions(_documentId: string): Promise<HistoryVersionSummary[]> {
    await new Promise(resolve => setTimeout(resolve, 200));
    switch (this.scenario) {
      case 'denied':
        throw new Error('NOT_FOUND: 文书不存在或当前无权查看');
      case 'empty':
        return [];
      case 'ready':
      default:
        return [
          {
            versionId: 'ver-demo-v1',
            versionNo: 1,
            status: 'APPROVED',
            revision: 8,
            reviewTaskId: 'rt-demo-001',
            decision: 'APPROVED',
            reviewDecidedAt: '2026-11-30T10:00:00Z'
          },
          {
            versionId: 'ver-demo-v2',
            versionNo: 2,
            status: 'REJECTED',
            revision: 5,
            parentVersionId: 'ver-demo-v1',
            reviewTaskId: 'rt-demo-002',
            decision: 'REJECTED',
            opinion: '请补充被告送达地址。',
            reviewDecidedAt: '2026-12-01T09:30:00Z'
          },
          {
            versionId: 'ver-demo-v3',
            versionNo: 3,
            status: 'PENDING_REVIEW',
            revision: 3,
            parentVersionId: 'ver-demo-v2',
            reviewTaskId: 'rt-demo-003'
          },
          {
            versionId: 'ver-demo-v4',
            versionNo: 4,
            status: 'CONFIRMED',
            revision: 1,
            parentVersionId: 'ver-demo-v2'
          },
          {
            versionId: 'ver-demo-v5',
            versionNo: 5,
            status: 'DRAFT',
            revision: 0,
            parentVersionId: 'ver-demo-v4'
          }
        ];
    }
  }
}
