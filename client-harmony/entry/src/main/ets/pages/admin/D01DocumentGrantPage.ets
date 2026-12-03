import { ApiFailure, DocumentApi, isUuid } from '../../common/main/DocumentApi';
import type { DocumentGrantAction, GrantAuditEvent } from '../../common/main/DocumentApi';

interface GrantChoice {
  action: DocumentGrantAction;
  label: string;
}

const GRANT_CHOICES: GrantChoice[] = [
  { action: 'VIEW', label: '查看文书' },
  { action: 'REVIEW', label: '审核文书' },
  { action: 'MANAGE_GRANTS', label: '管理授权' }
];

@Component
export struct D01DocumentGrantPage {
  api: DocumentApi | null = null;
  initialDocumentId: string = '';
  onClose: () => void = () => {};
  @State private ownAccountId: string = '';
  @State private identityLoading: boolean = false;
  @State private identityError: string = '';
  @State private documentId: string = '';
  @State private targetAccountId: string = '';
  @State private actionIndex: number = -1;
  @State private saving: boolean = false;
  @State private result: string = '';
  @State private failure: string = '';
  @State private auditEvents: GrantAuditEvent[] = [];
  @State private auditCursor: string = '';
  @State private auditLoading: boolean = false;
  @State private auditLoaded: boolean = false;
  @State private auditError: string = '';

  aboutToAppear(): void {
    this.documentId = this.initialDocumentId;
    this.loadIdentity();
  }

  private async loadIdentity(): Promise<void> {
    const api = this.api;
    if (api === null || this.identityLoading) return;
    this.identityLoading = true;
    this.identityError = '';
    try {
      this.ownAccountId = await api.currentAccountId();
    } catch (error) {
      this.ownAccountId = '';
      this.identityError = error instanceof ApiFailure && error.status === 401
        ? '会话已失效，请返回后重新登录。' : '账号 UUID 加载失败。';
    } finally {
      this.identityLoading = false;
    }
  }

  private canSubmit(): boolean {
    return !this.saving && !this.auditLoading && this.ownAccountId !== '' && this.actionIndex >= 0 &&
      this.actionIndex < GRANT_CHOICES.length &&
      isUuid(this.documentId.trim()) && isUuid(this.targetAccountId.trim());
  }

  private clearResult(): void {
    this.result = '';
    this.failure = '';
  }

  private clearAudit(): void {
    this.auditEvents = [];
    this.auditCursor = '';
    this.auditLoaded = false;
    this.auditError = '';
  }

  private async loadAudit(cursor: string = ''): Promise<void> {
    const api = this.api;
    const document = this.documentId.trim();
    if (api === null || this.auditLoading || this.saving || !isUuid(document)) return;
    this.clearAudit();
    this.auditLoading = true;
    try {
      const page = await api.listGrantAudit(document, cursor);
      this.auditEvents = page.events;
      this.auditCursor = page.nextCursor ?? '';
      this.auditLoaded = true;
    } catch (error) {
      if (error instanceof ApiFailure && error.status === 401) {
        this.ownAccountId = '';
        this.auditError = '会话已失效，请返回后重新登录。';
      } else if (error instanceof ApiFailure && (error.status === 403 || error.status === 404)) {
        this.auditError = '当前账号无法读取这份文书的授权审计。';
      } else {
        this.auditError = '授权审计读取失败，请重试。';
      }
    } finally {
      this.auditLoading = false;
    }
  }

  private grantState(active: boolean | null): string {
    if (active === null) return '无记录';
    return active ? '生效' : '撤销';
  }

  private async submit(active: boolean): Promise<void> {
    const api = this.api;
    if (api === null || !this.canSubmit()) return;
    const choice = GRANT_CHOICES[this.actionIndex];
    this.clearResult();
    this.saving = true;
    try {
      await api.setDocumentGrant(this.documentId.trim(), this.targetAccountId.trim(), choice.action, active);
      this.clearAudit();
      this.result = choice.label + (active ? '已授予。' : '已撤销。');
    } catch (error) {
      if (error instanceof ApiFailure && error.status === 403) {
        this.failure = '当前账号没有这份文书的授权管理权。';
      } else if (error instanceof ApiFailure && error.status === 404) {
        this.failure = '文书或目标账号不可用，请核对 UUID。';
      } else if (error instanceof ApiFailure && error.status === 401) {
        this.ownAccountId = '';
        this.identityError = '会话已失效，请返回后重新登录。';
      } else {
        this.failure = '无法确认授权结果。核对后可以重试同一操作。';
      }
    } finally {
      this.saving = false;
    }
  }

