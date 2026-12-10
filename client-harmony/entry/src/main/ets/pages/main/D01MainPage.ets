import { common } from '@kit.AbilityKit';
import { util } from '@kit.ArkTS';
import { D01FlowModel } from '../../common/main/D01FlowModel';
import { D01CourtFormEditor } from './D01CourtFormEditor';
import { CaseFactInput, CaseFactReviewPanel } from './CaseFactPanel';
import { caseProgress, contractFactRows, pendingSourceRows } from '../../common/main/CaseFactReview';
import type { FactReviewRow } from '../../common/main/CaseFactReview';
import { GenerationPreviewEditor } from './GenerationPreviewEditor';
import type { DocumentSummary, FormField } from '../../common/main/D01FlowContracts';
import type { ReviewedElement } from '../../common/main/ElementReviewModel';
import type { ValidationIssue } from '../../common/main/DraftValidationGate';
import type { SessionContext } from '../../common/main/SessionRestorer';
import { ApiClient, MemorySession } from '../../common/network/ApiClient';
import { HarmonyHttpTransport, TransportFailure } from '../../common/network/HarmonyHttpTransport';
import { ApiFailure, DocumentApi } from '../../common/main/DocumentApi';
import type { PublishedTemplateChoice, ReviewTask, VersionHistoryEntry } from '../../common/main/DocumentApi';
import { HarmonyAssetSessionStorage } from '../../common/storage/HarmonyAssetSessionStorage';
import {
  D01ApiAuthGateway, D01ApiConfirmationGateway, D01ApiDocumentGateway, D01ApiDraftGateway,
  D01ApiExportGateway, D01ApiGenerationGateway, D01ApiValidationGateway
} from '../../common/main/D01ApiAdapters';
import { ExportDownload } from '../../common/main/ExportDownload';
import { HarmonyFileStore } from '../../common/storage/HarmonyFileStore';
import {
  displayTime, documentName, documentState, documentTypeLabel, draftStateLabel, elementLabel, errorLabel,
  factInputHint, isContract, issueLabel, sourceLabel, titlePlaceholder, versionLabel
} from '../../common/main/D01Display';
import {
  formFieldLabel, formFieldPlacement, formSections, formSubsections, isInFormSection
} from '../../common/main/ContractFormPresentation';
import { D01DocumentGrantPage } from '../admin/D01DocumentGrantPage';

const PAPER = '#F5F4EF';
const INK = '#192D25';
const MUTED = '#40554E';
const GREEN = '#214F40';
const ERROR = '#A52E29';

class ApiSessionContext implements SessionContext {
  private session: MemorySession;
  private origin: string;

  constructor(session: MemorySession, origin: string) {
    this.session = session;
    this.origin = origin;
  }

  setToken(token: string): void {
    this.session.setToken(this.origin, token);
  }

  getToken(): string {
    return this.session.getToken(this.origin);
  }

  clear(): void {
    this.session.clear();
  }
}

@Component
export struct D01MainPage {
  origin: string = '';
  onServiceSettings: () => void = () => {};
  registerBack: (handler: (() => boolean) | null) => void = () => {};
  private grantBusy: boolean = false;
  private courtDraftBusy: boolean = false;
  private courtDraftUnsaved: boolean = false;
  private pageScroller: Scroller = new Scroller();
  private model: D01FlowModel | null = null;
  private api: DocumentApi | null = null;
  private download: ExportDownload | null = null;
  private fileStore: HarmonyFileStore | null = null;
  @State private sessionState: string = 'anonymous';
  @State private step: string = 'login';
  @State private page: string = 'documents';
  @State private busy: boolean = false;
  @State private restoring: boolean = false;
  @State private errorText: string = '';
  @State private loginName: string = '';
  @State private password: string = '';
  @State private registrationMode: boolean = false;
  @State private registrationNotice: string = '';
  @State private documents: DocumentSummary[] = [];
  @State private current: DocumentSummary | null = null;
  @State private templates: PublishedTemplateChoice[] = [];
  @State private canManage: boolean = false;
  @State private templateIndex: number = 0;
  @State private title: string = '';
  @State private documentQuery: string = '';
  @State private draftText: string = '';
  @State private draftState: string = 'saved';
  @State private elements: ReviewedElement[] = [];
  @State private formGroup: string = '';
  @State private formSubgroup: string = '';
  @State private issues: ValidationIssue[] = [];
  @State private elementsDirty: boolean = false;
  @State private elementsSaved: boolean = false;
  @State private confirmed: boolean = false;
  @State private downloadStage: string = 'idle';
  @State private downloadMessage: string = '';
  @State private tasks: ReviewTask[] = [];
  @State private taskCursor: string = '';
  @State private reviewLoaded: boolean = false;
  @State private selectedTask: ReviewTask | null = null;
  @State private reviewBody: string = '';
  @State private reviewRevision: number = 0;
  @State private reviewOpinion: string = '';
  @State private reviewResult: string = '';
  @State private reviewedBody: string = '';
  @State private history: VersionHistoryEntry[] = [];
  @State private historyOpen: boolean = false;
  @State private historyMore: boolean = false;
  @State private previewBusy: boolean = false;
  @State private caseRows: FactReviewRow[] = [];
  @State private caseMessage: string = '';
  @State private caseVisible: boolean = false;
  @State private caseIncomplete: boolean = false;
  private caseRevision: number = -1;
  private caseTimer: number = -1;
  private casePolls: number = 0;
  private courtCopyKeys: Map<string, string> = new Map<string, string>();

  aboutToAppear(): void {
    this.registerBack((): boolean => this.goBack());
    if (this.origin === '') return;
    const session = new MemorySession();
    const client = new ApiClient(this.origin, new HarmonyHttpTransport(), session);
    const api = new DocumentApi(client, session, this.origin);
    const drafts = new D01ApiDraftGateway(api);
    const documents = new D01ApiDocumentGateway(api, drafts);
    this.api = api;
    this.model = new D01FlowModel({
      auth: new D01ApiAuthGateway(api),
      documents: documents,
      manualReview: documents,
      draft: drafts,
      validation: new D01ApiValidationGateway(api),
      confirmation: new D01ApiConfirmationGateway(api),
      generation: new D01ApiGenerationGateway(api),
      storage: new HarmonyAssetSessionStorage(this.origin),
      sessionContext: new ApiSessionContext(session, this.origin),
      templateVersionId: '',
      idempotencyKey: (): string => util.generateRandomUUID(true)
    });
    this.restore();
  }

  aboutToDisappear(): void {
    clearTimeout(this.caseTimer);
    this.registerBack(null);
  }

