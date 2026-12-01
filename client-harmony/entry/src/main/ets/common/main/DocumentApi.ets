// D01 client API adapter over the existing ApiClient/Transport layer.
// It parses the documented envelope, maps 409 on draft saves to DraftSaveFailure and
// never retries writes.

import { ApiClient, MemorySession } from '../network/ApiClient';
import type { TransportResponse } from '../network/ApiClient';
import { DraftSaveFailure } from './DraftEditSession';
import type { DraftSaveRequest } from './DraftEditSession';
import type { ValidationIssue, ValidationResponse } from './DraftValidationGate';
import type { GenerationSubmitRequest, GenerationSubmitResult, GenerationTaskStatus } from './GenerationTaskTracker';
import type { ReviewedElement } from './ElementReviewModel';
import type { ExportResponse } from './ExportDownload';

export interface LoginResult {
  accessToken: string;
}

export interface DocumentContext {
  documentId: string;
  versionId: string;
  versionNo: number;
  revision: number;
  status: string;
}

export interface DraftSaveResult {
  revision: number;
  status: string;
}

// Fields omitted from the patch stay unchanged; an explicit null clears a field only
// where the contract allows it; `elements` replaces the whole element set.
export interface DraftPatch {
  factText?: string;
  elements?: ReviewedElement[] | null;
  manualBody?: string | null;
}

interface DraftPatchBody {
  expectedRevision: number;
  factText?: string;
  elements?: ReviewedElement[] | null;
  manualBody?: string | null;
}

interface LoginBody {
  loginName: string;
  password: string;
}

interface CreateDocumentBody {
  templateVersionId: string;
}

interface RevisionBody {
  expectedRevision: number;
}

export interface ConfirmationResult {
  snapshotId: string;
  revision: number;
  status: string;
}

export class ApiFailure extends Error {
  readonly status: number;
  readonly code: string;

  constructor(status: number, code: string, message: string) {
    super(message);
    this.name = 'ApiFailure';
    this.status = status;
    this.code = code;
  }
}

interface ErrorBody {
  code: string;
  message: string;
}

interface ErrorEnvelope {
  error?: ErrorBody;
}

interface LoginData {
  accessToken: string;
  tokenType: string;
}

interface LoginEnvelope {
  data?: LoginData;
}

interface DocumentData {
  documentId: string;
  versionId: string;
  versionNo: number;
  revision: number;
  status: string;
}

interface DocumentEnvelope {
  data?: DocumentData;
}

interface DraftData {
  revision: number;
  status: string;
}

interface DraftEnvelope {
  data?: DraftData;
}

interface ValidationData {
  valid: boolean;
  issues: ValidationIssue[];
  revision: number;
}

interface ValidationEnvelope {
  data?: ValidationData;
}

interface ConfirmationData {
  snapshotId: string;
  revision: number;
  status: string;
}

interface ConfirmationEnvelope {
  data?: ConfirmationData;
}

interface TaskData {
  taskId: string;
}

interface TaskEnvelope {
  data?: TaskData;
}

interface AiTaskData {
  taskId: string;
  status: string;
  failureCode?: string;
}

interface AiTaskEnvelope {
  data?: AiTaskData;
}

function responseText(response: TransportResponse): string {
  return typeof response.body === 'string' ? response.body : '';
}

function isSuccess(status: number): boolean {
  return status >= 200 && status < 300;
}

function parseFailure(response: TransportResponse): ApiFailure {
  let code: string = 'HTTP_' + response.status;
  let message: string = 'request failed';
  const text: string = responseText(response);
  if (text.length > 0) {
    try {
      const envelope: ErrorEnvelope = JSON.parse(text) as ErrorEnvelope;
      if (envelope.error !== undefined) {
        code = envelope.error.code;
        message = envelope.error.message;
      }
    } catch (ignored) {
      // Keep the generic message when the body is not the documented JSON envelope.
    }
  }
  return new ApiFailure(response.status, code, message);
}

export class DocumentApi {
  private client: ApiClient;
  private session: MemorySession;
  private origin: string;

