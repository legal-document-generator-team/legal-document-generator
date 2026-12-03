// T09.3 / D-23: read-only, document-scoped management presentation.
// The gateway must check current server permissions on every request/page. This model
// never grants rights, reads body/trace/audit data, or submits a reassignment.

export interface OpenTaskSummary {
  reviewTaskId: string;
  versionNo: number;
  reviewerId: string;
  revision: number;
}

export interface ReviewerSummary {
  reviewerId: string;
  displayName: string;
}

export interface TaskPage {
  tasks: OpenTaskSummary[];
  nextCursor: string | null;
}

export interface ReviewerPage {
  reviewers: ReviewerSummary[];
  nextCursor: string | null;
}

export interface ReviewManagementGateway {
  readTasks(documentId: string, cursor: string | null): Promise<TaskPage>;
  readReviewers(documentId: string, cursor: string | null): Promise<ReviewerPage>;
}

export class ManagementQueryFailure extends Error {
  readonly status: number;

  constructor(status: number) {
    super('Management query failed');
    this.name = 'ManagementQueryFailure';
    this.status = status;
  }
}

export type QueryStatus = 'idle' | 'loading' | 'ready' | 'empty' |
  'unauthenticated' | 'denied' | 'error' | 'invalid_document';

export interface ReviewManagementView {
  documentId: string;
  status: QueryStatus;
  message: string;
  tasks: OpenTaskSummary[];
  reviewers: ReviewerSummary[];
  canLoadTasks: boolean;
  canLoadReviewers: boolean;
  isDemo: boolean;
}

function uuid(value: string): boolean {
  return typeof value === 'string' &&
    /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value);
}

function taskProjection(row: OpenTaskSummary): OpenTaskSummary {
  if (row === null || !uuid(row.reviewTaskId) || !uuid(row.reviewerId) ||
    !Number.isSafeInteger(row.versionNo) || row.versionNo < 1 ||
    !Number.isSafeInteger(row.revision) || row.revision < 0) {
    throw new Error('Invalid management response');
  }
  return { reviewTaskId: row.reviewTaskId, versionNo: row.versionNo,
    reviewerId: row.reviewerId, revision: row.revision };
}

function reviewerProjection(row: ReviewerSummary): ReviewerSummary {
  if (row === null || !uuid(row.reviewerId) || typeof row.displayName !== 'string') {
    throw new Error('Invalid management response');
  }
  return { reviewerId: row.reviewerId, displayName: row.displayName };
}

export class ReviewManagementModel {
  private gateway: ReviewManagementGateway;
  private demonstration: boolean;
  private documentId: string = '';
  private status: QueryStatus = 'idle';
  private tasks: OpenTaskSummary[] = [];
  private reviewers: ReviewerSummary[] = [];
  private taskCursor: string | null = null;
  private reviewerCursor: string | null = null;
  private taskCursors: string[] = [];
  private reviewerCursors: string[] = [];
  private epoch: number = 0;

  constructor(gateway: ReviewManagementGateway, isDemo: boolean = false) {
    this.gateway = gateway;
    this.demonstration = isDemo;
  }

  setDocument(value: string): void {
    const selected: string = value.trim();
    if (selected === this.documentId) {
      return;
    }
    this.epoch++;
    this.documentId = selected;
    this.resetRows();
    this.status = 'idle';
  }

  clear(): void {
    this.epoch++;
    this.documentId = '';
    this.resetRows();
    this.status = 'idle';
  }

  view(): ReviewManagementView {
    const available: boolean = this.status === 'ready' || this.status === 'empty';
    return {
      documentId: this.documentId, status: this.status, message: this.message(),
      tasks: this.tasks.map(taskProjection), reviewers: this.reviewers.map(reviewerProjection),
      canLoadTasks: available && this.taskCursor !== null,
      canLoadReviewers: available && this.reviewerCursor !== null,
      isDemo: this.demonstration
    };
  }

