// D01 client API adapter over the existing ApiClient/Transport layer.
// It parses the documented envelope, maps 409 on draft saves to DraftSaveFailure and
// never retries writes.

import { ApiClient, MemorySession } from '../network/ApiClient';
import type { TransportResponse } from '../network/ApiClient';
import { DraftSaveFailure } from './DraftEditSession';
import type { DraftSaveRequest } from './DraftEditSession';
import type { ValidationIssue, ValidationResponse } from './DraftValidationGate';
import type { GenerationSubmitRequest, GenerationSubmitResult, GenerationTaskStatus } from './GenerationTaskTracker';
import type { CandidateElement, ReviewedElement } from './ElementReviewModel';
import type { ExportResponse } from './ExportDownload';
import type { FormFields, ReviewSubmissionRequest, ReviewSubmissionResult } from './D01FlowContracts';

export type DocumentGrantAction = 'VIEW' | 'EDIT' | 'GENERATE' | 'REVIEW' | 'EXPORT' | 'MANAGE_GRANTS';

interface AccountIdentity {
  userId: string;
}

interface LoginGrantChange {
  loginName: string;
  active: boolean;
}

interface LoginGrantResult extends DocumentGrantState {
  changed: boolean;
}

interface DocumentGrantState {
  active: boolean;
}

export interface GrantAuditEvent {
  eventId: string;
  actorId: string;
  documentId: string;
  accountId: string;
  grantAction: string;
  previousActive: boolean | null;
  newActive: boolean;
  result: string;
  occurredAt: string;
  requestId: string | null;
  actorLoginName?: string | null;
  accountLoginName?: string | null;
}

export interface GrantAuditPage {
  events: GrantAuditEvent[];
  nextCursor: string | null;
}

export function isUuid(value: string): boolean {
  return value.length === 36 && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value);
}

export interface LoginResult {
  accessToken: string;
}

export interface DocumentMetadata {
  documentId: string;
  title?: string | null;
  createdAt?: string | null;
  canDelete?: boolean;
}

export interface ManagedDocumentPage {
  documents: DocumentMetadata[];
  nextCursor: string | null;
  canReadAudit: boolean;
}

export interface DocumentContext extends DocumentMetadata {
  documentType?: string;
  versionId: string;
  versionNo: number;
  revision: number;
  status: string;
  canEdit?: boolean;
  canGenerate?: boolean;
  canExport?: boolean;
  canManageGrants?: boolean;
}

export interface PublishedTemplateChoice {
  templateVersionId: string;
  documentType: string;
  versionNo?: number;
  courtForm?: boolean;
}
interface TemplateChoices {
  templates: PublishedTemplateChoice[];
}

export interface VersionDetail extends DocumentContext {
  factText: string | null;
  elements: ReviewedElement[] | null;
  body: string | null;
  currentSnapshotId: string | null;
  templateVersionId?: string;
  reviewTaskId?: string | null;
  activeGenerationTaskId?: string | null;
  courtForm?: boolean;
}

export interface VersionHistoryEntry {
  versionId: string;
  versionNo: number;
  status: string;
  opinion: string | null;
}
interface VersionHistoryPage {
  versions: VersionHistoryEntry[];
}
interface DerivedVersion {
  versionId: string;
}

export interface DraftSection {
  code: string;
  title: string;
  text: string;
  editable: boolean;
}

export interface DraftPreview {
  snapshotId: string;
  sourceRevision: number;
  sections: DraftSection[];
}

export interface DraftPreviewTask {
  kind: string;
  status: string;
  failureCode?: string;
  result?: DraftPreview;
}

interface PreviewRequest {
  expectedRevision: number;
  snapshotId: string;
  mode?: string;
}

interface DraftSectionPatchBody {
  expectedRevision: number;
  draftSnapshotId: string;
  draftSections: Record<string, string>;
}