  build() {
    Scroll() {
      Column({ space: 16 }) {
        Row({ space: 12 }) {
          Text('文书授权').fontSize(22).fontWeight(FontWeight.Bold).layoutWeight(1)
          Button('返回', { type: ButtonType.Normal })
            .enabled(!this.saving)
            .onClick(() => { this.onClose(); })
        }
        .width('100%')

        Column({ space: 8 }) {
          Text('我的应用账号 UUID').fontSize(14).fontWeight(FontWeight.Medium)
          if (this.ownAccountId !== '') {
            Text(this.ownAccountId)
              .fontSize(14).fontColor('#226254').copyOption(CopyOptions.LocalDevice)
          } else if (this.identityLoading) {
            Text('正在读取账号 UUID…').fontSize(13).fontColor('#365653')
          } else if (this.identityError !== '') {
            Text(this.identityError).fontSize(13).fontColor(Color.Red)
            Button('重试读取', { type: ButtonType.Normal }).onClick(() => { this.loadIdentity(); })
          }
        }
        .width('100%').alignItems(HorizontalAlign.Start)
        .padding(16).backgroundColor(Color.White).borderRadius(8)

        Column({ space: 10 }) {
          Text('文书 UUID').fontSize(14).fontWeight(FontWeight.Medium)
          TextInput({ placeholder: '填写要管理的文书 UUID', text: this.documentId })
            .enabled(!this.saving && !this.auditLoading)
            .onChange((value: string) => { this.documentId = value; this.clearResult(); this.clearAudit(); })
          Text('目标账号 UUID').fontSize(14).fontWeight(FontWeight.Medium)
          TextInput({ placeholder: '填写受授人的应用账号 UUID', text: this.targetAccountId })
            .enabled(!this.saving)
            .onChange((value: string) => { this.targetAccountId = value; this.clearResult(); })
          Text('权限').fontSize(14).fontWeight(FontWeight.Medium)
          Select(GRANT_CHOICES.map((choice: GrantChoice): SelectOption => ({ value: choice.label })))
            .selected(this.actionIndex)
            .value(this.actionIndex < 0 ? '选择一项权限' : GRANT_CHOICES[this.actionIndex].label)
            .enabled(!this.saving)
            .onSelect((index: number) => { this.actionIndex = index; this.clearResult(); })
          Row({ space: 8 }) {
            Button('授予').layoutWeight(1).backgroundColor('#226254')
              .enabled(this.canSubmit()).onClick(() => { this.submit(true); })
            Button('撤销').layoutWeight(1)
              .enabled(this.canSubmit()).onClick(() => { this.submit(false); })
          }
          .width('100%')
          if (this.saving) {
            Text('正在提交…').fontSize(13).fontColor('#365653')
          } else if (this.result !== '') {
            Text(this.result).fontSize(13).fontColor('#226254')
          } else if (this.failure !== '') {
            Text(this.failure).fontSize(13).fontColor(Color.Red)
          }
        }
        .width('100%').alignItems(HorizontalAlign.Start)
        .padding(16).backgroundColor(Color.White).borderRadius(8)

        Column({ space: 10 }) {
          Text('授权审计').fontSize(16).fontWeight(FontWeight.Medium)
          Button('查询授权审计', { type: ButtonType.Normal })
            .enabled(isUuid(this.documentId.trim()) && !this.auditLoading && !this.saving)
            .onClick(() => { this.loadAudit(); })
          if (this.auditLoading) {
            Text('正在查询…').fontSize(13)
          } else if (this.auditError !== '') {
            Text(this.auditError).fontSize(13).fontColor(Color.Red)
          } else if (this.auditLoaded && this.auditEvents.length === 0) {
            Text('暂无授权变更记录。').fontSize(13)
          }
          ForEach(this.auditEvents, (event: GrantAuditEvent) => {
            Column({ space: 4 }) {
              Text(event.grantAction + '  ' + this.grantState(event.previousActive) +
                ' → ' + this.grantState(event.newActive)).fontSize(14).fontWeight(FontWeight.Medium)
              Text('时间 ' + event.occurredAt).fontSize(12)
              Text('操作者 ' + event.actorId).fontSize(12)
              Text('目标账号 ' + event.accountId).fontSize(12)
              Text('审计 ID ' + event.eventId).fontSize(12).copyOption(CopyOptions.LocalDevice)
            }.width('100%').alignItems(HorizontalAlign.Start)
          }, (event: GrantAuditEvent): string => event.eventId)
          if (this.auditCursor !== '') {
            Button('下一页', { type: ButtonType.Normal })
              .enabled(!this.auditLoading && !this.saving)
              .onClick(() => { this.loadAudit(this.auditCursor); })
          }
        }
        .width('100%').alignItems(HorizontalAlign.Start)
        .padding(16).backgroundColor(Color.White).borderRadius(8)
      }
      .width('100%').alignItems(HorizontalAlign.Start).padding({ bottom: 16 })
    }
    .width('100%').height('100%')
  }
}
