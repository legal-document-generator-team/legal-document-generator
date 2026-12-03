import { common } from '@kit.AbilityKit';
import { util } from '@kit.ArkTS';
import { D01FlowModel } from '../../common/main/D01FlowModel';
import { D01DocumentGrantPage } from '../admin/D01DocumentGrantPage';
import type { DocumentSummary, FormField, ReviewerSummary } from '../../common/main/D01FlowContracts';
import type { ReviewedElement } from '../../common/main/ElementReviewModel';
import type { ValidationIssue } from '../../common/main/DraftValidationGate';
import type { SessionContext } from '../../common/main/SessionRestorer';
import { ApiClient, MemorySession } from '../../common/network/ApiClient';
import { HarmonyHttpTransport, TransportFailure } from '../../common/network/HarmonyHttpTransport';
import { ApiFailure, DocumentApi } from '../../common/main/DocumentApi';
import type { PublishedTemplateChoice, ReviewTask } from '../../common/main/DocumentApi';
import { HarmonyAssetSessionStorage } from '../../common/storage/HarmonyAssetSessionStorage';
import {
  D01ApiAuthGateway, D01ApiConfirmationGateway, D01ApiDocumentGateway, D01ApiDraftGateway,
  D01ApiExportGateway, D01ApiGenerationGateway, D01ApiValidationGateway
} from '../../common/main/D01ApiAdapters';
import { ExportDownload } from '../../common/main/ExportDownload';
import { HarmonyFileStore } from '../../common/storage/HarmonyFileStore';
import { common } from '@kit.AbilityKit';
import { isSecureOrigin } from '../../common/network/RequestPolicy';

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

interface LiveWiring {
  model: D01FlowModel;
  api: DocumentApi;
}

function createLiveFlow(origin: string): LiveWiring {
  const session = new MemorySession();
  const client = new ApiClient(origin, new HarmonyHttpTransport(), session);
  const api = new DocumentApi(client, session, origin);
  const drafts = new D01ApiDraftGateway(api);
  const documents = new D01ApiDocumentGateway(api, drafts);
  const nextKey: () => string = (): string => util.generateRandomUUID(true);
  const model = new D01FlowModel({
    auth: new D01ApiAuthGateway(api),
    documents: documents,
    draft: drafts,
    validation: new D01ApiValidationGateway(api),
    confirmation: new D01ApiConfirmationGateway(api),
    generation: new D01ApiGenerationGateway(api),
    manualReview: documents,
    storage: new HarmonyAssetSessionStorage(),
    sessionContext: new ApiSessionContext(session, origin),
    templateVersionId: '',
    idempotencyKey: nextKey
  });
  return { model: model, api: api };
}

@Component
export struct D01MainPage {
  origin: string = '';
  private activeModel: D01FlowModel | null = null;
  @State private step: string = 'login';
  @State private page: string = 'documents';
  @State private busy: boolean = false;
  @State private restoring: boolean = false;
  @State private errorText: string = '';
  @State private loginName: string = '';
  @State private password: string = '';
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
  @State private formFields: FormField[] = [];
  @State private pendingCodes: string[] = [];
  @State private validationState: string = 'unchecked';
  @State private issues: ValidationIssue[] = [];
  @State private elementsDirty: boolean = false;
  @State private elementsSaved: boolean = false;
  @State private confirmed: boolean = false;
  @State private reviewers: ReviewerSummary[] = [];
  @State private selectedReviewerId: string = '';
  @State private canGenerate: boolean = false;
  @State private canSubmitReview: boolean = false;
  @State private generationState: string = 'idle';
  @State private downloadStage: string = 'idle';
  @State private downloadMessage: string = '';
  @State private tasks: ReviewTask[] = [];
  @State private taskCursor: string = '';
  @State private reviewLoaded: boolean = false;
  @State private selectedTask: ReviewTask | null = null;
  @State private reviewBody: string = '';
  @State private reviewRevision: number = 0;
  @State private reviewOpinion: string = '';
  @State private documentStatus: string = '';
  @State private currentReviewTaskId: string = '';
  @State private needsReviewReadback: boolean = false;