  async refresh(): Promise<void> {
    if (this.status === 'loading') {
      return;
    }
    this.resetRows();
    if (!uuid(this.documentId)) {
      this.status = 'invalid_document';
      return;
    }
    const request: number = ++this.epoch;
    const documentId: string = this.documentId;
    this.status = 'loading';
    try {
      const taskPage: TaskPage = await this.gateway.readTasks(documentId, null);
      if (request !== this.epoch) {
        return;
      }
      const tasks: OpenTaskSummary[] = taskPage.tasks.map(taskProjection);
      const taskCursor: string | null = this.cursor(taskPage.nextCursor, []);
      const reviewerPage: ReviewerPage = await this.gateway.readReviewers(documentId, null);
      if (request !== this.epoch) {
        return;
      }
      const reviewers: ReviewerSummary[] = reviewerPage.reviewers.map(reviewerProjection);
      const reviewerCursor: string | null = this.cursor(reviewerPage.nextCursor, []);
      // Publish together: a rejection from either query cannot leave a partial old view.
      this.tasks = tasks;
      this.reviewers = reviewers;
      this.taskCursor = taskCursor;
      this.reviewerCursor = reviewerCursor;
      this.taskCursors = taskCursor === null ? [] : [taskCursor];
      this.reviewerCursors = reviewerCursor === null ? [] : [reviewerCursor];
      this.ready();
    } catch (error) {
      this.fail(request, error instanceof ManagementQueryFailure ? error.status : 0);
    }
  }

  async loadMoreTasks(): Promise<void> {
    await this.loadMore(true);
  }

  async loadMoreReviewers(): Promise<void> {
    await this.loadMore(false);
  }

  private async loadMore(taskQuery: boolean): Promise<void> {
    const view: ReviewManagementView = this.view();
    if (taskQuery ? !view.canLoadTasks : !view.canLoadReviewers) {
      return;
    }
    const request: number = this.epoch;
    const documentId: string = this.documentId;
    this.status = 'loading';
    try {
      if (taskQuery) {
        const page: TaskPage = await this.gateway.readTasks(documentId, this.taskCursor);
        if (request !== this.epoch) {
          return;
        }
        const rows: OpenTaskSummary[] = page.tasks.map(taskProjection);
        const next: string | null = this.cursor(page.nextCursor, this.taskCursors);
        for (const row of rows) {
          const index: number = this.tasks.findIndex((current: OpenTaskSummary) => current.reviewTaskId === row.reviewTaskId);
          if (index < 0) {
            this.tasks.push(row);
          } else {
            this.tasks[index] = row;
          }
        }
        this.taskCursor = next;
        if (next !== null) {
          this.taskCursors.push(next);
        }
      } else {
        const page: ReviewerPage = await this.gateway.readReviewers(documentId, this.reviewerCursor);
        if (request !== this.epoch) {
          return;
        }
        const rows: ReviewerSummary[] = page.reviewers.map(reviewerProjection);
        const next: string | null = this.cursor(page.nextCursor, this.reviewerCursors);
        for (const row of rows) {
          const index: number = this.reviewers.findIndex((current: ReviewerSummary) => current.reviewerId === row.reviewerId);
          if (index < 0) {
            this.reviewers.push(row);
          } else {
            this.reviewers[index] = row;
          }
        }
        this.reviewerCursor = next;
        if (next !== null) {
          this.reviewerCursors.push(next);
        }
      }
      this.ready();
    } catch (error) {
      this.fail(request, error instanceof ManagementQueryFailure ? error.status : 0);
    }
  }

  private cursor(value: string | null, seen: string[]): string | null {
    if (value === null || value === '') {
      return null;
    }
    if (typeof value !== 'string' || seen.includes(value)) {
      throw new Error('Invalid pagination response');
    }
    return value;
  }

  private resetRows(): void {
    this.tasks = [];
    this.reviewers = [];
    this.taskCursor = null;
    this.reviewerCursor = null;
    this.taskCursors = [];
    this.reviewerCursors = [];
  }

  private ready(): void {
    this.status = this.tasks.length === 0 && this.reviewers.length === 0 &&
      this.taskCursor === null && this.reviewerCursor === null ? 'empty' : 'ready';
  }

  private fail(request: number, status: number): void {
    if (request !== this.epoch) {
      return;
    }
    this.resetRows();
    this.status = status === 401 ? 'unauthenticated' :
      status === 403 || status === 404 ? 'denied' : 'error';
  }

  private message(): string {
    switch (this.status) {
      case 'loading': return '正在查询…';
      case 'ready': return '仅显示管理查询所需信息，结果可能变化，请按需刷新。';
      case 'empty': return '暂无开放待审任务或合格审核人。';
      case 'unauthenticated': return '会话已失效，请重新登录。';
      case 'denied': return '无法访问该文书或管理权限已变更。';
      case 'error': return '查询失败，请稍后重试。';
      case 'invalid_document': return '请输入有效的文书编号。';
      default: return '请选择文书并查询。';
    }
  }
}
