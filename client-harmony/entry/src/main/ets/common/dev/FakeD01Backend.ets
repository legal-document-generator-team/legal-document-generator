// Development-only fake backend for the D01 page flow.
// It never touches the network, a database, a model provider or real legal data.
// Replace it with an adapter over DocumentApi before any device / integration test.

import type {
  AuthGateway,
  DocumentDetail,
  DocumentGateway,
  DocumentSummary,
  LoginResult,
  RevisionResult,
  ReviewerSummary
} from '../main/D01FlowContracts';
import type { CandidateElement, ReviewedElement } from '../main/ElementReviewModel';
import { DraftSaveFailure } from '../main/DraftEditSession';
import type { DraftGateway, DraftSaveRequest, DraftSaveResult } from '../main/DraftEditSession';
import type { ValidationGateway, ValidationIssue, ValidationResponse } from '../main/DraftValidationGate';
import { ConfirmationFailure } from '../main/ConfirmationCoordinator';
import type { ConfirmationGateway, ConfirmationResult } from '../main/ConfirmationCoordinator';
import type {
  GenerationGateway,
  GenerationSubmitRequest,
  GenerationSubmitResult,
  GenerationTaskStatus
} from '../main/GenerationTaskTracker';
import { SessionFailure } from '../main/SessionRestorer';
import type { SessionContext, SessionStorage } from '../main/SessionRestorer';

interface FakeDocument {
  summary: DocumentSummary;
  factText: string;
  elements: CandidateElement[];
  savedElements: ReviewedElement[];
  revision: number;
  snapshotId: string;
  validatedRevision: number;
  validationValid: boolean;
  taskId: string;
}

// A single in-memory token shared by the fake backend, the page storage adapter and
// the session context adapter, so restore/login/logout behave consistently.
export class FakeToken {
  value: string = '';
}

export class FakeTokenStorage implements SessionStorage {
  private token: FakeToken;

  constructor(token: FakeToken) {
    this.token = token;
  }

  async read(): Promise<string> {
    return this.token.value;
  }

  async write(value: string): Promise<void> {
    this.token.value = value;
  }

  async clear(): Promise<void> {
    this.token.value = '';
  }
}

export class FakeSessionContext implements SessionContext {
  private token: FakeToken;

  constructor(token: FakeToken) {
    this.token = token;
  }

  setToken(value: string): void {
    this.token.value = value;
  }

  getToken(): string {
    return this.token.value;
  }

  clear(): void {
    this.token.value = '';
  }
}