  private async restore(): Promise<void> {
    this.restoring = true;
    await this.perform(async () => {
      const model = this.flow();
      await model.restore();
      if (model.sessionState === 'authenticated') await this.loadWorkspaceOptions();
      if (model.sessionState === 'unknown') this.errorText = '暂时无法验证登录状态，可以重新登录。';
    }, '暂时无法打开文书，请稍后重试。');
    this.restoring = false;
  }

  private flow(): D01FlowModel {
    if (this.model === null) throw new Error('服务尚未配置');
    return this.model;
  }

  private async perform(action: () => Promise<void>, fallback: string, login: boolean = false): Promise<void> {
    if (this.busy) return;
    this.busy = true;
    this.errorText = '';
    try {
      await action();
    } catch (error) {
      if (error instanceof ApiFailure) {
        this.errorText = login && error.status === 401 ? '登录账号或密码有误，请核对后重试。' :
          errorLabel(error.status, error.code, fallback);
      } else if (error instanceof TransportFailure) {
        this.errorText = error.reason === 'certificate' ? '无法验证服务证书，请联系服务管理员。' :
          '无法连接服务，请检查网络后重试。';
      } else {
        this.errorText = fallback;
      }
    } finally {
      await this.checkSession();
      this.sync();
      this.busy = false;
    }
  }

  private async checkSession(): Promise<void> {
    try {
      if (this.model !== null && await this.model.clearExpiredSession()) {
        this.resetWorkspace();
        this.errorText = '登录已失效，请重新登录。';
      }
    } catch (_) {
      this.resetWorkspace();
      this.errorText = '登录已失效。暂时无法清除本机登录记录，请重新登录。';
    }
  }

  private sync(): void {
    const model = this.model;
    if (model === null) return;
    this.sessionState = model.sessionState;
    this.step = model.step;
    this.documents = model.documents;
    if (this.current?.documentId !== model.currentDocument?.documentId ||
      this.current?.versionId !== model.currentDocument?.versionId) {
      this.formGroup = '';
      this.formSubgroup = '';
    }
    this.current = model.currentDocument;
    this.draftText = model.draftText;
    this.draftState = model.draftState;
    this.elements = model.elements;
    const groups = this.formGroups();
    if (groups.indexOf(this.formGroup) < 0) {
      this.formGroup = groups[0] ?? '';
    }
    const subgroups = this.formSubgroups();
    if (!subgroups.includes(this.formSubgroup)) this.formSubgroup = subgroups[0] ?? '';
    this.issues = model.issues;
    this.confirmed = model.snapshotId !== '';
    this.reviewedBody = model.reviewedBody;
  }

  private async loadWorkspaceOptions(): Promise<void> {
    const api = this.api;
    if (api === null) return;
    const pages = await Promise.allSettled([api.listTemplates(), api.listManagedDocuments()]);
    const templates = pages[0];
    const managed = pages[1];
    this.templates = templates.status === 'fulfilled' ? templates.value : [];
    this.canManage = managed.status === 'fulfilled' && managed.value.documents.length > 0;
    if (templates.status === 'rejected' || managed.status === 'rejected') {
      this.errorText = '部分功能暂时不可用，请刷新文书列表。';
    }
  }

  private async register(): Promise<void> {
    const api = this.api;
    if (api === null) return;
    await this.perform(async () => {
      await api.register(this.loginName.trim(), this.password);
      this.registrationMode = false;
      this.registrationNotice = '已提交注册申请，请联系管理员启用后登录。';
    }, '暂时无法注册，请检查账号及密码后重试。');
    this.password = '';
  }

  private async login(): Promise<void> {
    await this.perform(async () => {
      await this.flow().login(this.loginName, this.password);
      this.password = '';
      await this.loadWorkspaceOptions();
    }, '暂时无法登录，请检查网络和服务设置。', true);
    this.password = '';
  }

  private logout(): void {
    this.perform(async () => {
      await this.flow().logout();
      this.resetWorkspace();
    }, '退出失败，请重试。');
  }

  private resetWorkspace(): void {
    this.page = 'documents';
    this.templates = [];
    this.canManage = false;
    this.documentQuery = '';
    this.title = '';
    this.courtCopyKeys.clear();
    this.password = '';
    this.tasks = [];
    this.reviewLoaded = false;
    this.selectedTask = null;
    this.reviewBody = '';
    this.reviewOpinion = '';
    this.reviewResult = '';
    this.resetDownload();
  }

  private refreshWorkspace(): void {
    this.perform(async () => {
      await this.flow().refreshDocuments();
      await this.loadWorkspaceOptions();
    }, '文书列表加载失败，请检查网络后重试。');
  }

  private createDocument(): void {
    const template = this.templates[this.templateIndex];
    if (template === undefined) return;
    const title = this.title.trim();
    if (Array.from(title).length > 80) {
      this.errorText = '文书名称最多可填写八十个字符。';
      return;
    }
    this.page = 'documents';
    this.perform(async () => {
      await this.flow().createDocument(template.templateVersionId, title, template.documentType);
      this.title = '';
      this.resetDownload();
    }, '暂时无法打开新文书，请刷新列表确认是否已创建。');
  }

  private shownDocuments(): DocumentSummary[] {
    const query = this.documentQuery.trim().toLowerCase();
    return this.documents.filter((doc: DocumentSummary) =>
      doc.label.toLowerCase().includes(query) || documentState(doc.status).includes(query));
  }

  private readHistory(more: boolean): void {
    const current = this.current;
    const api = this.api;
    if (current === null || api === null) return;
    this.perform(async () => {
      const before = more && this.history.length > 0 ? this.history[this.history.length - 1].versionNo : 0;
      const items = await api.readVersionHistory(current.documentId, before);
      this.history = more ? this.history.concat(items) : items;
      this.historyMore = items.length === 20;
      this.historyOpen = true;
    }, '版本历史读取失败。');
  }

  private selectVersion(versionId: string): void {
    const current = this.current;
    if (current === null || current.versionId === versionId || this.courtDraftBusy) return;
    const open = (): void => {
      this.perform(async () => {
        await this.flow().openDocument(current.documentId, versionId);
        this.resetDownload();
      }, '暂时无法打开此版本。');
    };
    if (this.courtDraftUnsaved) {
      this.confirmLeavingDraft('切换版本', open);
    } else {
      open();
    }
  }

  private deriveDraft(): void {
    const current = this.current;
    const api = this.api;
    if (current === null || api === null) return;
    this.perform(async () => {
      const draft = await api.deriveDraft(current.documentId, current.versionId, current.revision);
      await this.flow().refreshDocuments();
      await this.flow().openDocument(current.documentId, draft.versionId);
      this.history = [];
      this.historyOpen = false;
      this.resetDownload();
    }, '暂时无法建立新草稿，请先刷新文书。');
  }