export interface CourtField {
  path: string;
  label: string;
  type: string;
  required: boolean;
  options: string[];
  when?: string | null;
  equalsValue?: string | null;
}

export interface CourtInput {
  path: string;
  value: string;
}

export interface CourtFields {
  fields: CourtField[];
  inputs: CourtInput[];
}

export interface CourtSource {
  versionNo: number;
  body: string;
}

export interface ReviewTask extends DocumentMetadata {
  reviewTaskId: string;
  versionStatus?: string;
  versionId: string;
  versionNo: number;
  revision: number;
  status: string;
}

export interface ReviewTaskPage {
  tasks: ReviewTask[];
  nextCursor: string | null;
}

export interface DocumentPage {
  documents: DocumentContext[];
  nextCursor: string | null;
}

export interface ReviewerChoice {
  reviewerId: string;
  displayName: string;
}

export interface ReviewerPage {
  reviewers: ReviewerChoice[];
  nextCursor: string | null;
}

interface DataEnvelope<T> {
  data?: T;
}

interface ReviewDecisionBody {
  expectedRevision: number;
  decision: string;
  opinion: string;
}

export interface CourtSourceReference {
  quote: string;
  startUtf16: number;
  endUtf16: number;
}

export interface CourtSourceFact {
  id: string;
  label: string;
  evidence: CourtSourceReference[];
}

export interface CourtCoverage {
  segmentId: string;
  status: string;
  startUtf16: number;
  endUtf16: number;
}

export interface CourtDerivedElement {
  code: string;
  value: string;
  origin: 'DERIVED';
  rule: string;
  basedOn: string[];
  asOf?: string;
  inferred?: boolean;
}

export interface CourtFieldGap {
  path: string;
  label: string;
  reason: 'REQUIRED_MISSING' | 'CONFIRM_DEFAULT' | 'NOT_MENTIONED';
  defaultValue?: string;
  origin?: 'DEFAULT';
}

export type CourtLedgerState = 'EXTRACTED' | 'DERIVED' | 'DEFAULT' | 'ASK' | 'CONFLICT' | 'NOT_APPLICABLE';
export type CourtLedgerValue = string | number | string[] | null;

export interface CourtLedgerEvidence {
  factId: number;
  start: number;
  end: number;
}

export interface CourtLedgerEntry {
  path: string;
  state: CourtLedgerState;
  value: CourtLedgerValue;
  needsConfirmation: boolean;
  evidence: CourtLedgerEvidence[];
  basedOnFacts: number[];
  basedOnPaths: string[];
  rule: string | null;
  askKey: string | null;
  reasonCode: string | null;
  candidates: CourtLedgerValue[] | null;
}

export interface CourtLedgerSummary {
  extracted: number;
  derived: number;
  defaultPending: number;
  needsInput: number;
  conflict: number;
}

export interface CourtLedger {
  schemaVersion: number;
  templateVersion: string;
  templateDigest: string;
  asOfDate: string | null;
  summary: CourtLedgerSummary;
  entries: CourtLedgerEntry[];
}

export interface CourtUnusedEntity {
  type: 'DATE' | 'AMOUNT' | 'CURRENCY' | 'RATE';
  normalized: string;
  currency?: string;
  evidence: CourtLedgerEvidence;
}

export interface CourtLedgerRejection {
  path: string;
  stage: string;
  reasonCode: string;
  repaired: boolean;
}

export interface CaseFieldConflict {
  path: string;
  candidates: CandidateElement[];
}

export interface CaseExtractionStatus {
  running: boolean;
  phase: string;
  review: CourtExtractionReview | null;
}

class PendingCaseExtraction {
  taskId: string = '';
  key: string;
  constructor(key: string) { this.key = key; }
}