export class FakeD01Backend implements AuthGateway, DocumentGateway, DraftGateway,
  ValidationGateway, ConfirmationGateway, GenerationGateway {
  private token: FakeToken;
  private documents: Map<string, FakeDocument> = new Map<string, FakeDocument>();
  private taskStatus: Map<string, string> = new Map<string, string>();
  private nextDocumentId: number = 2;
  private nextTaskId: number = 1;
  private nextSnapshotId: number = 1;
  private failNextTask: boolean = false;
  confirmCalls: number = 0;

  constructor(token: FakeToken) {
    this.token = token;
    const first: FakeDocument = this.createFakeDocument(
      'doc-d01-1',
      'ver-d01-1',
      'D01 民事起诉状（虚构示例）',
      '原告与被告因买卖合同发生争议（虚构示例），请仅用于本地演示。'
    );
    this.documents.set(first.summary.documentId, first);
  }

  failNextGeneration(): void {
    this.failNextTask = true;
  }

  async login(loginName: string, password: string): Promise<LoginResult> {
    if (loginName !== 'demo' || password !== 'demo123') {
      throw new Error('登录名或密码错误（演示账号 demo / demo123）');
    }
    this.token.value = 'fake-token-' + Date.now().toString();
    return { accessToken: this.token.value };
  }

  async logout(): Promise<void> {
    this.token.value = '';
  }

  async getMe(): Promise<void> {
    if (this.token.value === '') {
      throw new SessionFailure(401, 'unauthenticated');
    }
  }

  async listDocuments(): Promise<DocumentSummary[]> {
    const result: DocumentSummary[] = [];
    this.documents.forEach((document: FakeDocument) => {
      result.push(this.copySummary(document.summary));
    });
    return result;
  }

  async createDocument(templateVersionId: string): Promise<DocumentSummary> {
    const suffix: string = this.nextDocumentId.toString();
    this.nextDocumentId = this.nextDocumentId + 1;
    const document: FakeDocument = this.createFakeDocument(
      'doc-d01-' + suffix,
      'ver-d01-' + suffix,
      'D01 民事起诉状（新建 ' + suffix + '）',
      ''
    );
    this.documents.set(document.summary.documentId, document);
    return this.copySummary(document.summary);
  }

  async loadDocument(documentId: string, versionId: string): Promise<DocumentDetail> {
    const document: FakeDocument = this.requireDocument(documentId);
    const elements: CandidateElement[] = [];
    for (const element of document.elements) {
      elements.push({ code: element.code, value: element.value, source: element.source });
    }
    return { factText: document.factText, elements: elements, revision: document.revision };
  }

  async extractElements(documentId: string, versionId: string): Promise<CandidateElement[]> {
    const document: FakeDocument = this.requireDocument(documentId);
    const result: CandidateElement[] = [
      { code: 'party', value: '', source: { kind: 'UNKNOWN' } },
      { code: 'claim', value: '', source: { kind: 'UNKNOWN' } },
      {
        code: 'facts',
        value: document.factText,
        source: { kind: 'INPUT', startUtf16: 0, endUtf16: document.factText.length }
      },
      { code: 'evidence', value: '', source: { kind: 'UNKNOWN' } }
    ];
    return result;
  }

  async listReviewers(documentId: string, versionId: string): Promise<ReviewerSummary[]> {
    return [{ reviewerId: 'reviewer-1', displayName: '王审核（模拟）' }];
  }

  async saveElements(documentId: string, versionId: string, elements: ReviewedElement[],
    expectedRevision: number): Promise<RevisionResult> {
    const document: FakeDocument = this.requireDocument(documentId);
    if (document.revision !== expectedRevision) {
      throw new DraftSaveFailure(409, 'revision conflict');
    }
    const saved: ReviewedElement[] = [];
    const candidates: CandidateElement[] = [];
    for (const element of elements) {
      saved.push({
        code: element.code,
        value: element.value,
        sourceKind: element.sourceKind,
        pending: element.pending
      });
      candidates.push({ code: element.code, value: element.value, source: { kind: element.sourceKind } });
    }
    document.savedElements = saved;
    document.elements = candidates;
    document.revision = document.revision + 1;
    document.summary.revision = document.revision;
    document.validatedRevision = -1;
    document.validationValid = false;
    return { revision: document.revision, status: 'DRAFT' };
  }

  async saveDraft(documentId: string, versionId: string,
    request: DraftSaveRequest): Promise<DraftSaveResult> {
    const document: FakeDocument = this.requireDocument(documentId);
    if (document.revision !== request.expectedRevision) {
      throw new DraftSaveFailure(409, 'revision conflict');
    }
    document.factText = request.factText;
    document.revision = document.revision + 1;
    document.summary.revision = document.revision;
    document.validatedRevision = -1;
    document.validationValid = false;
    return { revision: document.revision, status: 'DRAFT' };
  }

  async validate(documentId: string, versionId: string,
    expectedRevision: number): Promise<ValidationResponse> {
    const document: FakeDocument = this.requireDocument(documentId);
    if (document.revision !== expectedRevision) {
      throw new DraftSaveFailure(409, 'revision conflict');
    }
    const issues: ValidationIssue[] = [];
    for (const code of ['party', 'claim', 'facts', 'evidence']) {
      if (!this.hasElement(document, code)) {
        issues.push({ code: code, kind: 'MISSING', message: '缺少 ' + code + ' 内容' });
      }
    }
    document.validatedRevision = expectedRevision;
    document.validationValid = issues.length === 0;
    return { valid: issues.length === 0, issues: issues, revision: expectedRevision };
  }

  async confirm(documentId: string, versionId: string,
    expectedRevision: number): Promise<ConfirmationResult> {
    this.confirmCalls = this.confirmCalls + 1;
    const document: FakeDocument = this.requireDocument(documentId);
    if (document.revision !== expectedRevision) {
      throw new ConfirmationFailure(409, 'REVISION_CONFLICT');
    }
    if (!document.validationValid || document.validatedRevision !== expectedRevision) {
      throw new ConfirmationFailure(409, 'ILLEGAL_STATE');
    }
    this.nextSnapshotId = this.nextSnapshotId + 1;
    document.snapshotId = 'snap-d01-' + this.nextSnapshotId.toString();
    document.revision = document.revision + 1;
    document.summary.revision = document.revision;
    document.summary.status = 'CONFIRMED';
    return {
      snapshotId: document.snapshotId,
      revision: document.revision,
      status: 'CONFIRMED'
    };
  }

  async submitGeneration(documentId: string, versionId: string,
    request: GenerationSubmitRequest, idempotencyKey: string): Promise<GenerationSubmitResult> {
    const document: FakeDocument = this.requireDocument(documentId);
    if (document.snapshotId === '' || document.snapshotId !== request.snapshotId) {
      throw new Error('确认快照已失效');
    }
    let currentStatus: string = '';
    if (document.taskId !== '') {
      const stored: string | undefined = this.taskStatus.get(document.taskId);
      if (stored !== undefined) {
        currentStatus = stored;
      }
    }
    if (document.taskId !== '' && currentStatus !== 'FAILED' && currentStatus !== 'TIMED_OUT') {
      return { taskId: document.taskId };
    }
    this.nextTaskId = this.nextTaskId + 1;
    document.taskId = 'task-d01-' + this.nextTaskId.toString();
    this.taskStatus.set(document.taskId, 'QUEUED');
    return { taskId: document.taskId };
  }

  async getTaskStatus(taskId: string): Promise<GenerationTaskStatus> {
    const status: string | undefined = this.taskStatus.get(taskId);
    if (status === undefined) {
      throw new Error('任务不存在');
    }
    if (status === 'QUEUED') {
      this.taskStatus.set(taskId, 'RUNNING');
      return { status: 'RUNNING' };
    }
    if (status === 'RUNNING') {
      if (this.failNextTask) {
        this.failNextTask = false;
        this.taskStatus.set(taskId, 'FAILED');
        return { status: 'FAILED', failureCode: 'SIMULATED_MODEL_ERROR' };
      }
      this.taskStatus.set(taskId, 'SUCCEEDED');
      return { status: 'SUCCEEDED' };
    }
    return { status: status };
  }

  private hasElement(document: FakeDocument, code: string): boolean {
    for (const element of document.savedElements) {
      if (element.code === code && element.value.trim() !== '') {
        return true;
      }
    }
    return false;
  }

  private requireDocument(documentId: string): FakeDocument {
    const document: FakeDocument | undefined = this.documents.get(documentId);
    if (document === undefined) {
      throw new Error('文书不存在');
    }
    return document;
  }

  private createFakeDocument(documentId: string, versionId: string, label: string,
    factText: string): FakeDocument {
    const summary: DocumentSummary = {
      documentId: documentId,
      versionId: versionId,
      versionNo: 1,
      revision: 1,
      status: 'DRAFT',
      label: label
    };
    return {
      summary: summary,
      factText: factText,
      elements: this.emptyElements(),
      savedElements: [],
      revision: 1,
      snapshotId: '',
      validatedRevision: -1,
      validationValid: false,
      taskId: ''
    };
  }

  private emptyElements(): CandidateElement[] {
    return [
      { code: 'party', value: '', source: { kind: 'UNKNOWN' } },
      { code: 'claim', value: '', source: { kind: 'UNKNOWN' } },
      { code: 'facts', value: '', source: { kind: 'INPUT', startUtf16: 0, endUtf16: 0 } },
      { code: 'evidence', value: '', source: { kind: 'UNKNOWN' } }
    ];
  }

  private copySummary(summary: DocumentSummary): DocumentSummary {
    return {
      documentId: summary.documentId,
      versionId: summary.versionId,
      versionNo: summary.versionNo,
      revision: summary.revision,
      status: summary.status,
      label: summary.label
    };
  }
}