  private confirmDeletion(doc: DocumentSummary): void {
    if (this.busy || doc.canDelete !== true) return;
    this.getUIContext().showAlertDialog({
      title: '永久删除文书？',
      message: '将删除「' + doc.label + '」及全部版本、审核、导出和审计记录。删除后无法恢复。',
      primaryButton: { value: '取消', action: () => {} },
      secondaryButton: { value: '永久删除', fontColor: '#A52E29', action: () => { this.deleteDocument(doc); } }
    });
  }

  private async deleteDocument(doc: DocumentSummary): Promise<void> {
    const api = this.api;
    if (api === null) return;
    await this.perform(async () => {
      await api.deleteDocument(doc.documentId);
      this.onDocumentDeleted(doc.documentId);
      await this.flow().refreshDocuments();
      await this.loadWorkspaceOptions();
    }, '暂时无法确认删除结果，请刷新列表后核对。');
  }

  private onDocumentDeleted(documentId: string): void {
    this.flow().removeDeletedDocument(documentId);
    this.tasks = this.tasks.filter((task: ReviewTask) => task.documentId !== documentId);
    this.reviewLoaded = false;
    if (this.selectedTask?.documentId === documentId) {
      this.selectedTask = null;
      this.reviewBody = '';
      this.reviewOpinion = '';
      this.reviewResult = '';
    }
    this.sync();
  }

  private openDocument(doc: DocumentSummary): void {
    this.history = [];
    this.historyOpen = false;
    this.perform(async () => {
      await this.flow().openDocument(doc.documentId, doc.versionId);
      this.resetDownload();
      this.elementsDirty = false;
      this.elementsSaved = false;
    }, '文书打开失败，请刷新列表后重试。');
  }

  private compactCourtTemplate(): PublishedTemplateChoice | undefined {
    return this.templates.find((item: PublishedTemplateChoice): boolean =>
      item.documentType === 'D01' && item.courtForm === true && (item.versionNo ?? 0) >= 3);
  }

  private locateCourtField(path: string): void {
    try {
      const context = this.getUIContext();
      const components = context.getComponentUtils();
      const field = components.getRectangleById('d01-field-' + path);
      const viewport = components.getRectangleById('d01-scroll');
      if (field.size.height <= 0 || viewport.size.height <= 0) return;
      const y = this.pageScroller.currentOffset().yOffset + context.px2vp(field.windowOffset.y - viewport.windowOffset.y);
      this.pageScroller.scrollTo({ xOffset: 0, yOffset: Math.max(0, y - 16) });
    } catch (_) {
      // A conditional control may have disappeared before the layout callback.
      this.pageScroller.scrollEdge(Edge.Top);
    }
  }

  private copyCourtDraft(expectedRevision?: number): void {
    const api = this.api;
    const source = this.current;
    const template = expectedRevision === undefined
      ? this.templates.find((item: PublishedTemplateChoice): boolean => item.courtForm === true)
      : this.compactCourtTemplate();
    if (api === null || source === null || template === undefined) return;
    this.perform(async () => {
      const fingerprint = source.versionId + ':' + template.templateVersionId + ':' + (expectedRevision ?? -1).toString();
      let key = this.courtCopyKeys.get(fingerprint);
      if (key === undefined) {
        key = util.generateRandomUUID(true);
        this.courtCopyKeys.set(fingerprint, key);
      }
      const created = await api.copyToCourtDraft(source.documentId, source.versionId, template.templateVersionId, key,
        expectedRevision);
      this.history = [];
      this.historyOpen = false;
      await this.flow().refreshDocuments();
      await this.flow().openDocument(created.documentId, created.versionId);
      this.resetDownload();
      this.courtCopyKeys.delete(fingerprint);
    }, expectedRevision === undefined ? '暂时无法复制为法院版草稿，请核对旧版审核结果后重试。' :
      '暂时无法复制为精简版，请重新打开草稿并核对保存状态。');
  }

  private refreshCurrent(): void {
    this.perform(async () => {
      const current = this.flow().currentDocument;
      if (current !== null) {
        await this.flow().refreshDocuments();
        await this.flow().openDocument(current.documentId, current.versionId);
      }
    }, '暂时无法刷新审核结果。');
  }

  private goBack(): boolean {
    if (this.busy || this.grantBusy || this.previewBusy || this.courtDraftBusy) return true;
    this.errorText = '';
    if (this.caseVisible) {
      this.caseVisible = false;
      return true;
    }
    if (this.page === 'reviews' && this.selectedTask !== null) {
      this.selectedTask = null;
      this.reviewBody = '';
      this.reviewOpinion = '';
      return true;
    }
    if (this.page !== 'documents') {
      const closedGrants = this.page === 'grants';
      this.page = 'documents';
      if (closedGrants) this.refreshWorkspace();
      return true;
    }
    if (this.sessionState === 'authenticated' && this.step !== 'documents') {
      if (this.courtDraftUnsaved || (this.step === 'draft' && this.draftState !== 'saved') ||
        (this.step === 'elements' && this.elementsDirty)) {
        this.confirmLeavingDraft('返回列表', () => { this.returnToDocuments(); });
      } else {
        this.returnToDocuments();
      }
      return true;
    }
    return false;
  }

  private confirmLeavingDraft(label: string, proceed: () => void): void {
    this.getUIContext().showAlertDialog({
      title: '草稿还有未保存的修改',
      message: '离开会丢失本次未保存的修改。',
      primaryButton: { value: '继续填写', action: () => {} },
      secondaryButton: { value: label, action: proceed }
    });
  }

  private returnToDocuments(): void {
    clearTimeout(this.caseTimer);
    this.caseVisible = false;
    this.caseMessage = '';
    this.resetDownload();
    this.flow().backToDocuments();
    this.elementsDirty = false;
    this.elementsSaved = false;
    this.sync();
    this.refreshWorkspace();
  }

  private async loadReviewPage(cursor: string): Promise<void> {
    const api = this.api;
    if (api === null) return;
    const response = await api.listReviewTasks(cursor);
    const next = response.nextCursor ?? '';
    if (next !== '' && next === cursor) throw new Error('无法继续加载待办');
    const tasks = cursor === '' ? [] : this.tasks.slice();
    for (const task of response.tasks) {
      if (!tasks.some((existing: ReviewTask) => existing.reviewTaskId === task.reviewTaskId)) tasks.push(task);
    }
    this.tasks = tasks;
    this.taskCursor = next;
    this.reviewLoaded = true;
  }