export interface CourtExtractionReview {
  candidates: CandidateElement[];
  facts: CourtSourceFact[];
  coverage: CourtCoverage[];
  derived: CourtDerivedElement[];
  gaps: CourtFieldGap[];
  complete: boolean;
  conflicts?: CaseFieldConflict[];
  unmappedFactIds?: string[];
  pendingFactIds?: string[];
  narrativePath?: string;
  ledger?: CourtLedger;
  unusedEntities?: CourtUnusedEntity[];
  rejections?: CourtLedgerRejection[];
}

interface VersionTaskResult {
  sourceRevision?: number;
  phase?: string;
  fieldConflicts?: CaseFieldConflict[];
  unmappedFactIds?: string[];
  pendingFactIds?: string[];
  narrativePath?: string;
  elements?: CandidateElement[];
  courtPrefillElements?: CandidateElement[];
  derivedElements?: CourtDerivedElement[];
  gaps?: CourtFieldGap[];
  ledger?: CourtLedger;
  unusedEntities?: CourtUnusedEntity[];
  rejections?: CourtLedgerRejection[];
  sourceFacts?: CourtSourceFact[];
  coverage?: CourtCoverage[];
  complete?: boolean;
  versionId?: string;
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
  title?: string;
}

interface CourtCopyBody {
  templateVersionId: string;
  expectedRevision?: number;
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
  result?: VersionTaskResult;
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

function payload<T>(response: TransportResponse): T {
  if (!isSuccess(response.status)) {
    throw parseFailure(response);
  }
  const envelope: DataEnvelope<T> = JSON.parse(responseText(response)) as DataEnvelope<T>;
  if (envelope.data === undefined) {
    throw new ApiFailure(response.status, 'INVALID_RESPONSE', 'response had no data');
  }
  return envelope.data;
}

function pageQuery(cursor: string): string {
  return cursor === '' ? '' : '?cursor=' + encodeURIComponent(cursor);
}

function versionPath(documentId: string, versionId: string): string {
  return '/api/v1/documents/' + encodeURIComponent(documentId) + '/versions/' + encodeURIComponent(versionId);
}

export class DocumentApi {
  private caseTasks: Map<string, PendingCaseExtraction> = new Map<string, PendingCaseExtraction>();

  private client: ApiClient;
  private session: MemorySession;
  private origin: string;

  constructor(client: ApiClient, session: MemorySession, origin: string) {
    this.client = client;
    this.session = session;
    this.origin = origin;
  }