  private requireModel(): D01FlowModel {
    const current = this.activeModel;
    if (current === null) throw new Error('项目服务尚未连接');
    return current;
  }

  aboutToAppear(): void {
    if (!isSecureOrigin(this.origin)) {
      this.configError = '请输入有效的项目 HTTPS 地址';
      return;
    }
    const wiring = createLiveFlow(this.origin);
    this.activeModel = wiring.model;
    this.api = wiring.api;
    this.restoreSession();
  }

  private async restore(): Promise<void> {
    this.restoring = true;
    await this.perform(async () => {
      await this.requireModel().restore();
    });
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

  private sync(): void {
    const model = this.requireModel();
    const current = model.currentDocument;
    const view = model.flowView();
    this.step = model.step;
    this.sessionState = model.sessionState;
    this.documents = model.documents;
    this.currentLabel = current === null ? '' : current.label;
    this.documentStatus = current === null ? '' : current.status;
    this.draftText = model.draftText;
    this.draftState = model.draftState;
    this.draftError = model.draftError;
    this.elements = model.elements;
    this.formFields = model.formFields;
    this.pendingCodes = model.pendingCodes;
    this.validationState = model.validationState;
    this.issues = model.issues;
    this.validationError = model.validationError;
    this.snapshotId = model.snapshotId;
    this.currentReviewTaskId = model.reviewTaskId;
    this.needsReviewReadback = model.needsReviewReadback;
    this.reviewers = model.reviewers;
    this.selectedReviewerId = model.selectedReviewerId;
    this.canGenerate = model.canGenerate;
    this.canSubmitReview = model.canSubmitReview;
    this.generationState = model.generationState;
    this.failureCode = model.generationFailureCode;
    this.statusText = view.statusText;
    this.tone = view.tone;
  }

  private toneColor(): ResourceColor {
    if (this.tone === 'error') {
      return Color.Red;
    }
    if (this.tone === 'warning') {
      return Color.Orange;
    }
  }

  private async doLogin(): Promise<void> {
    await this.perform(async () => {
      await this.requireModel().login(this.loginName, this.loginPassword);
    });
  }

  private async doLogout(): Promise<void> {
    await this.perform(async () => {
      await this.requireModel().logout();
      this.grantPageOpen = false;
      this.closeReviews();
    });
  }

  private async login(): Promise<void> {
    await this.perform(async () => {
      await this.requireModel().refreshDocuments();
    });
  }

  private async doCreateDocument(): Promise<void> {
    await this.perform(async () => {
      await this.requireModel().createDocument();
    });
  }

  private async doOpenDocument(documentId: string, versionId: string): Promise<void> {
    await this.perform(async () => {
      await this.requireModel().openDocument(documentId, versionId);
      this.resetDownload();
    }, '暂时无法打开新文书，请刷新列表确认是否已创建。');
  }

  private async doSaveDraft(): Promise<void> {
    await this.perform(async () => {
      await this.requireModel().saveDraft();
    });
  }

  private async doExtract(): Promise<void> {
    await this.perform(async () => {
      await this.requireModel().extract();
    });
  }

  private async doSaveElements(): Promise<void> {
    await this.perform(async () => {
      await this.requireModel().saveElements();
    });
  }

  private async doValidate(): Promise<void> {
    await this.perform(async () => {
      await this.requireModel().validate();
    });
  }

  private async doOpenManualForm(): Promise<void> {
    await this.perform(async () => {
      await this.requireModel().openManualForm();
    });
  }

  private async doSubmitReview(): Promise<void> {
    await this.perform(async () => {
      await this.requireModel().submitReview();
    });
  }

  private async doConfirm(): Promise<void> {
    await this.perform(async () => {
      await this.requireModel().confirm();
    });
  }

  private async doGenerate(): Promise<void> {
    await this.perform(async () => {
      await this.requireModel().generate();
    });
  }

  private async doRefreshGeneration(): Promise<void> {
    await this.perform(async () => {
      await this.requireModel().pollGeneration();
    });
  }

  private async doRetryGeneration(): Promise<void> {
    await this.perform(async () => {
      await this.requireModel().retryGeneration();
    });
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
      recorded = true;
    });
    if (recorded) await this.openReviews();
  }

  private closeReviews(): void {
    this.reviewOpen = false;
    this.reviewTasks = [];
    this.selectedReview = null;
    this.reviewBody = '';
    this.reviewOpinion = '';
  }

  private async refreshCurrent(): Promise<void> {
    await this.perform(async () => {
      const current = this.requireModel().currentDocument;
      if (current !== null) await this.requireModel().openDocument(current.documentId, current.versionId);
    });
  }

  private async doDownload(): Promise<void> {
    if (this.api === null) {
      this.downloadError = '项目服务尚未连接';
      return;
    }
    const current = this.requireModel().currentDocument;
    if (current === null) {
      this.downloadError = '尚未打开文书';
      return;
    }
    this.resetDownload();
    this.downloadStage = 'downloading';
    try {
      const context = getContext(this) as common.UIAbilityContext;
      const store: HarmonyFileStore = new HarmonyFileStore(context);
      const download: ExportDownload =
        new ExportDownload(new D01ApiExportGateway(this.api), current.documentId, current.versionId);
      await download.download();
      if (download.stage === 'downloaded') {
        await download.save(store);
      }
      if (download.stage === 'saved') {
        await download.open(store);
      }
      this.downloadStage = download.stage;
      this.downloadFilename = download.filename;
      this.downloadBytes = download.byteLength;
      this.downloadRequestId = download.requestId;
      if (download.stage === 'failed') {
        this.downloadError = download.error;
      }
    } catch (error) {
      this.downloadStage = 'failed';
      this.downloadError = error instanceof Error ? error.message : '下载失败';
    }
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
      this.fileStore = new HarmonyFileStore(context, D01_NAME + '-' + versionLabel(current.versionNo) + '.docx');
      this.downloadStage = 'downloading';
      this.downloadMessage = '正在下载文书…';
      await download.download();
      this.downloadStage = download.stage;
      this.downloadMessage = download.stage === 'downloaded' ? '下载完成，请选择保存位置。' :
        '下载失败，请确认审核和授权状态后重试。';
    }, '下载失败，请稍后重试。');
  }

  private doBack(): void {
    this.resetDownload();
    this.requireModel().backToDocuments();
    this.sync();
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
  configErrorView() {
    Column({ space: 12 }) {
      Text('配置错误')
        .fontSize(20)
        .fontWeight(FontWeight.Bold)
      Text(this.configError)
        .fontSize(14)
        .fontColor(Color.Red)
      Text('请返回并输入项目 HTTPS 服务地址。')
        .fontSize(12)
        .fontColor(Color.Gray)
    }
  }

  @Builder
  loginView() {
    Scroll() {
      Column({ space: 14 }) {
        Text('法律文书辅助生成')
          .fontSize(24)
          .fontWeight(FontWeight.Bold)
        Text('D01 民事起诉状')
          .fontSize(14)
          .fontColor(Color.Blue)
        TextInput({ placeholder: '登录名', text: this.loginName })
          .onChange((value: string) => {
            this.loginName = value;
          })
        TextInput({ placeholder: '密码', text: this.loginPassword })
          .type(InputType.Password)
          .onChange((value: string) => {
            this.loginPassword = value;
          })
        Button('登录')
          .width('100%')
          .enabled(!this.busy)
          .onClick(() => {
            this.doLogin();
          })
        if (this.busy) {
          Text('正在登录…').fontSize(13).fontColor(Color.Gray)
        }
        if (this.errorText !== '') {
          Text(this.errorText).fontSize(13).fontColor(Color.Red)
        }
        Text('项目服务 ' + this.origin)
          .fontSize(12)
          .fontColor(Color.Gray)
      }
      .width('100%')
      .padding({ top: 48 })
    }
    .width('100%')
    .height('100%')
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
        Button({ type: ButtonType.Normal }) {
          Row({ space: 10 }) {
            Column({ space: 6 }) {
              Text(doc.label).fontSize(17).fontWeight(FontWeight.Medium).fontColor(INK)
              Text(versionLabel(doc.versionNo) + (!doc.title || displayTime(doc.createdAt) === '' ? '' :
                ' · ' + displayTime(doc.createdAt))).fontSize(13).fontColor(MUTED)
            }.layoutWeight(1).alignItems(HorizontalAlign.Start)
            Text(documentState(doc.status)).fontSize(13).fontColor(GREEN)
          }.padding(15).width('100%')
        }.width('100%').constraintSize({ minHeight: 62 }).borderRadius(12).backgroundColor(Color.White)
          .enabled(!this.busy).onClick(() => { this.openDocument(doc); })
      }, (doc: DocumentSummary): string => doc.documentId)
    }.width('100%').alignItems(HorizontalAlign.Start)
  }

  @Builder
  newPage() {
    this.header('新建文书', true)
    Text('文书类型').fontSize(15).fontColor(INK)
    Select(this.templates.map((_template: PublishedTemplateChoice): SelectOption => ({ value: D01_NAME })))
      .selected(this.templateIndex).value(D01_NAME).width('100%')
      .onSelect((index: number) => { this.templateIndex = index; })
    Text('文书名称（选填）').fontSize(15).fontColor(INK)
    TextInput({ placeholder: '例如：借款材料整理', text: this.title }).height(50)
      .onChange((value: string) => { this.title = value; this.errorText = ''; })
    this.feedback()
    Button('创建并填写').height(48).width('100%').backgroundColor(GREEN).enabled(!this.busy)
      .onClick(() => { this.createDocument(); })
  }

  @Builder
  documentView() {
    Column({ space: 10 }) {
      Row({ space: 8 }) {
        Text(this.currentLabel)
          .fontSize(18)
          .fontWeight(FontWeight.Bold)
          .layoutWeight(1)
        Button('返回').enabled(!this.busy).onClick(() => {
          this.doBack();
        })
      }
      .width('100%')

      Text(this.statusText).fontSize(13).fontColor(this.toneColor())

      if (this.api !== null) {
        Button('授权此文书', { type: ButtonType.Normal })
          .enabled(!this.busy)
          .onClick(() => {
            const current = this.requireModel().currentDocument;
            if (current !== null) this.openDocumentGrants(current.documentId);
          })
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

  @Builder
  draftView() {
    Column({ space: 8 }) {
      Text('事实描述').fontSize(15).fontWeight(FontWeight.Medium)
      TextArea({ placeholder: '请输入案件事实（仅使用虚构数据）', text: this.draftText })
        .height(220)
        .onChange((value: string) => {
          this.draftText = value;
          this.requireModel().editText(value);
        })
      Row({ space: 8 }) {
        Text('保存状态：' + this.draftState)
          .fontSize(12)
          .fontColor(Color.Gray)
          .layoutWeight(1)
        Button('保存').enabled(!this.busy && this.requireModel().canSave).onClick(() => {
          this.doSaveDraft();
        })
      }
      .width('100%')
      if (this.draftError !== '') {
        Text(this.draftError).fontSize(12).fontColor(Color.Red)
      }
      Button('保存并提取候选要素')
        .width('100%')
        .enabled(!this.busy && this.requireModel().canExtract)
        .onClick(() => {
          this.perform(async () => {
            await this.flow().extract();
            this.elementsDirty = false;
            this.elementsSaved = false;
          }, '暂时无法提取信息，请稍后重试。');
        })
      Button('手工录入要素')
        .width('100%')
        .enabled(!this.busy)
        .onClick(() => { this.doOpenManualForm(); })
      Text('模型提取结果需要人工核对。')
        .fontSize(12)
        .fontColor(Color.Gray)
    }
    if (this.elements.length > 0) {
      Button('查看已保存的信息', { type: ButtonType.Normal })
        .height(44).backgroundColor('#E4EBE4').fontColor(GREEN).enabled(!this.busy && this.draftState === 'saved')
        .onClick(() => { this.flow().resumeElementReview(); this.sync(); })
    }
  }

  @Builder
  elementsPage() {
    Text(this.confirmed ? '选择审核人并生成' : '核对信息').fontSize(22).fontWeight(FontWeight.Medium).fontColor(INK)
    if (this.confirmed) {
      if (this.current?.canGenerate) {
        this.reviewerPicker()
        Button('生成并送审').height(48).width('100%').backgroundColor(GREEN)
          .enabled(!this.busy && this.selectedReviewer !== '')
          .onClick(() => { this.perform(async () => { await this.flow().generate(); }, '暂时无法发起生成，请稍后重试。'); })
      }
    } else {
      Text('请逐项核对，补充缺失的信息。').fontSize(15).fontColor(MUTED)
      ForEach(this.elements, (element: ReviewedElement) => {
        Column({ space: 4 }) {
          Row({ space: 8 }) {
            Text(this.formFields.some((field: FormField) => field.code === element.code && field.required)
              ? element.code + '（必填）' : element.code)
              .fontSize(12)
              .fontColor(Color.Gray)
              .layoutWeight(1)
            Text(element.sourceKind + (element.pending ? ' · 待确认' : ''))
              .fontSize(11)
              .fontColor(element.pending ? Color.Orange : Color.Green)
          }
          .width('100%')
          TextArea({ placeholder: '请输入或确认', text: element.value })
            .enabled(!this.busy && this.snapshotId === '')
            .onChange((value: string) => {
              this.requireModel().setElement(element.code, value);
              this.sync();
            })
        }
        .alignItems(HorizontalAlign.Start)
        .padding(10)
        .width('100%')
        .backgroundColor(Color.White)
        .borderRadius(8)
      }, (element: ReviewedElement) => element.code)

      if (this.snapshotId === '') {
        Row({ space: 8 }) {
          Button('保存要素').enabled(!this.busy).onClick(() => {
            this.doSaveElements();
          })
          Button('校验').enabled(!this.busy && this.requireModel().canValidate).onClick(() => {
            this.doValidate();
          })
        }
        .width('100%')

        if (this.validationState === 'valid') {
          Text('校验通过，可以确认。').fontSize(13).fontColor(Color.Green)
        }
        if (this.issues.length > 0) {
          Column({ space: 4 }) {
            ForEach(this.issues, (issue: ValidationIssue) => {
              Text(issue.kind + ' · ' + issue.code + '：' + issue.message)
                .fontSize(12)
                .fontColor(Color.Red)
            }, (issue: ValidationIssue) => issue.code + issue.kind)
          }
          .width('100%')
        }
        if (this.validationError !== '') {
          Text(this.validationError).fontSize(12).fontColor(Color.Red)
        }
        Button('确认要素快照')
          .width('100%')
          .enabled(!this.busy && this.requireModel().canConfirm)
          .onClick(() => {
            this.perform(async () => {
              await this.flow().saveElements();
              this.elementsDirty = false;
              this.elementsSaved = true;
            }, '暂时无法保存核对信息，输入已保留。');
          })
      } else {
        Text('已确认快照：' + this.snapshotId)
          .fontSize(12)
          .fontColor(Color.Green)
        Text('选择审核人').fontSize(14).fontWeight(FontWeight.Medium)
        ForEach(this.reviewers, (reviewer: ReviewerSummary) => {
          Row({ space: 8 }) {
            Radio({ value: reviewer.reviewerId, group: 'd01-reviewers' })
              .checked(this.selectedReviewerId === reviewer.reviewerId)
              .onChange((checked: boolean) => {
                if (checked) {
                  this.requireModel().selectReviewer(reviewer.reviewerId);
                  this.sync();
                }
              })
            Text(reviewer.displayName).fontSize(14)
          }
          .width('100%')
        }, (reviewer: ReviewerSummary) => reviewer.reviewerId)
        Button('提交生成任务')
          .width('100%')
          .enabled(!this.busy && this.canGenerate)
          .onClick(() => {
            this.perform(async () => {
              const model = this.flow();
              await model.validate();
              this.elementsDirty = false;
              await model.confirm();
            }, '请核对下方提示，或稍后重试。');
          })
        Button('提交人工审核')
          .width('100%')
          .enabled(!this.busy && this.canSubmitReview)
          .onClick(() => { this.doSubmitReview(); })
        if (this.needsReviewReadback) {
          Button('刷新文书状态').onClick(() => { this.refreshCurrent(); })
        }
        Text('生成成功后会创建审核任务。')
          .fontSize(12)
          .fontColor(Color.Gray)
      }
    }
  }

  @Builder
  generatingView() {
    Column({ space: 10 }) {
      Text('生成任务').fontSize(15).fontWeight(FontWeight.Medium)
      Text('状态：' + this.generationState).fontSize(14)
      if (this.failureCode !== '') {
        Text('失败码：' + this.failureCode).fontSize(12).fontColor(Color.Red)
      }
      Row({ space: 8 }) {
        Button('刷新状态')
          .enabled(!this.busy && this.requireModel().canRefreshGeneration)
          .onClick(() => {
            this.doRefreshGeneration();
          })
        Button('重试')
          .enabled(!this.busy && this.requireModel().canRetry)
          .onClick(() => {
            this.doRetryGeneration();
          })
      }
      .width('100%')
    }
  }

  @Builder
  doneView() {
    Column({ space: 10 }) {
      Text(this.documentStatus === 'APPROVED' ? '此版本已通过审核' :
        (this.documentStatus === 'REJECTED' ? '此版本已退回' : '等待审核'))
        .fontSize(18)
        .fontWeight(FontWeight.Bold)
      if (this.currentReviewTaskId !== '') {
        Text('审核任务 ' + this.currentReviewTaskId).fontSize(12).fontColor(Color.Gray)
      }
      if (this.api !== null && this.documentStatus === 'PENDING_REVIEW') {
        Button('刷新审核状态').onClick(() => { this.refreshCurrent(); })
      }
      Button('下载 DOCX')
        .width('100%')
        .enabled(this.api !== null && this.documentStatus === 'APPROVED' && this.downloadStage !== 'downloading')
        .onClick(() => {
          this.doDownload();
        })
      if (this.downloadError !== '') {
        Text(this.downloadError).fontSize(12).fontColor(Color.Red)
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
  }

  @Builder
  documentPage() {
    this.header(this.current?.label ?? '文书详情', true)
    if (this.current !== null) {
      Text(versionLabel(this.current.versionNo) + ' · ' + documentState(this.current.status))
        .fontSize(14).fontColor(MUTED)
    }
    this.feedback()
    if (this.busy) Text('正在处理…').fontSize(14).fontColor(MUTED)
    if (this.current !== null && this.current.courtForm === true &&
      (this.current.status === 'DRAFT' || this.current.status === 'CONFIRMED')) {
      D01CourtFormEditor({ api: this.api, documentId: this.current.documentId, versionId: this.current.versionId,
        submitted: () => { this.refreshCurrent(); } })
    } else if (this.step === 'draft') {
      this.draftPage()
    } else if (this.step === 'elements') {
      this.elementsPage()
    } else if (this.step === 'generating') {
      this.progressPage()
    } else {
      this.resultPage()
    }
  }

  build() {
    Column() {
      if (this.sessionState === 'authenticated' && this.page === 'grants') {
        D01DocumentGrantPage({ api: this.api, onClose: () => { this.goBack(); },
          onUnauthorized: () => { this.perform(async () => {}, '请重新登录。'); },
          onBusyChange: (busy: boolean) => { this.grantBusy = busy; } })
      } else {
        Scroll() {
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
          }.width('100%').constraintSize({ maxWidth: 760 }).alignItems(
            this.sessionState === 'authenticated' ? HorizontalAlign.Start : HorizontalAlign.Center)
            .padding({ left: 20, right: 20, top: 22, bottom: 28 })
        }.align(Alignment.Top).width('100%').height('100%')
      }
    }.width('100%').height('100%').backgroundColor(PAPER)
  }
}