  private showReviews(): void {
    this.page = 'reviews';
    this.tasks = [];
    this.taskCursor = '';
    this.reviewLoaded = false;
    this.selectedTask = null;
    this.reviewResult = '';
    this.perform(async () => { await this.loadReviewPage(''); }, '待办读取失败，请刷新后重试。');
  }

  private openReview(task: ReviewTask): void {
    this.perform(async () => {
      const api = this.api;
      if (api === null) return;
      const version = await api.readVersion(task.documentId, task.versionId);
      if (version.status !== 'PENDING_REVIEW' || version.body === null || version.body.trim() === '') {
        this.errorText = '这份文书已处理或暂时无法读取，请刷新待办。';
        return;
      }
      this.reviewBody = version.body;
      this.reviewRevision = version.revision;
      this.reviewOpinion = '';
      this.selectedTask = task;
      this.reviewResult = '';
    }, '暂时无法打开待审正文，请刷新待办。');
  }

  private decideReview(decision: string): void {
    const task = this.selectedTask;
    const api = this.api;
    if (task === null || api === null) return;
    const opinion = this.reviewOpinion.trim();
    if (decision === 'REJECTED' && opinion === '') return;
    this.perform(async () => {
      try {
        await api.decideReview(task.reviewTaskId, this.reviewRevision, decision, opinion);
      } catch (error) {
        if (error instanceof ApiFailure && (error.status === 403 || error.status === 404 || error.status === 409)) {
          this.selectedTask = null;
          this.reviewBody = '';
          this.tasks = [];
          this.taskCursor = '';
          this.reviewLoaded = false;
        }
        if (error instanceof Error) throw error;
        throw new Error('审核提交失败');
      }
      this.reviewResult = decision === 'APPROVED' ? '已通过审核。' : '已退回修改。';
      this.selectedTask = null;
      this.reviewBody = '';
      this.reviewOpinion = '';
      this.tasks = [];
      this.taskCursor = '';
      this.reviewLoaded = false;
      await this.loadReviewPage('');
    }, '请刷新待办，确认审核是否已提交。');
  }

  private resetDownload(): void {
    this.download = null;
    this.fileStore = null;
    this.downloadStage = 'idle';
    this.downloadMessage = '';
  }

  private startDownload(): void {
    const current = this.current;
    const api = this.api;
    if (current === null || api === null || !current.canExport || current.status !== 'APPROVED') return;
    this.perform(async () => {
      const download = new ExportDownload(new D01ApiExportGateway(api), current.documentId, current.versionId);
      this.download = download;
      const context = this.getUIContext().getHostContext() as common.UIAbilityContext;
      this.fileStore = new HarmonyFileStore(context, documentTypeLabel(current.documentType) + '-' +
        versionLabel(current.versionNo) + '.docx');
      this.downloadStage = 'downloading';
      this.downloadMessage = '正在下载文书…';
      await download.download();
      this.downloadStage = download.stage;
      this.downloadMessage = download.stage === 'downloaded' ? '下载完成，请选择保存位置。' :
        '下载失败，请确认审核和授权状态后重试。';
    }, '下载失败，请稍后重试。');
  }

  private saveDownload(): void {
    const download = this.download;
    const store = this.fileStore;
    if (download === null || store === null) return;
    this.perform(async () => {
      await download.save(store);
      this.downloadStage = download.stage;
      this.downloadMessage = download.stage === 'saved' ? '文件已保存。' :
        (download.error === '用户取消保存' ? '已取消保存，可以重新选择位置。' : '保存失败，请重新选择位置。');
    }, '保存文件失败，请重试。');
  }

  private openDownload(): void {
    const download = this.download;
    const store = this.fileStore;
    if (download === null || store === null) return;
    this.perform(async () => {
      await download.open(store);
      this.downloadStage = download.stage;
      this.downloadMessage = download.stage === 'opened' ? '已交给文档应用打开。' :
        '文件已保存，暂时无法打开。请确认设备有可用的文档应用。';
    }, '文件已保存，打开失败。');
  }

  @Builder
  header(title: string, back: boolean) {
    Row({ space: 12 }) {
      Text(title).fontSize(26).fontWeight(FontWeight.Bold).fontColor(INK).layoutWeight(1)
      if (back) {
        Button('返回', { type: ButtonType.Normal }).fontColor(GREEN).backgroundColor(Color.Transparent)
          .height(44).enabled(!this.busy).onClick(() => { this.goBack(); })
      }
    }.width('100%')
  }

  @Builder
  feedback() {
    if (this.errorText !== '') {
      Text(this.errorText).fontSize(14).lineHeight(21).fontColor(ERROR).width('100%')
    }
  }

  @Builder
  loginPage() {
    Column({ space: 16 }) {
      Text('法律文书').fontSize(38).fontWeight(FontWeight.Bold).fontColor(INK)
      Text(this.registrationMode ? '注册后由管理员启用账号。' : '登录后填写、审核或下载文书。')
        .fontSize(16).fontColor(MUTED)
      Column({ space: 12 }) {
        Text('登录账号').fontSize(15).fontColor(INK)
        TextInput({ placeholder: '请输入登录账号', text: this.loginName })
          .height(50).enabled(!this.busy).onChange((value: string) => { this.loginName = value; })
        Text('密码').fontSize(15).fontColor(INK)
        TextInput({ placeholder: '请输入密码', text: this.password }).type(InputType.Password)
          .height(50).enabled(!this.busy).onChange((value: string) => { this.password = value; })
        if (this.registrationMode) {
          Text('请输入至少 12 个字符的密码。').fontSize(14).fontColor(MUTED)
        }
        Button(this.restoring ? '正在恢复登录…' :
          (this.registrationMode ? '提交注册' : (this.busy ? '正在登录…' : '登录')))
          .height(48).width('100%').backgroundColor(GREEN)
          .enabled(this.origin !== '' && !this.busy && this.loginName.trim() !== '' &&
            this.password.length >= (this.registrationMode ? 12 : 1))
          .onClick(() => { if (this.registrationMode) this.register(); else this.login(); })
        Button(this.registrationMode ? '返回登录' : '注册账号', { type: ButtonType.Normal })
          .backgroundColor(Color.White).fontColor(GREEN).enabled(!this.busy)
          .onClick(() => {
            this.registrationMode = !this.registrationMode;
            this.registrationNotice = '';
            this.errorText = '';
            this.password = '';
          })
        if (this.registrationNotice !== '') {
          Text(this.registrationNotice).fontSize(14).fontColor(GREEN)
        }
        this.feedback()
        if (this.origin === '') {
          Text('首次使用，请先设置服务地址。').fontSize(14).fontColor(MUTED)
        }
      }.width('100%').padding(20).backgroundColor(Color.White).borderRadius(16)
        .alignItems(HorizontalAlign.Start)
      Button('服务设置', { type: ButtonType.Normal }).height(44).fontColor(GREEN)
        .backgroundColor(Color.Transparent).enabled(!this.busy).onClick(() => { this.onServiceSettings(); })
    }.width('100%').constraintSize({ maxWidth: 480 }).alignItems(HorizontalAlign.Start).padding(24)
  }

