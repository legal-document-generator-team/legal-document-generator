import type { ReviewListGateway, MyReviewTaskSummary } from './ReviewContracts';

// Demo backend for 陈's review list page (T09.2). Returns static fixtures by
// scenario key. Not a real network call; replaces with 徐's review-tasks endpoint
// once wiring is confirmed.

export class FakeReviewListGateway implements ReviewListGateway {
  private scenario: string;

  constructor(scenario: string) {
    this.scenario = scenario;
  }

  async fetchMyTasks(_nextCursor?: string): Promise<{
    tasks: MyReviewTaskSummary[];
    nextCursor?: string;
  }> {
    // Simulate a small latency so the loading state is visible.
    await new Promise(resolve => setTimeout(resolve, 200));

    switch (this.scenario) {
      case 'denied':
        throw new Error('ACTION_FORBIDDEN: 当前用户无审核任务查看权');
      case 'unavailable':
        throw new Error('SERVICE_UNAVAILABLE: 审核服务暂时不可用');
      case 'empty':
        return { tasks: [] };
      case 'ready':
      default:
        return {
          tasks: [
            {
              reviewTaskId: 'rt-demo-001',
              documentId: 'doc-demo-001',
              versionId: 'ver-demo-001',
              versionNo: 1,
              documentType: 'D01',
              status: 'OPEN',
              assignedReviewerId: 'me',
              currentRevision: 3
            },
            {
              reviewTaskId: 'rt-demo-002',
              documentId: 'doc-demo-002',
              versionId: 'ver-demo-002',
              versionNo: 2,
              documentType: 'D01',
              status: 'DECIDED',
              assignedReviewerId: 'me',
              currentRevision: 7,
              decidedAt: '2026-11-30T10:00:00Z',
              decision: 'APPROVED'
            },
            {
              reviewTaskId: 'rt-demo-003',
              documentId: 'doc-demo-003',
              versionId: 'ver-demo-003',
              versionNo: 1,
              documentType: 'D01',
              status: 'DECIDED',
              assignedReviewerId: 'me',
              currentRevision: 4,
              decidedAt: '2026-11-29T15:30:00Z',
              decision: 'REJECTED',
              opinion: '事实描述不清，请补充关键证据日期。'
            }
          ]
        };
    }
  }
}