  constructor(client: ApiClient, session: MemorySession, origin: string) {
    this.client = client;
    this.session = session;
    this.origin = origin;
  }

  async login(loginName: string, password: string): Promise<LoginResult> {
    const payload: LoginBody = { loginName: loginName, password: password };
    const response: TransportResponse = await this.client.request({
      method: 'POST',
      path: '/api/v1/sessions',
      jsonBody: JSON.stringify(payload)
    });
    if (!isSuccess(response.status)) {
      throw parseFailure(response);
    }
    const envelope: LoginEnvelope = JSON.parse(responseText(response)) as LoginEnvelope;
    if (envelope.data === undefined) {
      throw new ApiFailure(response.status, 'INVALID_RESPONSE', 'login response had no data');
    }
    this.session.setToken(this.origin, envelope.data.accessToken);
    return { accessToken: envelope.data.accessToken };
  }

  async logout(): Promise<void> {
    const response: TransportResponse = await this.client.request({
      method: 'DELETE',
      path: '/api/v1/sessions/current'
    });
    if (!isSuccess(response.status)) {
      throw parseFailure(response);
    }
  }

  async createDocument(templateVersionId: string): Promise<DocumentContext> {
    const payload: CreateDocumentBody = { templateVersionId: templateVersionId };
    const response: TransportResponse = await this.client.request({
      method: 'POST',
      path: '/api/v1/documents',
      jsonBody: JSON.stringify(payload)
    });
    if (!isSuccess(response.status)) {
      throw parseFailure(response);
    }
    const envelope: DocumentEnvelope = JSON.parse(responseText(response)) as DocumentEnvelope;
    if (envelope.data === undefined) {
      throw new ApiFailure(response.status, 'INVALID_RESPONSE', 'document response had no data');
    }
    return envelope.data;
  }

  async saveDraft(documentId: string, versionId: string, request: DraftSaveRequest): Promise<DraftSaveResult> {
    return this.patchDraft(documentId, versionId, { factText: request.factText }, request.expectedRevision);
  }

  // API contract: omitted fields stay unchanged; an explicit null clears only where
  // allowed; `elements` replaces the whole element set for this version.
  async patchDraft(documentId: string, versionId: string, patch: DraftPatch,
    expectedRevision: number): Promise<DraftSaveResult> {
    const payload: DraftPatchBody = { expectedRevision: expectedRevision };
    if (patch.factText !== undefined) {
      payload.factText = patch.factText;
    }
    if (patch.elements !== undefined) {
      payload.elements = patch.elements;
    }
    if (patch.manualBody !== undefined) {
      payload.manualBody = patch.manualBody;
    }
    const response: TransportResponse = await this.client.request({
      method: 'PATCH',
      path: '/api/v1/documents/' + documentId + '/versions/' + versionId + '/draft',
      jsonBody: JSON.stringify(payload)
    });
    if (response.status === 409) {
      throw new DraftSaveFailure(409, 'revision conflict');
    }
    if (!isSuccess(response.status)) {
      throw parseFailure(response);
    }
    const envelope: DraftEnvelope = JSON.parse(responseText(response)) as DraftEnvelope;
    if (envelope.data === undefined) {
      throw new ApiFailure(response.status, 'INVALID_RESPONSE', 'draft response had no data');
    }
    return envelope.data;
  }

  async validate(documentId: string, versionId: string, expectedRevision: number): Promise<ValidationResponse> {
    const payload: RevisionBody = { expectedRevision: expectedRevision };
    const response: TransportResponse = await this.client.request({
      method: 'POST',
      path: '/api/v1/documents/' + documentId + '/versions/' + versionId + '/validations',
      jsonBody: JSON.stringify(payload)
    });
    if (!isSuccess(response.status)) {
      throw parseFailure(response);
    }
    const envelope: ValidationEnvelope = JSON.parse(responseText(response)) as ValidationEnvelope;
    if (envelope.data === undefined) {
      throw new ApiFailure(response.status, 'INVALID_RESPONSE', 'validation response had no data');
    }
    return envelope.data;
  }