  @Builder
  documentsPage() {
    Column({ space: 16 }) {
      Row({ space: 8 }) {
        Text('我的文书').fontSize(32).fontWeight(FontWeight.Bold).fontColor(INK).layoutWeight(1)
        Button('退出登录', { type: ButtonType.Normal }).fontColor(GREEN).backgroundColor(Color.Transparent)
          .height(44).enabled(!this.busy).onClick(() => { this.logout(); })
      }.width('100%')
      if (this.templates.length > 0) {
        Button('新建文书').height(48).width('100%').backgroundColor(GREEN).enabled(!this.busy)
          .onClick(() => { this.page = 'new'; this.templateIndex = 0; this.errorText = ''; })
      }
      Row({ space: 10 }) {
        Button('审核待办', { type: ButtonType.Normal }).height(46).layoutWeight(1)
          .fontColor(GREEN).backgroundColor('#E4EBE4').enabled(!this.busy)
          .onClick(() => { this.showReviews(); })
        if (this.canManage) {
          Button('文书授权', { type: ButtonType.Normal }).height(46).layoutWeight(1)
            .fontColor(GREEN).backgroundColor('#E4EBE4').enabled(!this.busy)
            .onClick(() => { this.page = 'grants'; })
        }
      }.width('100%')
      Row({ space: 10 }) {
        TextInput({ placeholder: '查找文书名称或状态', text: this.documentQuery })
          .height(46).layoutWeight(1).onChange((value: string) => { this.documentQuery = value; })
        Button('刷新', { type: ButtonType.Normal }).height(44).fontColor(GREEN).backgroundColor(Color.Transparent)
          .enabled(!this.busy).onClick(() => { this.refreshWorkspace(); })
      }.width('100%')
      this.feedback()
      if (this.busy) {
        Text('正在加载文书…').fontSize(14).fontColor(MUTED)
      } else if (this.documents.length === 0 && this.errorText === '') {
        Text(this.templates.length > 0 ? '暂无文书。点击「新建文书」开始填写。' : '暂无可查看的文书。')
          .fontSize(15).fontColor(MUTED).padding(16)
      } else if (this.shownDocuments().length === 0 && this.errorText === '') {
        Text('没有找到符合条件的文书。').fontSize(15).fontColor(MUTED).padding(16)
      }
      ForEach(this.shownDocuments(), (doc: DocumentSummary) => {
        Row({ space: 8 }) {
          Button({ type: ButtonType.Normal }) {
            Row({ space: 10 }) {
              Column({ space: 6 }) {
                Text(doc.label).fontSize(17).fontWeight(FontWeight.Medium).fontColor(INK)
                Text(versionLabel(doc.versionNo) + (!doc.title || displayTime(doc.createdAt) === '' ? '' :
                  ' · ' + displayTime(doc.createdAt))).fontSize(13).fontColor(MUTED)
              }.layoutWeight(1).alignItems(HorizontalAlign.Start)
              Text(documentState(doc.status)).fontSize(13).fontColor(GREEN)
            }.padding(15).width('100%')
          }.layoutWeight(1).constraintSize({ minHeight: 62 }).borderRadius(12).backgroundColor(Color.White)
            .enabled(!this.busy).onClick(() => { this.openDocument(doc); })
          if (doc.canDelete === true) {
            Button('删除', { type: ButtonType.Normal }).height(44).fontColor('#A52E29')
              .backgroundColor(Color.Transparent).enabled(!this.busy)
              .onClick(() => { this.confirmDeletion(doc); })
          }
        }.width('100%')
      }, (doc: DocumentSummary): string => doc.documentId)
    }.width('100%').alignItems(HorizontalAlign.Start)
  }

  @Builder
  newPage() {
    this.header('新建文书', true)
    Text('文书类型').fontSize(15).fontColor(INK)
    Select(this.templates.map((template: PublishedTemplateChoice): SelectOption =>
      ({ value: documentTypeLabel(template.documentType) })))
      .selected(this.templateIndex).value(documentTypeLabel(this.templates[this.templateIndex]?.documentType))
      .width('100%').enabled(!this.busy)
      .onSelect((index: number) => { this.templateIndex = index; })
    Text(factInputHint(this.templates[this.templateIndex]?.documentType)).fontSize(15).fontColor(MUTED)
    Text('文书名称（选填）').fontSize(15).fontColor(INK)
    TextInput({ placeholder: titlePlaceholder(this.templates[this.templateIndex]?.documentType), text: this.title })
      .height(50).enabled(!this.busy)
      .onChange((value: string) => { this.title = value; this.errorText = ''; })
    this.feedback()
    Button('创建并填写').height(48).width('100%').backgroundColor(GREEN)
      .enabled(!this.busy && this.templates[this.templateIndex] !== undefined)
      .onClick(() => { this.createDocument(); })
  }

