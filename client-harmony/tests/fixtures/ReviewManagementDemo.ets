import { ManagementQueryFailure } from './ReviewManagementModel';
import type { ReviewManagementGateway, TaskPage, ReviewerPage } from './ReviewManagementModel';

// Local, synthetic D-23 responses for page development only. No transport, session or database.
export const DEMO_DOCUMENT_ID: string = 'd2300000-0000-4000-8000-000000000001';

export class DemoReviewManagementGateway implements ReviewManagementGateway {
  private scenario: string;

  constructor(scenario: string = 'ready') {
    this.scenario = scenario;
  }

  private check(documentId: string): void {
    if (this.scenario === 'unauthenticated') {
      throw new ManagementQueryFailure(401);
    }
    if (documentId !== DEMO_DOCUMENT_ID || this.scenario === 'denied') {
      throw new ManagementQueryFailure(404);
    }
    if (this.scenario !== 'ready' && this.scenario !== 'empty') {
      throw new ManagementQueryFailure(503);
    }
  }

  async readTasks(documentId: string, cursor: string | null): Promise<TaskPage> {
    this.check(documentId);
    if (this.scenario === 'empty') {
      return { tasks: [], nextCursor: null };
    }
    if (cursor === null) {
      return {
        tasks: [{
          reviewTaskId: 'd2300000-0000-4000-8000-000000000101',
          versionNo: 1,
          reviewerId: 'd2300000-0000-4000-8000-000000000201',
          revision: 3
        }],
        nextCursor: 'demo-tasks-page-2'
      };
    }
    if (cursor === 'demo-tasks-page-2') {
      return {
        tasks: [{
          reviewTaskId: 'd2300000-0000-4000-8000-000000000102',
          versionNo: 2,
          reviewerId: 'd2300000-0000-4000-8000-000000000202',
          revision: 7
        }],
        nextCursor: null
      };
    }
    throw new ManagementQueryFailure(400);
  }

  async readReviewers(documentId: string, cursor: string | null): Promise<ReviewerPage> {
    this.check(documentId);
    if (this.scenario === 'empty') {
      return { reviewers: [], nextCursor: null };
    }
    if (cursor === null) {
      return {
        reviewers: [{ reviewerId: 'd2300000-0000-4000-8000-000000000201', displayName: '虚构审核员甲' }],
        nextCursor: 'demo-reviewers-page-2'
      };
    }
    if (cursor === 'demo-reviewers-page-2') {
      return {
        reviewers: [{ reviewerId: 'd2300000-0000-4000-8000-000000000202', displayName: '虚构审核员乙' }],
        nextCursor: null
      };
    }
    throw new ManagementQueryFailure(400);
  }
}
