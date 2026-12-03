// D01 generation task tracking (SPEC-05 / AC05).
// The tracker never resubmits an active task, keeps terminal states, and lets the
// user retry with a new idempotency key only after failure or timeout.

export type GenerationState = 'idle' | 'submitting' | 'queued' | 'running' | 'succeeded' | 'failed' | 'timed_out';

export interface GenerationSubmitRequest {
  snapshotId: string;
  reviewerId: string;
  expectedRevision?: number;
}

export interface GenerationSubmitResult {
  taskId: string;
}

export interface GenerationTaskStatus {
  status: string;
  failureCode?: string;
}

export interface GenerationGateway {
  submitGeneration(documentId: string, versionId: string, request: GenerationSubmitRequest,
    idempotencyKey: string, previousTaskId?: string): Promise<GenerationSubmitResult>;
  getTaskStatus(taskId: string): Promise<GenerationTaskStatus>;
}

export class GenerationTaskTracker {
  private gateway: GenerationGateway;
  private documentId: string;
  private versionId: string;
  private snapshotId: string;
  private canGenerateNow: () => boolean;
  private expectedRevision?: number;
  private stateValue: GenerationState = 'idle';
  private taskIdValue: string = '';
  private failureCodeValue: string = '';

  constructor(gateway: GenerationGateway, documentId: string, versionId: string, snapshotId: string,
    canGenerateNow: () => boolean, expectedRevision?: number) {
    this.gateway = gateway;
    this.documentId = documentId;
    this.versionId = versionId;
    this.snapshotId = snapshotId;
    this.canGenerateNow = canGenerateNow;
    this.expectedRevision = expectedRevision;
  }

  get state(): GenerationState {
    return this.stateValue;
  }

  get taskId(): string {
    return this.taskIdValue;
  }

  get failureCode(): string {
    return this.failureCodeValue;
  }

  resume(taskId: string): void {
    this.taskIdValue = taskId;
    this.stateValue = 'queued';
  }

  canRetry(): boolean {
    return this.stateValue === 'failed' || this.stateValue === 'timed_out';
  }

  async submit(reviewerId: string, idempotencyKey: string, previousTaskId?: string): Promise<void> {
    if (this.stateValue === 'succeeded') {
      throw new Error('generation already succeeded for this snapshot');
    }
    if (this.isActive()) {
      // The same client action replayed while the task is active keeps the original task.
      return;
    }
    if (!this.canGenerateNow()) {
      throw new Error('a confirmed snapshot is required before generation');
    }
    this.stateValue = 'submitting';
    try {
      const request: GenerationSubmitRequest = { snapshotId: this.snapshotId, reviewerId: reviewerId };
      if (this.expectedRevision !== undefined) request.expectedRevision = this.expectedRevision;
      const result: GenerationSubmitResult = await this.gateway.submitGeneration(
        this.documentId, this.versionId, request, idempotencyKey, previousTaskId);
      this.taskIdValue = result.taskId;
      this.failureCodeValue = '';
      this.stateValue = 'queued';
    } catch (error) {
      this.stateValue = 'idle';
      if (error instanceof Error) {
        throw error;
      }
      throw new Error('generation submission failed');
    }
  }

  async retry(reviewerId: string, idempotencyKey: string): Promise<void> {
    if (!this.canRetry()) {
      throw new Error('retry requires a failed or timed out task');
    }
    const previous = this.taskIdValue;
    const previousState = this.stateValue;
    const previousFailure = this.failureCodeValue;
    try {
      await this.submit(reviewerId, idempotencyKey, previous);
    } catch (error) {
      this.taskIdValue = previous;
      this.failureCodeValue = previousFailure;
      this.stateValue = previousState;
      if (error instanceof Error) throw error;
      throw new Error('generation retry failed');
    }
  }

  async refresh(): Promise<void> {
    if (this.taskIdValue === '' || this.isTerminal()) {
      return;
    }
    const status: GenerationTaskStatus = await this.gateway.getTaskStatus(this.taskIdValue);
    this.applyStatus(status);
  }

  private applyStatus(status: GenerationTaskStatus): void {
    if (status.status === 'QUEUED') {
      this.stateValue = 'queued';
    } else if (status.status === 'RUNNING') {
      this.stateValue = 'running';
    } else if (status.status === 'SUCCEEDED') {
      this.stateValue = 'succeeded';
    } else if (status.status === 'FAILED') {
      this.stateValue = 'failed';
      this.failureCodeValue = status.failureCode !== undefined ? status.failureCode : '';
    } else if (status.status === 'TIMED_OUT') {
      this.stateValue = 'timed_out';
    }
  }

  private isActive(): boolean {
    return this.stateValue === 'queued' || this.stateValue === 'running' || this.stateValue === 'submitting';
  }

  private isTerminal(): boolean {
    return this.stateValue === 'succeeded' || this.stateValue === 'failed' || this.stateValue === 'timed_out';
  }
}