  @Builder
  reviewsPage() {
    this.header(this.selectedTask === null ? '审核待办' : '审核文书', true)
    this.feedback()
    if (this.selectedTask === null) {
      if (this.reviewResult !== '') Text(this.reviewResult).fontSize(15).fontColor(GREEN)
      Button('刷新待办', { type: ButtonType.Normal }).height(44).enabled(!this.busy)
        .backgroundColor('#E4EBE4').fontColor(GREEN)
        .onClick(() => { this.perform(async () => { await this.loadReviewPage(''); }, '待办读取失败，请重试。'); })
      if (this.busy) {
        Text('正在读取待办…').fontSize(14).fontColor(MUTED)
      } else if (this.reviewLoaded && this.tasks.length === 0) {
        Text('暂无需要你审核的文书。').fontSize(15).fontColor(MUTED)
      }
      ForEach(this.tasks, (task: ReviewTask) => {
        Button({ type: ButtonType.Normal }) {
          Column({ space: 6 }) {
            Text(documentName(task.title, task.createdAt)).fontSize(17).fontColor(INK)
            Text(versionLabel(task.versionNo) + ' · ' + documentState(task.versionStatus ?? 'PENDING_REVIEW') +
              (!task.title || displayTime(task.createdAt) === '' ? '' : ' · ' + displayTime(task.createdAt)))
              .fontSize(13).fontColor(MUTED)
          }.width('100%').alignItems(HorizontalAlign.Start).padding(14)
        }.width('100%').constraintSize({ minHeight: 62 }).borderRadius(12).backgroundColor(Color.White)
          .enabled(!this.busy).onClick(() => { this.openReview(task); })
      }, (task: ReviewTask): string => task.reviewTaskId)
      if (this.taskCursor !== '') {
        Button('加载更多待办').enabled(!this.busy)
          .onClick(() => { this.perform(async () => { await this.loadReviewPage(this.taskCursor); }, '待办读取失败，请重试。'); })
      }
    } else {
      Text(documentName(this.selectedTask.title, this.selectedTask.createdAt)).fontSize(21).fontColor(INK)
      Text(versionLabel(this.selectedTask.versionNo)).fontSize(14).fontColor(MUTED)
      Text(this.reviewBody).fontSize(16).lineHeight(25).width('100%').padding(16)
        .backgroundColor(Color.White).borderRadius(12)
      Text('审核意见（退回时必填）').fontSize(15).fontColor(INK)
      TextArea({ placeholder: '请填写审核意见', text: this.reviewOpinion }).height(96)
        .enabled(!this.busy).onChange((value: string) => { this.reviewOpinion = value; })
      Row({ space: 12 }) {
        Button('通过').height(48).layoutWeight(1).backgroundColor(GREEN).enabled(!this.busy)
          .onClick(() => { this.decideReview('APPROVED'); })
        Button('退回修改').height(48).layoutWeight(1).backgroundColor('#E4EBE4').fontColor(GREEN)
          .enabled(!this.busy && this.reviewOpinion.trim() !== '').onClick(() => { this.decideReview('REJECTED'); })
      }.width('100%')
    }
  }

  private startCaseExtraction(retry: boolean = false, polling: boolean = false): void {
    clearTimeout(this.caseTimer);
    const api = this.api;
    const current = this.current;
    if (api === null || current === null || this.step !== 'draft') return;
    if (!polling) this.casePolls = 120;
    this.perform(async () => {
      const model = this.flow();
      await model.saveDraft();
      const revision = model.caseRevision;
      const state = await api.queryCaseExtraction(current.documentId, current.versionId, revision,
        util.generateRandomUUID(true), retry);
      if (model.currentDocument?.versionId !== current.versionId || this.step !== 'draft') return;
      this.caseRevision = revision;
      this.caseMessage = caseProgress(state);
      if (state.running) {
        if (this.casePolls > 0) {
          this.casePolls--;
          this.caseTimer = setTimeout(() => {
            if (this.current?.versionId === current.versionId && this.step === 'draft' && !this.caseVisible &&
              this.flow().caseRevision === revision && this.draftState === 'saved') {
              this.startCaseExtraction(false, true);
            }
          }, 2000);
        }
        return;
      }
      const review = state.review;
      if (review === null) return;
      this.caseIncomplete = !review.complete;
      const fields = (await model.caseFields()).map((field: FormField): FormField => {
        const placement = formFieldPlacement(current.documentType, field);
        const group = placement.subsection === '' ? placement.section : placement.section + ' · ' + placement.subsection;
        return { code: field.code, required: field.required, label: formFieldLabel(field), group: group,
          options: field.options };
      });
      this.caseRows = contractFactRows(review, fields, model.elements, model.draftText)
        .concat(pendingSourceRows(review, model.draftText));
      this.caseVisible = true;
      this.pageScroller.scrollEdge(Edge.Top);
    }, '暂时无法读取提取结果，可继续查询或直接填写。');
  }

  private openCaseForm(path: string = ''): void {
    clearTimeout(this.caseTimer);
    this.perform(async () => {
      await this.flow().openManualForm();
      this.caseVisible = false;
      this.elementsSaved = false;
      if (path !== '') {
        this.focusFormField(path);
      } else {
        this.pageScroller.scrollEdge(Edge.Top);
      }
    }, '暂时无法打开手工表单。');
  }

  private adoptCaseFacts(ids: string[]): void {
    const rows = this.caseRows.filter((row: FactReviewRow): boolean => ids.includes(row.id));
    this.perform(async () => {
      await this.flow().adoptCaseRows(this.caseRevision, rows);
      this.caseVisible = false;
      this.elementsDirty = false;
      this.elementsSaved = true;
      this.pageScroller.scrollEdge(Edge.Top);
    }, '暂时无法保存所选内容，请检查补充事实长度或重新提取。');
  }

  @Builder
  draftPage() {
    CaseFactInput({ documentType: this.current?.documentType ?? '', text: this.draftText, busy: this.busy,
      canEdit: this.current?.canEdit === true, canExtract: this.current?.canGenerate === true,
      saveState: draftStateLabel(this.draftState), progress: this.caseMessage,
      hasTask: this.draftState === 'saved' && this.api?.hasCaseExtraction(this.current?.documentId ?? '',
        this.current?.versionId ?? '', this.model?.caseRevision ?? -1) === true,
      onEdit: (value: string) => {
        clearTimeout(this.caseTimer);
        this.caseMessage = '';
        this.flow().editText(value);
        this.sync();
      },
      onSave: () => { this.perform(async () => { await this.flow().saveDraft(); }, '草稿保存失败，输入已保留。'); },
      onExtract: () => { this.startCaseExtraction(); },
      onManual: () => { this.openCaseForm(); } })
    if (this.elements.length > 0 && this.current?.canEdit !== true) {
      Button('查看已保存的信息').height(48).enabled(!this.busy && this.draftState === 'saved')
        .onClick(() => { this.flow().resumeElementReview(); this.sync(); })
    }
  }

  private formLabel(code: string): string {
    const field = this.flow().formFields.find(item => item.code === code);
    return field === undefined ? elementLabel(code) : formFieldLabel(field);
  }

  private formHint(code: string): string {
    return this.flow().formFields.find(field => field.code === code)?.hint ?? '请核对并填写';
  }

  private formOptions(code: string): string[] {
    return this.flow().formFields.find(field => field.code === code)?.options ?? [];
  }

  private formGroups(): string[] {
    return this.model === null ? [] : formSections(this.current?.documentType, this.model.formFields);
  }

  private formSubgroups(): string[] {
    return this.model === null ? [] :
      formSubsections(this.current?.documentType, this.model.formFields, this.formGroup);
  }

