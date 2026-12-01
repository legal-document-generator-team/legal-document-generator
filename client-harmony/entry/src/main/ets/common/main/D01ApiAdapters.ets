// Real-API adapters that let D01FlowModel run against the Java service through
// DocumentApi. Only endpoints whose fields are defined in the API contract are
// implemented; the rest fail explicitly instead of inventing shapes.

import { DocumentApi } from './DocumentApi';
import type { DraftGateway, DraftSaveRequest } from './DraftEditSession';
import type { ValidationGateway } from './DraftValidationGate';
import type { ConfirmationGateway } from './ConfirmationCoordinator';
import type { GenerationGateway, GenerationSubmitRequest, GenerationSubmitResult, GenerationTaskStatus } from './GenerationTaskTracker';
import type {
  AuthGateway,
  DocumentDetail,
  DocumentGateway,
  DocumentSummary,
  LoginResult,
  ReviewerSummary,
  RevisionResult
} from './D01FlowContracts';
import type { CandidateElement, ReviewedElement } from './ElementReviewModel';
import type { ExportGateway, ExportResponse } from './ExportDownload';

// Raised when the server contract for an operation is not published yet.
export class ContractPendingError extends Error {
  readonly operation: string;

  constructor(operation: string) {
    super(operation + ' 接口契约尚未确认，等待服务端开放');
    this.name = 'ContractPendingError';
    this.operation = operation;
  }
}

export class D01ApiAuthGateway implements AuthGateway {
  private api: DocumentApi;

  constructor(api: DocumentApi) {
    this.api = api;
  }

  async login(loginName: string, password: string): Promise<LoginResult> {
    const result = await this.api.login(loginName, password);
    return { accessToken: result.accessToken };
  }

  async logout(): Promise<void> {
    await this.api.logout();
  }

  async getMe(): Promise<void> {
    await this.api.getMe();
  }
}

export class D01ApiDraftGateway implements DraftGateway {
  private api: DocumentApi;

  constructor(api: DocumentApi) {
    this.api = api;
  }

  async saveDraft(documentId: string, versionId: string, request: DraftSaveRequest): Promise<RevisionResult> {
    const result = await this.api.saveDraft(documentId, versionId, request);
    return { revision: result.revision, status: result.status };
  }

  async saveElements(documentId: string, versionId: string, elements: ReviewedElement[],
    expectedRevision: number): Promise<RevisionResult> {
    const result = await this.api.patchDraft(documentId, versionId, { elements: elements }, expectedRevision);
    return { revision: result.revision, status: result.status };
  }
}

export class D01ApiValidationGateway implements ValidationGateway {
  private api: DocumentApi;

  constructor(api: DocumentApi) {
    this.api = api;
  }

  async validate(documentId: string, versionId: string, expectedRevision: number) {
    return this.api.validate(documentId, versionId, expectedRevision);
  }
}

export class D01ApiConfirmationGateway implements ConfirmationGateway {
  private api: DocumentApi;

  constructor(api: DocumentApi) {
    this.api = api;
  }

  async confirm(documentId: string, versionId: string, expectedRevision: number) {
    return this.api.confirm(documentId, versionId, expectedRevision);
  }
}

export class D01ApiGenerationGateway implements GenerationGateway {
  private api: DocumentApi;

  constructor(api: DocumentApi) {
    this.api = api;
  }

  async submitGeneration(documentId: string, versionId: string, request: GenerationSubmitRequest,
    idempotencyKey: string): Promise<GenerationSubmitResult> {
    return this.api.createGenerationTask(documentId, versionId, request, idempotencyKey);
  }

  async getTaskStatus(taskId: string): Promise<GenerationTaskStatus> {
    return this.api.getTaskStatus(taskId);
  }
}

export class D01ApiDocumentGateway implements DocumentGateway {
  private api: DocumentApi;
  private drafts: D01ApiDraftGateway;

  constructor(api: DocumentApi, drafts: D01ApiDraftGateway) {
    this.api = api;
    this.drafts = drafts;
  }

  async listDocuments(): Promise<DocumentSummary[]> {
    // GET /documents is documented but its list envelope fields are still pending.
    throw new ContractPendingError('文书列表');
  }

  async createDocument(templateVersionId: string): Promise<DocumentSummary> {
    const created = await this.api.createDocument(templateVersionId);
    return {
      documentId: created.documentId,
      versionId: created.versionId,
      versionNo: created.versionNo,
      revision: created.revision,
      status: created.status,
      label: 'D01 · ' + created.documentId
    };
  }

  async loadDocument(documentId: string, versionId: string): Promise<DocumentDetail> {
    // The version payload shape (factText/elements/revision) is not yet published.
    throw new ContractPendingError('打开文书');
  }

  async extractElements(documentId: string, versionId: string): Promise<CandidateElement[]> {
    // Extraction is asynchronous (202 + task id); the result shape is pending.
    throw new ContractPendingError('要素提取');
  }

  async listReviewers(documentId: string, versionId: string): Promise<ReviewerSummary[]> {
    throw new ContractPendingError('审核人列表');
  }

  async saveElements(documentId: string, versionId: string, elements: ReviewedElement[],
    expectedRevision: number): Promise<RevisionResult> {
    return this.drafts.saveElements(documentId, versionId, elements, expectedRevision);
  }
}

export class D01ApiExportGateway implements ExportGateway {
  private api: DocumentApi;

  constructor(api: DocumentApi) {
    this.api = api;
  }

  async downloadExport(documentId: string, versionId: string): Promise<ExportResponse> {
    return this.api.downloadExport(documentId, versionId);
  }
}
