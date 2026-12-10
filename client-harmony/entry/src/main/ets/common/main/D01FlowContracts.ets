// D01 client-side flow contracts shared by the page model and the development fake backend.
// The server API contract remains authoritative; these shapes only describe what the
// page layer needs so a real adapter can replace the fake without rewriting the page.

import type { CandidateElement, ReviewedElement } from './ElementReviewModel';
import type { DraftGateway } from './DraftEditSession';
import type { ValidationGateway } from './DraftValidationGate';
import type { ConfirmationGateway } from './ConfirmationCoordinator';
import type { GenerationGateway } from './GenerationTaskTracker';
import type { SessionContext, SessionGateway, SessionStorage } from './SessionRestorer';

export interface LoginResult {
  accessToken: string;
}

export interface DocumentSummary {
  documentType?: string;
  documentId: string;
  versionId: string;
  versionNo: number;
  revision: number;
  status: string;
  label: string;
  title?: string | null;
  createdAt?: string | null;
  canEdit?: boolean;
  canGenerate?: boolean;
  canExport?: boolean;
  canManageGrants?: boolean;
  canDelete?: boolean;
  courtForm?: boolean;
}

export interface DocumentDetail {
  body?: string | null;
  factText: string;
  elements: CandidateElement[];
  revision: number;
  status?: string;
  versionNo?: number;
  currentSnapshotId?: string;
  templateVersionId?: string;
  reviewTaskId?: string;
  activeGenerationTaskId?: string;
  courtForm?: boolean;
}

export interface ReviewerSummary {
  reviewerId: string;
  displayName: string;
}

export interface RevisionResult {
  revision: number;
  status: string;
}

export interface FormField {
  code: string;
  required: boolean;
  label?: string;
  hint?: string;
  group?: string;
  options?: string[];
}

export interface FormFields {
  templateVersionId: string;
  fields: FormField[];
}

export interface ReviewSubmissionRequest {
  expectedRevision: number;
  snapshotId: string;
  reviewerId: string;
}

export interface ReviewSubmissionResult extends RevisionResult {
  versionId: string;
  reviewTaskId: string;
}

export interface ManualReviewGateway {
  readFormFields(documentId: string, versionId: string): Promise<FormFields>;
  submitForReview(documentId: string, versionId: string,
    request: ReviewSubmissionRequest): Promise<ReviewSubmissionResult>;
}

// Login/logout/getMe are the only session operations the page needs. The real
// DocumentApi already provides login and logout; getMe is added when it is wired.
export interface AuthGateway extends SessionGateway {
  login(loginName: string, password: string): Promise<LoginResult>;
}

// Read and write operations used by the D01 flow. A real adapter must map these
// to the documented API; the fake implementation exists only for page development.
export interface DocumentGateway {
  listDocuments(): Promise<DocumentSummary[]>;
  createDocument(templateVersionId: string, title?: string, documentType?: string): Promise<DocumentSummary>;
  loadDocument(documentId: string, versionId: string): Promise<DocumentDetail>;
  extractElements(documentId: string, versionId: string, expectedRevision?: number,
    idempotencyKey?: string): Promise<CandidateElement[]>;
  listReviewers(documentId: string, versionId: string): Promise<ReviewerSummary[]>;
  saveElements(documentId: string, versionId: string, elements: ReviewedElement[],
    expectedRevision: number): Promise<RevisionResult>;
}

export interface D01FlowDeps {
  auth: AuthGateway;
  documents: DocumentGateway;
  draft: DraftGateway;
  validation: ValidationGateway;
  confirmation: ConfirmationGateway;
  generation: GenerationGateway;
  manualReview?: ManualReviewGateway;
  storage: SessionStorage;
  sessionContext: SessionContext;
  templateVersionId: string;
  idempotencyKey: () => string;
}