  private focusFormField(path: string): void {
    const field = this.flow().formFields.find(item => item.code === path);
    if (field === undefined) return;
    const placement = formFieldPlacement(this.current?.documentType, field);
    this.formGroup = placement.section || (this.formGroups().includes('其他条款') ? '其他条款' : '');
    this.formSubgroup = placement.subsection;
    const version = this.current?.versionId;
    setTimeout(() => {
      if (this.current?.versionId === version && this.step === 'elements') this.locateCourtField(path);
    }, 150);
  }

  private displayedElements(): ReviewedElement[] {
    if (this.formGroup === '') return this.elements;
    const type = this.current?.documentType;
    const fields = this.flow().formFields.filter(field =>
      isInFormSection(formFieldPlacement(type, field), this.formGroup, this.formSubgroup));
    const codes = new Set<string>(fields.map(field => field.code));
    return this.elements.filter((item: ReviewedElement): boolean => codes.has(item.code));
  }

  private editElement(code: string, value: string): void {
    if (this.elements.find((item: ReviewedElement): boolean => item.code === code)?.value === value) return;
    this.flow().setElement(code, value);
    this.elementsDirty = true;
    this.elementsSaved = false;
    this.elements = this.flow().elements;
  }

  @Builder
  elementsPage() {
    Text(isContract(this.current?.documentType) ? '核对合同条款' : '核对信息').fontSize(22).fontWeight(FontWeight.Medium).fontColor(INK)
    if (this.confirmed) {
      Text('信息已确认。').fontSize(15).fontColor(MUTED)
    } else {
      Text('请逐项核对，补充缺失的信息。').fontSize(15).fontColor(MUTED)
      if (this.formGroup !== '') {
        Select(this.formGroups().map((group: string): SelectOption => ({ value: group })))
          .value(this.formGroup).selected(this.formGroups().indexOf(this.formGroup))
          .width('100%').enabled(!this.busy).accessibilityDescription('切换填写分组')
          .onSelect((_index: number, value: string) => {
            this.formGroup = value;
            this.formSubgroup = this.formSubgroups()[0] ?? '';
          })
        if (this.formSubgroups().length > 1) {
          Select(this.formSubgroups().map((group: string): SelectOption => ({ value: group })))
            .value(this.formSubgroup).selected(this.formSubgroups().indexOf(this.formSubgroup))
            .width('100%').enabled(!this.busy).accessibilityDescription('切换分组内的明细')
            .onSelect((_index: number, value: string) => { this.formSubgroup = value; })
        }
      }
      ForEach(this.displayedElements(), (element: ReviewedElement) => {
        Column({ space: 8 }) {
          Text(this.formLabel(element.code)).fontSize(16).fontColor(INK)
          Text(element.pending ? '待核对' : sourceLabel(element.sourceKind)).fontSize(13).fontColor(MUTED)
          if (this.formOptions(element.code).length > 0) {
            Select(['留空'].concat(this.formOptions(element.code)).map((item: string): SelectOption => ({ value: item })))
              .value(element.value || '留空')
              .enabled(!this.busy && this.current?.canEdit === true)
              .onSelect((index: number, value: string) => {
                this.editElement(element.code, index === 0 ? '' : value);
              })
          } else {
            TextArea({ placeholder: this.formHint(element.code), text: element.value }).height(80)
              .enabled(!this.busy && this.current?.canEdit === true)
              .onChange((value: string) => { this.editElement(element.code, value); })
          }
        }.width('100%').padding(13).alignItems(HorizontalAlign.Start).backgroundColor(Color.White).borderRadius(10).id('d01-field-' + element.code)
      }, (element: ReviewedElement): string => element.code)
      if (this.current?.canEdit) {
        ForEach(this.issues, (issue: ValidationIssue) => {
          if (this.flow().formFields.some(field => field.code === issue.code)) {
            Button(issueLabel(issue.kind) + ' · ' + this.formLabel(issue.code), { type: ButtonType.Normal })
              .fontSize(14).fontColor(ERROR).backgroundColor(Color.White).constraintSize({ minHeight: 44 })
              .enabled(!this.busy).onClick(() => { this.focusFormField(issue.code); })
          } else {
            Text(issueLabel(issue.kind) + ' · ' + this.formLabel(issue.code)).fontSize(14).fontColor(ERROR)
          }
        }, (issue: ValidationIssue): string => issue.code + issue.kind)
        if (this.elementsSaved) Text('核对信息已保存。').fontSize(14).fontColor(GREEN)
        Button('保存核对信息', { type: ButtonType.Normal }).height(44)
          .backgroundColor('#E4EBE4').fontColor(GREEN).enabled(!this.busy && this.elements.length > 0)
          .onClick(() => {
            this.perform(async () => {
              await this.flow().saveElements();
              this.elementsDirty = false;
              this.elementsSaved = true;
            }, '暂时无法保存核对信息，输入已保留。');
          })
        Button('检查并确认信息').width('100%').height(48).backgroundColor(GREEN).enabled(!this.busy)
          .onClick(() => {
            this.perform(async () => {
              const model = this.flow();
              await model.validate();
              this.elementsDirty = false;
              await model.confirm();
            }, '请核对下方提示，或稍后重试。');
          })
      }
    }
  }

  @Builder
  resultPage() {
    Column({ space: 10 }) {
      Text(documentState(this.current?.status ?? '')).fontSize(22).fontWeight(FontWeight.Medium).fontColor(INK)
      if ((this.model?.reviewTaskId ?? '') !== '') {
        Text('审核任务 ' + this.flow().reviewTaskId).fontSize(13).fontColor(MUTED)
      }
      if (this.current?.status === 'PENDING_REVIEW') {
        Text('文书已交给指定审核人。').fontSize(15).fontColor(MUTED)
        Button('刷新审核结果').height(46).enabled(!this.busy).backgroundColor(GREEN)
          .onClick(() => { this.refreshCurrent(); })
      }
      if (this.current?.status === 'APPROVED' && this.current?.documentType === 'D01' &&
        this.current?.courtForm !== true &&
        this.templates.some((item: PublishedTemplateChoice): boolean => item.courtForm === true)) {
        Button('复制为法院版草稿').height(48).width('100%').enabled(!this.busy)
          .onClick(() => { this.copyCourtDraft(); })
      }
      if (this.current?.status === 'APPROVED' && this.current?.canExport) {
        if (this.downloadStage === 'idle' || this.downloadStage === 'failed') {
          Button('下载 Word 文书（.docx）').height(48).width('100%').backgroundColor(GREEN).enabled(!this.busy)
            .onClick(() => { this.startDownload(); })
        }
        if (this.downloadStage === 'downloaded') {
          Button('保存文件').height(48).width('100%').backgroundColor(GREEN).enabled(!this.busy)
            .onClick(() => { this.saveDownload(); })
        }
        if (this.downloadStage === 'saved') {
          Button('打开文件').height(48).width('100%').backgroundColor(GREEN).enabled(!this.busy)
            .onClick(() => { this.openDownload(); })
        }
        if (this.downloadMessage !== '') Text(this.downloadMessage).fontSize(15).fontColor(MUTED)
      }
    }.width('100%').alignItems(HorizontalAlign.Start).padding(16).backgroundColor(Color.White).borderRadius(12)
  }