  async register(loginName: string, password: string): Promise<void> {
    const credentials: LoginBody = { loginName: loginName, password: password };
    const response: TransportResponse = await this.client.request({
      method: 'POST', path: '/api/v1/accounts', jsonBody: JSON.stringify(credentials)
    });
    if (response.status !== 202) throw parseFailure(response);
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

  async createDocument(templateVersionId: string, title?: string): Promise<DocumentContext> {
    const payload: CreateDocumentBody = { templateVersionId: templateVersionId };
    if (title !== undefined && title.trim() !== '') payload.title = title;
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

  async listTemplates(): Promise<PublishedTemplateChoice[]> {
    const response = await this.client.request({ method: 'GET', path: '/api/v1/templates' });
    return payload<TemplateChoices>(response).templates;
  }

  async readVersionHistory(documentId: string, beforeVersion: number): Promise<VersionHistoryEntry[]> {
    const suffix = beforeVersion > 0 ? '?beforeVersion=' + beforeVersion.toString() : '';
    return payload<VersionHistoryPage>(await this.client.request({
      method: 'GET', path: '/api/v1/documents/' + encodeURIComponent(documentId) + '/versions' + suffix
    })).versions;
  }

  async deriveDraft(documentId: string, versionId: string, revision: number): Promise<DerivedVersion> {
    const request: RevisionBody = { expectedRevision: revision };
    return payload<DerivedVersion>(await this.client.request({
      method: 'POST', path: versionPath(documentId, versionId) + '/revisions', jsonBody: JSON.stringify(request)
    }));
  }

  async readVersion(documentId: string, versionId: string): Promise<VersionDetail> {
    const response = await this.client.request({ method: 'GET', path: versionPath(documentId, versionId) });
    return payload<VersionDetail>(response);
  }

  async readFormFields(documentId: string, versionId: string): Promise<FormFields> {
    const response = await this.client.request({ method: 'GET', path: versionPath(documentId, versionId) + '/form-fields' });
    return payload<FormFields>(response);
  }

  async submitForReview(documentId: string, versionId: string,
    request: ReviewSubmissionRequest): Promise<ReviewSubmissionResult> {
    const response = await this.client.request({ method: 'POST',
      path: versionPath(documentId, versionId) + '/review-submissions', jsonBody: JSON.stringify(request) });
    const result = payload<ReviewSubmissionResult>(response);
    if (!isUuid(result.reviewTaskId) || result.versionId !== versionId ||
      result.status !== 'PENDING_REVIEW' || result.revision !== request.expectedRevision + 1) {
      throw new ApiFailure(response.status, 'INVALID_RESPONSE', '送审结果与当前文书版本不符');
    }
    return result;
  }

  async copyToCourtDraft(documentId: string, versionId: string, templateVersionId: string,
    key: string, expectedRevision?: number): Promise<DocumentContext> {
    const request: CourtCopyBody = { templateVersionId: templateVersionId, expectedRevision };
    const response = await this.client.request({ method: 'POST',
      path: versionPath(documentId, versionId) + '/court-form-drafts',
      jsonBody: JSON.stringify(request), idempotencyKey: key });
    return payload<DocumentContext>(response);
  }

  async courtFormFields(documentId: string, versionId: string): Promise<CourtFields> {
    return payload<CourtFields>(await this.client.request({ method: 'GET',
      path: versionPath(documentId, versionId) + '/court-form-fields' }));
  }

  async courtFormSource(documentId: string, versionId: string): Promise<CourtSource | null> {
    const response = await this.client.request({ method: 'GET',
      path: versionPath(documentId, versionId) + '/court-form-source' });
    return response.status === 404 ? null : payload<CourtSource>(response);
  }

  async saveCourtFields(documentId: string, versionId: string, revision: number,
    elementsJson: string): Promise<DraftSaveResult> {
    return payload<DraftSaveResult>(await this.client.request({ method: 'PATCH',
      path: versionPath(documentId, versionId) + '/draft',
      jsonBody: '{"expectedRevision":' + revision.toString() + ',"elements":' + elementsJson + '}' }));
  }

  async readDocumentPage(cursor: string): Promise<DocumentPage> {
    return payload<DocumentPage>(await this.listDocuments(cursor));
  }

  async listReviewers(documentId: string, cursor: string): Promise<ReviewerPage> {
    const response = await this.client.request({ method: 'GET',
      path: '/api/v1/documents/' + encodeURIComponent(documentId) + '/eligible-reviewers' + pageQuery(cursor) });
    return payload<ReviewerPage>(response);
  }

  async listReviewTasks(cursor: string): Promise<ReviewTaskPage> {
    const response = await this.client.request({ method: 'GET', path: '/api/v1/review-tasks' + pageQuery(cursor) });
    return payload<ReviewTaskPage>(response);
  }

  async decideReview(taskId: string, expectedRevision: number, decision: string, opinion: string): Promise<void> {
    const request: ReviewDecisionBody = {
      expectedRevision: expectedRevision, decision: decision, opinion: opinion
    };
    const response = await this.client.request({ method: 'POST',
      path: '/api/v1/review-tasks/' + encodeURIComponent(taskId) + '/decisions', jsonBody: JSON.stringify(request) });
    if (!isSuccess(response.status)) throw parseFailure(response);
  }

  async createExtractionTask(documentId: string, versionId: string, expectedRevision: number,
    idempotencyKey: string): Promise<string> {
    const request: RevisionBody = { expectedRevision: expectedRevision };
    const response = await this.client.request({ method: 'POST',
      path: versionPath(documentId, versionId) + '/extraction-tasks', jsonBody: JSON.stringify(request),
      idempotencyKey: idempotencyKey });
    return payload<TaskData>(response).taskId;
  }

  async getExtractionResult(taskId: string, expectedRevision: number,
    includeCourtPrefill: boolean = false): Promise<CandidateElement[] | null> {
    const task = await this.readTask(taskId);
    if (task.status === 'QUEUED' || task.status === 'RUNNING') return null;
    if (task.status !== 'SUCCEEDED') {
      const code = task.failureCode ?? 'EXTRACTION_FAILED';
      throw new ApiFailure(200, code, '要素提取失败（' + code + '）');
    }
    if (task.result === undefined || task.result.sourceRevision !== expectedRevision ||
      task.result.elements === undefined) {
      throw new ApiFailure(200, 'STALE_INPUT', '提取结果与当前草稿版本不一致');
    }
    return includeCourtPrefill ? task.result.elements.concat(task.result.courtPrefillElements ?? []) : task.result.elements;
  }

  private caseKey(documentId: string, versionId: string, revision: number): string {
    return documentId + '/' + versionId + '/' + revision.toString();
  }

  hasCaseExtraction(documentId: string, versionId: string, revision: number): boolean {
    return this.caseTasks.has(this.caseKey(documentId, versionId, revision));
  }

  async queryCaseExtraction(documentId: string, versionId: string, revision: number,
    key: string, retry: boolean = false): Promise<CaseExtractionStatus> {
    const token = this.caseKey(documentId, versionId, revision);
    let pending = this.caseTasks.get(token);
    if (pending === undefined || retry) {
      pending = new PendingCaseExtraction(key);
      if (this.caseTasks.size >= 32) {
        const first = Array.from(this.caseTasks.keys())[0];
        this.caseTasks.delete(first);
      }
      this.caseTasks.set(token, pending);
    }
    if (pending.taskId === '') {
      pending.taskId = await this.createExtractionTask(documentId, versionId, revision, pending.key);
    }
    return this.readCaseExtraction(pending.taskId, revision);
  }

  async getCourtExtractionReview(taskId: string, expectedRevision: number): Promise<CourtExtractionReview | null> {
    const state = await this.readCaseExtraction(taskId, expectedRevision);
    return state.running ? null : state.review;
  }

  private async readCaseExtraction(taskId: string, expectedRevision: number): Promise<CaseExtractionStatus> {
    const task = await this.readTask(taskId);
    const running = task.status === 'QUEUED' || task.status === 'RUNNING';
    if (task.failureCode === 'TEMPLATE_DIGEST_MISMATCH') {
      throw new ApiFailure(200, task.failureCode, '当前法院模板与要素提取配置不一致。请联系管理员核对模板版本，也可直接填写。');
    }
    const result = task.result;
    if (result === undefined) {
      if (running) return { running: true, phase: '', review: null };
      throw new ApiFailure(200, task.failureCode ?? 'EXTRACTION_FAILED', '未取得可核对的案情摘录');
    }
    if (result.sourceRevision !== expectedRevision || result.elements === undefined) {
      throw new ApiFailure(200, 'STALE_INPUT', '提取结果与当前草稿版本不一致');
    }
    const review: CourtExtractionReview = {
      candidates: result.elements.concat(result.courtPrefillElements ?? []),
      facts: result.sourceFacts ?? [],
      coverage: result.coverage ?? [],
      derived: result.derivedElements ?? [],
      gaps: result.gaps ?? [],
      complete: task.status === 'SUCCEEDED' && (result.complete ?? true)
    };
    if (result.fieldConflicts !== undefined) review.conflicts = result.fieldConflicts;
    if (result.unmappedFactIds !== undefined) review.unmappedFactIds = result.unmappedFactIds;
    if (result.pendingFactIds !== undefined) review.pendingFactIds = result.pendingFactIds;
    if (result.narrativePath !== undefined) review.narrativePath = result.narrativePath;
    if (result.ledger !== undefined) {
      review.ledger = result.ledger;
      review.unusedEntities = result.unusedEntities ?? [];
      review.rejections = result.rejections ?? [];
    }
    return { running: running, phase: result.phase ?? '', review: review };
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

  async previewTemplate(documentId: string, versionId: string, revision: number,
    snapshotId: string): Promise<DraftPreview> {
    const request: PreviewRequest = { expectedRevision: revision, snapshotId: snapshotId };
    return payload<DraftPreview>(await this.client.request({
      method: 'POST', path: versionPath(documentId, versionId) + '/generation-previews',
      jsonBody: JSON.stringify(request)
    }));
  }

  async startDraftPreview(documentId: string, versionId: string, revision: number, snapshotId: string,
    key: string): Promise<string> {
    const request: PreviewRequest = { expectedRevision: revision, snapshotId: snapshotId, mode: 'PREVIEW' };
    return payload<TaskData>(await this.client.request({
      method: 'POST', path: versionPath(documentId, versionId) + '/generation-tasks',
      jsonBody: JSON.stringify(request), idempotencyKey: key
    })).taskId;
  }

  async getDraftPreviewTask(taskId: string): Promise<DraftPreviewTask> {
    return payload<DraftPreviewTask>(await this.client.request({
      method: 'GET', path: '/api/v1/ai-tasks/' + encodeURIComponent(taskId)
    }));
  }

  async saveDraftSection(documentId: string, versionId: string, revision: number, snapshotId: string,
    code: string, text: string): Promise<DraftSaveResult> {
    const sections: Record<string, string> = {};
    sections[code] = text;
    const request: DraftSectionPatchBody = {
      expectedRevision: revision, draftSnapshotId: snapshotId, draftSections: sections
    };
    return payload<DraftSaveResult>(await this.client.request({
      method: 'PATCH', path: versionPath(documentId, versionId) + '/draft', jsonBody: JSON.stringify(request)
    }));
  }

  async createGenerationTask(documentId: string, versionId: string, request: GenerationSubmitRequest,
    idempotencyKey: string, previousTaskId?: string): Promise<GenerationSubmitResult> {
    let path = versionPath(documentId, versionId) + '/generation-tasks';
    if (previousTaskId !== undefined) path += '/' + encodeURIComponent(previousTaskId) + '/retries';
    const response: TransportResponse = await this.client.request({
      method: 'POST',
      path: path,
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

  private async readTask(taskId: string): Promise<AiTaskData> {
    const response = await this.client.request({
      method: 'GET', path: '/api/v1/ai-tasks/' + encodeURIComponent(taskId)
    });
    return payload<AiTaskData>(response);
  }

  async getTaskStatus(taskId: string): Promise<GenerationTaskStatus> {
    let task: AiTaskData;
    try {
      task = await this.readTask(taskId);
    } catch (error) {
      if (error instanceof ApiFailure && error.status === 422 && error.code === 'RESULT_VALIDATION_FAILED') {
        return { status: 'FAILED', failureCode: error.code };
      }
      if (error instanceof Error) throw error;
      throw new Error('无法读取任务状态');
    }
    const result: GenerationTaskStatus = { status: task.status };
    if (task.failureCode !== undefined) result.failureCode = task.failureCode;
    return result;
  }

  async listDocuments(cursor: string = ''): Promise<TransportResponse> {
    const response: TransportResponse = await this.client.request({
      method: 'GET',
      path: '/api/v1/documents' + pageQuery(cursor)
    });
    if (!isSuccess(response.status)) {
      throw parseFailure(response);
    }
    return response;
  }

  // The session restorer only needs to verify whether the token is accepted.
  async getMe(): Promise<void> {
    const response = await this.requestIdentity();
    if (!isSuccess(response.status)) {
      throw parseFailure(response);
    }
  }

  async currentAccountId(): Promise<string> {
    const response = await this.requestIdentity();
    const identity = payload<AccountIdentity>(response);
    if (typeof identity?.userId !== 'string' || !isUuid(identity.userId)) {
      throw new ApiFailure(response.status, 'INVALID_RESPONSE', '未收到有效的应用账号 UUID');
    }
    return identity.userId;
  }

  private requestIdentity(): Promise<TransportResponse> {
    return this.client.request({ method: 'GET', path: '/api/v1/me' });
  }

  async setDocumentGrant(documentId: string, accountId: string, action: DocumentGrantAction,
    active: boolean): Promise<void> {
    if (!isUuid(documentId) || !isUuid(accountId)) {
      throw new Error('请输入有效的文书和应用账号 UUID');
    }
    const change: DocumentGrantState = { active: active };
    const response = await this.client.request({
      method: 'PUT',
      path: '/api/v1/admin/documents/' + documentId + '/grants/' + accountId + '/' + encodeURIComponent(action),
      jsonBody: JSON.stringify(change)
    });
    if (payload<DocumentGrantState>(response)?.active !== active) {
      throw new ApiFailure(response.status, 'INVALID_RESPONSE', '服务端未确认所请求的授权状态');
    }
  }

  async deleteDocument(documentId: string): Promise<void> {
    if (!isUuid(documentId)) throw new Error('Invalid document ID');
    const response = await this.client.request({
      path: '/api/v1/documents/' + documentId,
      method: 'DELETE'
    });
    if (response.status === 204) return;
    throw parseFailure(response);
  }

  async listManagedDocuments(cursor: string = ''): Promise<ManagedDocumentPage> {
    const response = await this.client.request({ method: 'GET',
      path: '/api/v1/admin/documents' + pageQuery(cursor) });
    return payload<ManagedDocumentPage>(response);
  }

  async setDocumentGrantByLogin(documentId: string, loginName: string, action: DocumentGrantAction,
    active: boolean): Promise<boolean> {
    const change: LoginGrantChange = { loginName: loginName, active: active };
    const response = await this.client.request({ method: 'PUT',
      path: '/api/v1/admin/documents/' + encodeURIComponent(documentId) + '/grants/by-login/' + action,
      jsonBody: JSON.stringify(change) });
    const result = payload<LoginGrantResult>(response);
    if (result?.active !== active || typeof result?.changed !== 'boolean') {
      throw new ApiFailure(response.status, 'INVALID_RESPONSE', '未收到有效的授权结果');
    }
    return result.changed;
  }

  async listGrantAudit(documentId: string, cursor: string = ''): Promise<GrantAuditPage> {
    if (!isUuid(documentId) || (cursor !== '' && !isUuid(cursor))) {
      throw new Error('请输入有效的文书或游标 UUID');
    }
    const response = await this.client.request({
      method: 'GET',
      path: '/api/v1/admin/audit-events?documentId=' + documentId + (cursor === '' ? '' : '&cursor=' + cursor)
    });
    const page = payload<GrantAuditPage>(response);
    if (!Array.isArray(page?.events) || (page.nextCursor !== null &&
      (typeof page.nextCursor !== 'string' || !isUuid(page.nextCursor))) ||
      page.events.some((event: GrantAuditEvent) => event === null ||
        typeof event.documentId !== 'string' || event.documentId.toLowerCase() !== documentId.toLowerCase())) {
      throw new ApiFailure(response.status, 'INVALID_RESPONSE', '未收到这份文书的有效审计记录');
    }
    return page;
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
    const result: ExportResponse = {
      bytes: bytes,
      contentType: response.contentType !== undefined ? response.contentType : '',
      contentDisposition: response.contentDisposition !== undefined ? response.contentDisposition : '',
      contentLength: response.contentLength !== undefined ? response.contentLength : 0
    };
    if (response.requestId !== undefined) result.requestId = response.requestId;
    return result;
  }
}