  async confirm(documentId: string, versionId: string, expectedRevision: number): Promise<ConfirmationResult> {
    const payload: RevisionBody = { expectedRevision: expectedRevision };
    const response: TransportResponse = await this.client.request({
      method: 'POST',
      path: '/api/v1/documents/' + documentId + '/versions/' + versionId + '/confirmations',
      jsonBody: JSON.stringify(payload)
    });
    if (!isSuccess(response.status)) {
      throw parseFailure(response);
    }
    const envelope: ConfirmationEnvelope = JSON.parse(responseText(response)) as ConfirmationEnvelope;
    if (envelope.data === undefined) {
      throw new ApiFailure(response.status, 'INVALID_RESPONSE', 'confirmation response had no data');
    }
    return envelope.data;
  }

  async createGenerationTask(documentId: string, versionId: string, request: GenerationSubmitRequest,
    idempotencyKey: string): Promise<GenerationSubmitResult> {
    const response: TransportResponse = await this.client.request({
      method: 'POST',
      path: '/api/v1/documents/' + documentId + '/versions/' + versionId + '/generation-tasks',
      jsonBody: JSON.stringify(request),
      idempotencyKey: idempotencyKey
    });
    if (!isSuccess(response.status)) {
      throw parseFailure(response);
    }
    const envelope: TaskEnvelope = JSON.parse(responseText(response)) as TaskEnvelope;
    if (envelope.data === undefined) {
      throw new ApiFailure(response.status, 'INVALID_RESPONSE', 'task response had no data');
    }
    return { taskId: envelope.data.taskId };
  }

  async getTaskStatus(taskId: string): Promise<GenerationTaskStatus> {
    const response: TransportResponse = await this.client.request({
      method: 'GET',
      path: '/api/v1/ai-tasks/' + taskId
    });
    if (!isSuccess(response.status)) {
      throw parseFailure(response);
    }
    const envelope: AiTaskEnvelope = JSON.parse(responseText(response)) as AiTaskEnvelope;
    if (envelope.data === undefined) {
      throw new ApiFailure(response.status, 'INVALID_RESPONSE', 'task status response had no data');
    }
    const result: GenerationTaskStatus = { status: envelope.data.status };
    if (envelope.data.failureCode !== undefined) {
      result.failureCode = envelope.data.failureCode;
    }
    return result;
  }

  // The list envelope is still being confirmed during integration; return the raw
  // response so the page layer can adapt without inventing paging fields.
  async listDocuments(): Promise<TransportResponse> {
    const response: TransportResponse = await this.client.request({
      method: 'GET',
      path: '/api/v1/documents'
    });
    if (!isSuccess(response.status)) {
      throw parseFailure(response);
    }
    return response;
  }

  // Used by SessionRestorer to verify a restored token; the response body is not needed yet.
  async getMe(): Promise<void> {
    const response: TransportResponse = await this.client.request({
      method: 'GET',
      path: '/api/v1/me'
    });
    if (!isSuccess(response.status)) {
      throw parseFailure(response);
    }
  }

  // Frozen export contract: no body, no query, no idempotency key; only a complete
  // DOCX response is returned, and a JSON error envelope becomes ApiFailure.
  async downloadExport(documentId: string, versionId: string): Promise<ExportResponse> {
    const response: TransportResponse = await this.client.request({
      method: 'POST',
      path: '/api/v1/documents/' + documentId + '/versions/' + versionId + '/exports',
      binary: true
    });
    if (response.status !== 200) {
      throw parseFailure(response);
    }
    const body = response.body;
    const bytes: ArrayBuffer = body instanceof ArrayBuffer ? body : new ArrayBuffer(0);
    return {
      bytes: bytes,
      contentType: response.contentType !== undefined ? response.contentType : '',
      contentDisposition: response.contentDisposition !== undefined ? response.contentDisposition : '',
      contentLength: response.contentLength !== undefined ? response.contentLength : 0
    };
  }
}
