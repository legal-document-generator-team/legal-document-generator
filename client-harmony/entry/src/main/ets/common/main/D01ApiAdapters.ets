// Adapts the D01 HTTPS API to the main flow model.

import { ApiFailure, DocumentApi } from './DocumentApi';
import type { DocumentContext } from './DocumentApi';
import { documentName } from './D01Display';
import { SessionFailure } from './SessionRestorer';
import type { DraftGateway, DraftSaveRequest } from './DraftEditSession';
import type { ValidationGateway } from './DraftValidationGate';
import type { ConfirmationGateway } from './ConfirmationCoordinator';
import type { GenerationGateway, GenerationSubmitRequest, GenerationSubmitResult, GenerationTaskStatus } from './GenerationTaskTracker';
import type {
  AuthGateway,
  DocumentDetail,
  DocumentGateway,
  DocumentSummary,
  FormFields,
  LoginResult,
  ManualReviewGateway,
  ReviewSubmissionRequest,
  ReviewSubmissionResult,
  ReviewerSummary,
  RevisionResult
} from './D01FlowContracts';
import type { CandidateElement, ReviewedElement } from './ElementReviewModel';
import type { ExportGateway, ExportResponse } from './ExportDownload';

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
    try {
      await this.api.getMe();
    } catch (error) {
      if (error instanceof ApiFailure && error.status === 401) {
        throw new SessionFailure(401, '登录已失效');
      }
      throw new Error('暂时无法验证登录状态');
    }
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
    idempotencyKey: string, previousTaskId?: string): Promise<GenerationSubmitResult> {
    return this.api.createGenerationTask(documentId, versionId, request, idempotencyKey, previousTaskId);
  }

  async getTaskStatus(taskId: string): Promise<GenerationTaskStatus> {
    return this.api.getTaskStatus(taskId);
  }
}

interface ExtractionRequest {
  documentId: string;
  versionId: string;
  revision: number;
  key: string;
  taskId: string;
}

export class D01ApiDocumentGateway implements DocumentGateway, ManualReviewGateway {
  private api: DocumentApi;
  private drafts: D01ApiDraftGateway;
  private extraction: ExtractionRequest | null = null;

  constructor(api: DocumentApi, drafts: D01ApiDraftGateway) {
    this.api = api;
    this.drafts = drafts;
  }

  async listDocuments(): Promise<DocumentSummary[]> {
    const documents: DocumentSummary[] = [];
    let cursor = '';
    do {
      const page = await this.api.readDocumentPage(cursor);
      for (const item of page.documents) {
        documents.push(this.summarize(item));
      }
      const next = page.nextCursor ?? '';
      if (next !== '' && next === cursor) throw new Error('文书分页返回了重复游标');
      cursor = next;
    } while (cursor !== '');
    return documents.sort((a: DocumentSummary, b: DocumentSummary) =>
      (Date.parse(b.createdAt ?? '') || 0) - (Date.parse(a.createdAt ?? '') || 0));
  }

  async createDocument(templateVersionId: string, title?: string, documentType?: string): Promise<DocumentSummary> {
    const created = await this.api.createDocument(templateVersionId, title);
    const summary = this.summarize(created, documentType);
    summary.canEdit = true;
    summary.canGenerate = true;
    summary.canExport = true;
    return summary;
  }

  private summarize(item: DocumentContext, selectedType?: string): DocumentSummary {
    const documentType = item.documentType?.trim() || selectedType;
    return {
      documentId: item.documentId,
      versionId: item.versionId,
      versionNo: item.versionNo,
      revision: item.revision,
      status: item.status,
      label: documentName(item.title, item.createdAt, documentType),
      documentType: documentType,
      title: item.title,
      createdAt: item.createdAt,
      canEdit: item.canEdit,
      canGenerate: item.canGenerate,
      canExport: item.canExport,
      canManageGrants: item.canManageGrants,
      canDelete: item.canDelete
    };
  }

  async loadDocument(documentId: string, versionId: string): Promise<DocumentDetail> {
    const version = await this.api.readVersion(documentId, versionId);
    const elements: CandidateElement[] = [];
    if (version.courtForm !== true && (version.status === 'DRAFT' || version.status === 'CONFIRMED')) {
      for (const saved of version.elements ?? []) {
        elements.push({ code: saved.code, value: saved.value, source: { kind: saved.sourceKind }, pending: saved.pending });
      }
    }
    const detail: DocumentDetail = { factText: version.factText ?? '', elements: elements, revision: version.revision, status: version.status, body: version.body,
      versionNo: version.versionNo,
      currentSnapshotId: version.currentSnapshotId ?? undefined,
      activeGenerationTaskId: version.activeGenerationTaskId ?? undefined,
      courtForm: version.courtForm };
    if (version.templateVersionId) detail.templateVersionId = version.templateVersionId;
    if (version.reviewTaskId) detail.reviewTaskId = version.reviewTaskId;
    return detail;
  }

  async readFormFields(documentId: string, versionId: string): Promise<FormFields> {
    return this.api.readFormFields(documentId, versionId);
  }

  async submitForReview(documentId: string, versionId: string,
    request: ReviewSubmissionRequest): Promise<ReviewSubmissionResult> {
    return this.api.submitForReview(documentId, versionId, request);
  }

  async extractElements(documentId: string, versionId: string, expectedRevision?: number,
    idempotencyKey?: string): Promise<CandidateElement[]> {
    if (expectedRevision === undefined || idempotencyKey === undefined) {
      throw new Error('请先保存草稿后提取');
    }
    let pending = this.extraction;
    if (pending === null || pending.documentId !== documentId || pending.versionId !== versionId ||
      pending.revision !== expectedRevision) {
      pending = { documentId: documentId, versionId: versionId, revision: expectedRevision,
        key: idempotencyKey, taskId: '' };
      this.extraction = pending;
    }
    try {
      if (pending.taskId === '') {
        pending.taskId = await this.api.createExtractionTask(documentId, versionId, expectedRevision, pending.key);
      }
      for (let attempt = 0; attempt < 30; attempt++) {
        const result = await this.api.getExtractionResult(pending.taskId, expectedRevision);
        if (result !== null) {
          this.extraction = null;
          return result;
        }
        await new Promise<void>((resolve: () => void) => { setTimeout(resolve, 1000); });
      }
    } catch (error) {
      if (error instanceof ApiFailure && error.status < 500) this.extraction = null;
      if (error instanceof Error) throw error;
      throw new Error('要素提取未完成');
    }
    throw new Error('要素仍在提取中，可继续查询本次任务');
  }

  async listReviewers(documentId: string, _versionId: string): Promise<ReviewerSummary[]> {
    const reviewers: ReviewerSummary[] = [];
    let cursor = '';
    do {
      const page = await this.api.listReviewers(documentId, cursor);
      for (const reviewer of page.reviewers) {
        reviewers.push({ reviewerId: reviewer.reviewerId, displayName: reviewer.displayName });
      }
      const next = page.nextCursor ?? '';
      if (next !== '' && next === cursor) throw new Error('审核人分页返回了重复游标');
      cursor = next;
    } while (cursor !== '');
    return reviewers;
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
