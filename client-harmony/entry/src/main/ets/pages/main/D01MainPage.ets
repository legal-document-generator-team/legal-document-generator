import { D01FlowModel } from '../../common/main/D01FlowModel';
import { D01DocumentGrantPage } from '../admin/D01DocumentGrantPage';
import type { DocumentSummary, FormField, ReviewerSummary } from '../../common/main/D01FlowContracts';
import type { ReviewedElement } from '../../common/main/ElementReviewModel';
import type { ValidationIssue } from '../../common/main/DraftValidationGate';
import type { SessionContext } from '../../common/main/SessionRestorer';
import { ApiClient, MemorySession } from '../../common/network/ApiClient';
import { HarmonyHttpTransport } from '../../common/network/HarmonyHttpTransport';
import { DocumentApi } from '../../common/main/DocumentApi';
import type { ReviewTask } from '../../common/main/DocumentApi';
import { util } from '@kit.ArkTS';
import { HarmonyAssetSessionStorage } from '../../common/storage/HarmonyAssetSessionStorage';
import {
  D01ApiAuthGateway,
  D01ApiConfirmationGateway,
  D01ApiDocumentGateway,
  D01ApiDraftGateway,
  D01ApiExportGateway,
  D01ApiGenerationGateway,
  D01ApiValidationGateway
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
  @State private sessionState: string = 'unknown';
  @State private documents: DocumentSummary[] = [];
  @State private currentLabel: string = '';
  @State private draftText: string = '';
  @State private draftState: string = 'saved';
  @State private draftError: string = '';
  @State private elements: ReviewedElement[] = [];
  @State private formFields: FormField[] = [];
  @State private pendingCodes: string[] = [];
  @State private validationState: string = 'unchecked';
  @State private issues: ValidationIssue[] = [];
  @State private validationError: string = '';
  @State private snapshotId: string = '';
  @State private reviewers: ReviewerSummary[] = [];
  @State private selectedReviewerId: string = '';
  @State private canGenerate: boolean = false;
  @State private canSubmitReview: boolean = false;
  @State private generationState: string = 'idle';
  @State private failureCode: string = '';
  @State private statusText: string = '';
  @State private tone: string = 'normal';
  @State private errorText: string = '';
  @State private configError: string = '';
  @State private downloadStage: string = 'idle';
  @State private downloadFilename: string = '';
  @State private downloadBytes: number = 0;
  @State private downloadError: string = '';
  @State private downloadRequestId: string = '';
  private api: DocumentApi | null = null;
  @State private busy: boolean = false;
  @State private loginName: string = '';
  @State private loginPassword: string = '';
  @State private reviewOpen: boolean = false;
  @State private grantPageOpen: boolean = false;
  private grantDocumentId: string = '';
  @State private reviewTasks: ReviewTask[] = [];
  @State private selectedReview: ReviewTask | null = null;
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

  private async restoreSession(): Promise<void> {
    await this.perform(async () => {
      await this.requireModel().restore();
    });
  }

  private async perform(action: () => Promise<void>): Promise<void> {
    if (this.busy) {
      return;
    }
    this.busy = true;
    this.errorText = '';
    try {
      await action();
    } catch (error) {
      this.errorText = error instanceof Error ? error.message : '操作失败';
    } finally {
      this.busy = false;
      this.sync();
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
    return Color.Green;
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

  private async doRefreshDocuments(): Promise<void> {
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
    });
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

  private async openReviews(): Promise<void> {
    await this.perform(async () => {
      const api = this.api;
      if (api === null) return;
      this.reviewOpen = true;
      this.selectedReview = null;
      this.reviewTasks = [];
      const tasks: ReviewTask[] = [];
      let cursor = '';
      do {
        const page = await api.listReviewTasks(cursor);
        for (const task of page.tasks) tasks.push(task);
        const next = page.nextCursor ?? '';
        if (next !== '' && next === cursor) throw new Error('审核待办返回了重复游标');
        cursor = next;
      } while (cursor !== '');
      this.reviewTasks = tasks;
    });
  }

  private async openReview(task: ReviewTask): Promise<void> {
    await this.perform(async () => {
      const api = this.api;
      if (api === null) return;
      const version = await api.readVersion(task.documentId, task.versionId);
      if (version.status !== 'PENDING_REVIEW' || version.body === null || version.body.trim() === '') {
        throw new Error('待审正文不可用，请刷新待办');
      }
      this.reviewBody = version.body;
      this.reviewRevision = version.revision;
      this.reviewOpinion = '';
      this.selectedReview = task;
    });
  }

  private async decideReview(decision: string): Promise<void> {
    let recorded = false;
    await this.perform(async () => {
      const api = this.api;
      const task = this.selectedReview;
      if (api === null || task === null) return;
      await api.decideReview(task.reviewTaskId, this.reviewRevision, decision, this.reviewOpinion.trim());
      this.selectedReview = null;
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
    this.downloadStage = 'idle';
    this.downloadError = '';
    this.downloadFilename = '';
    this.downloadBytes = 0;
    this.downloadRequestId = '';
  }

  private doBack(): void {
    this.resetDownload();
    this.requireModel().backToDocuments();
    this.sync();
  }

  private openDocumentGrants(documentId: string = ''): void {
    this.grantDocumentId = documentId;
    this.grantPageOpen = true;
  }

  build() {
    Column() {
      if (this.configError !== '') {
        this.configErrorView()
      } else if (this.sessionState !== 'authenticated') {
        this.loginView()
      } else if (this.grantPageOpen) {
        D01DocumentGrantPage({
          api: this.api, initialDocumentId: this.grantDocumentId,
          onClose: () => { this.grantPageOpen = false; }
        })
      } else if (this.reviewOpen) {
        this.reviewerView()
      } else if (this.step === 'documents') {
        this.documentsView()
      } else {
        this.documentView()
      }
    }
    .width('100%')
    .height('100%')
    .padding(16)
    .backgroundColor('#F4F5F7')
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
    .width('100%')
    .padding({ top: 48 })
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
  documentsView() {
    Column({ space: 12 }) {
      Row({ space: 8 }) {
        Text('我的文书')
          .fontSize(20)
          .fontWeight(FontWeight.Bold)
          .layoutWeight(1)
        Button('刷新').enabled(!this.busy).onClick(() => {
          this.doRefreshDocuments();
        })
        Button('退出').enabled(!this.busy).onClick(() => {
          this.doLogout();
        })
      }
      .width('100%')

      if (this.api !== null) {
        Row({ space: 8 }) {
          Button('审核待办').layoutWeight(1).backgroundColor('#226254').enabled(!this.busy)
            .onClick(() => { this.openReviews(); })
          Button('文书授权').layoutWeight(1).enabled(!this.busy)
            .onClick(() => { this.openDocumentGrants(); })
        }
        .width('100%')
      }

      Button('新建 D01 文书')
        .width('100%')
        .enabled(!this.busy)
        .onClick(() => {
          this.doCreateDocument();
        })

      if (this.errorText !== '') {
        Text(this.errorText).fontSize(13).fontColor(Color.Red)
      }

      List({ space: 8 }) {
        ForEach(this.documents, (document: DocumentSummary) => {
          ListItem() {
            Column({ space: 4 }) {
              Text(document.label)
                .fontSize(16)
                .fontWeight(FontWeight.Medium)
              Text('版本 ' + document.versionNo.toString() + ' · ' + document.status)
                .fontSize(12)
                .fontColor(Color.Gray)
            }
            .alignItems(HorizontalAlign.Start)
            .padding(12)
            .width('100%')
            .backgroundColor(Color.White)
            .borderRadius(8)
          }
          .onClick(() => {
            this.doOpenDocument(document.documentId, document.versionId);
          })
        }, (document: DocumentSummary) => document.documentId)
      }
      .width('100%')
      .layoutWeight(1)
    }
    .width('100%')
    .height('100%')
  }

  @Builder
  reviewerView() {
    Column({ space: 12 }) {
      Row({ space: 8 }) {
        Text(this.selectedReview === null ? '我的审核待办' : '核对待审正文')
          .fontSize(20).fontWeight(FontWeight.Bold).layoutWeight(1)
        Button('返回').enabled(!this.busy).onClick(() => {
          if (this.selectedReview !== null) {
            this.selectedReview = null;
            this.reviewBody = '';
            this.reviewOpinion = '';
          } else {
            this.closeReviews();
          }
        })
        Button('刷新').enabled(!this.busy).onClick(() => { this.openReviews(); })
      }
      .width('100%')
      if (this.errorText !== '') {
        Text(this.errorText).fontSize(13).fontColor(Color.Red)
      }
      if (this.selectedReview === null) {
        if (this.reviewTasks.length === 0 && !this.busy) {
          Text('暂无分配给你的待审文书').fontColor('#365653').fontSize(14)
        }
        List({ space: 8 }) {
          ForEach(this.reviewTasks, (task: ReviewTask) => {
            ListItem() {
              Button('D01 · ' + task.documentId.slice(0, 8) + ' · 版本 ' + task.versionNo.toString())
                .width('100%').backgroundColor('#226254').enabled(!this.busy)
                .onClick(() => { this.openReview(task); })
            }
          }, (task: ReviewTask) => task.reviewTaskId)
        }
        .width('100%').layoutWeight(1)
      } else {
        Scroll() {
          Text(this.reviewBody).width('100%').fontSize(15).lineHeight(24).padding(16).backgroundColor(Color.White)
        }
        .width('100%').layoutWeight(1)
        TextArea({ placeholder: '审核意见（退回时必填）', text: this.reviewOpinion })
          .height(80).onChange((value: string) => { this.reviewOpinion = value; })
        Row({ space: 12 }) {
          Button('通过此版本').backgroundColor('#226254').enabled(!this.busy)
            .onClick(() => { this.decideReview('APPROVED'); })
          Button('退回修改').enabled(!this.busy && this.reviewOpinion.trim() !== '')
            .onClick(() => { this.decideReview('REJECTED'); })
        }
        .width('100%')
      }
    }
    .width('100%').height('100%')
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

      if (this.errorText !== '') {
        Text(this.errorText).fontSize(13).fontColor(Color.Red)
      }

      Scroll() {
        Column({ space: 10 }) {
          if (this.step === 'draft') {
            this.draftView()
          }
          if (this.step === 'elements') {
            this.elementsView()
          }
          if (this.step === 'generating') {
            this.generatingView()
          }
          if (this.step === 'done') {
            this.doneView()
          }
        }
        .width('100%')
        .padding({ bottom: 32 })
      }
      .width('100%')
      .layoutWeight(1)
    }
    .width('100%')
    .height('100%')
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
          this.doExtract();
        })
      Button('手工录入要素')
        .width('100%')
        .enabled(!this.busy)
        .onClick(() => { this.doOpenManualForm(); })
      Text('模型提取结果需要人工核对。')
        .fontSize(12)
        .fontColor(Color.Gray)
    }
    .width('100%')
  }

  @Builder
  elementsView() {
    Column({ space: 10 }) {
      Text('候选要素核对').fontSize(15).fontWeight(FontWeight.Medium)
      if (this.pendingCodes.length > 0) {
        Text('待补充：' + this.pendingCodes.join('、'))
          .fontSize(12)
          .fontColor(Color.Orange)
      }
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
            this.doConfirm();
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
            this.doGenerate();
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
    .width('100%')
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
    .width('100%')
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
      if (this.downloadFilename !== '') {
        Text('文件：' + this.downloadFilename + '（' + this.downloadBytes.toString()
          + ' 字节，阶段：' + this.downloadStage + '）')
          .fontSize(12)
          .fontColor(Color.Gray)
      }
      if (this.downloadRequestId !== '') {
        Text('下载请求 ' + this.downloadRequestId).fontSize(12).fontColor(Color.Gray)
      }
      Button('返回文书列表')
        .width('100%')
        .onClick(() => {
          this.doBack();
        })
    }
    .width('100%')
  }
}