  @Builder
  documentPage() {
    this.header(this.current?.label ?? '文书详情', true)
    if (this.current !== null) {
      Text((this.current.title?.trim() ? documentTypeLabel(this.current.documentType) + ' · ' : '') +
        versionLabel(this.current.versionNo) + (this.step === 'done' ? '' : ' · ' + documentState(this.current.status)))
        .fontSize(14).fontColor(MUTED)
    }
    this.feedback()
    if (this.historyOpen) {
      ForEach(this.history, (item: VersionHistoryEntry) => {
        Column({ space: 4 }) {
          Button(versionLabel(item.versionNo) + ' · ' + documentState(item.status))
            .enabled(!this.busy && !this.previewBusy).onClick(() => { this.selectVersion(item.versionId); })
          if (item.opinion !== null && item.opinion !== '') Text(item.opinion).fontSize(14)
        }.width('100%').alignItems(HorizontalAlign.Start)
      }, (item: VersionHistoryEntry): string => item.versionId)
      if (this.historyMore) Button('更多版本').enabled(!this.busy).onClick(() => { this.readHistory(true); })
      Button('收起版本历史').enabled(!this.busy).onClick(() => { this.historyOpen = false; })
    } else {
      Button('版本历史').enabled(!this.busy && !this.previewBusy).onClick(() => { this.readHistory(false); })
    }
    if (this.busy) Text('正在处理…').fontSize(14).fontColor(MUTED)
    if (this.current !== null && this.current.courtForm === true &&
      (this.current.status === 'DRAFT' || this.current.status === 'CONFIRMED')) {
      ForEach([this.current], (current: DocumentSummary) => {
        D01CourtFormEditor({ api: this.api, documentId: current.documentId, versionId: current.versionId,
          canEdit: current.canEdit === true, canGenerate: current.canGenerate === true,
          compactAvailable: this.compactCourtTemplate() !== undefined,
          copyCompact: (revision: number) => { this.copyCourtDraft(revision); },
          submitted: () => { this.refreshCurrent(); },
          onUnauthorized: () => { this.perform(async () => {}, '请重新登录。'); },
          onDraftState: (busy: boolean, unsaved: boolean) => {
            this.courtDraftBusy = busy;
            this.courtDraftUnsaved = unsaved;
          },
          onLocateIssue: (path: string) => { this.locateCourtField(path); },
          onStageChanged: () => { this.pageScroller.scrollEdge(Edge.Top); } })
      }, (current: DocumentSummary): string => current.documentId + ':' + current.versionId)
    } else if (this.caseVisible && this.step === 'draft') {
      CaseFactReviewPanel({ documentType: this.current?.documentType ?? '', rows: this.caseRows, source: this.draftText, progress: this.caseMessage,
        busy: this.busy, canEdit: this.current?.canEdit === true,
        canRetry: this.caseIncomplete && this.current?.canGenerate === true,
        onApply: (ids: string[]) => { this.adoptCaseFacts(ids); },
        onFill: (path: string) => { this.openCaseForm(path); },
        onBack: () => { this.caseVisible = false; },
        onManual: () => { this.openCaseForm(); },
        onRetry: () => { this.caseVisible = false; this.startCaseExtraction(true); } })
    } else if (this.step === 'draft') {
      this.draftPage()
    } else if (this.confirmed && this.step !== 'done' && this.current?.canGenerate === true) {
      GenerationPreviewEditor({ api: this.api, documentId: this.current?.documentId ?? '',
        versionId: this.current?.versionId ?? '', snapshotId: this.model?.snapshotId ?? '',
        sourceRevision: this.model?.previewRevision ?? 0, activeTask: this.model?.previewTaskId ?? '',
        canEdit: this.current?.canEdit === true,
        activity: (busy: boolean, _pending: boolean) => { this.previewBusy = busy; },
        submitted: () => { this.refreshCurrent(); },
        unauthorized: () => { this.perform(async () => {}, '请重新登录。'); } })
    } else if (this.step === 'elements') {
      this.elementsPage()
    } else {
      this.resultPage()
      if ((this.current?.status === 'REJECTED' || this.current?.status === 'APPROVED') &&
        this.current?.canEdit === true) {
        Button(this.current?.status === 'REJECTED' ? '修订退回文书' : '复制为新草稿')
          .enabled(!this.busy).onClick(() => { this.deriveDraft(); })
      }
      if (this.reviewedBody !== '') {
        Column({ space: 10 }) {
          Text('送审正文').fontSize(17).fontWeight(FontWeight.Medium).fontColor(GREEN)
          Text(this.reviewedBody).fontSize(15).lineHeight(25).fontColor(INK).width('100%')
        }.width('100%').alignItems(HorizontalAlign.Start).padding(16).backgroundColor(Color.White).borderRadius(12)
      }
    }
  }

  build() {
    Column() {
      if (this.sessionState === 'authenticated' && this.page === 'grants') {
        D01DocumentGrantPage({ api: this.api, onClose: () => { this.goBack(); },
          onUnauthorized: () => { this.perform(async () => {}, '请重新登录。'); },
          onBusyChange: (busy: boolean) => { this.grantBusy = busy; },
          onDeleted: (documentId: string) => { this.onDocumentDeleted(documentId); } })
      } else {
        Scroll(this.pageScroller) {
          Column({ space: 16 }) {
            if (this.sessionState !== 'authenticated') {
              this.loginPage()
            } else if (this.page === 'new') {
              this.newPage()
            } else if (this.page === 'reviews') {
              this.reviewsPage()
            } else if (this.step === 'documents') {
              this.documentsPage()
            } else {
              this.documentPage()
            }
          }.width('100%').constraintSize({ maxWidth: this.caseVisible || this.current?.courtForm === true ? 1160 : 760 }).alignItems(
            this.sessionState === 'authenticated' ? HorizontalAlign.Start : HorizontalAlign.Center)
            .padding({ left: 20, right: 20, top: 22, bottom: 28 })
        }.align(Alignment.Top).width('100%').height('100%').id('d01-scroll')
      }
    }.width('100%').height('100%').backgroundColor(PAPER)
  }
}
