import { ApiFailure, DocumentApi } from '../../common/main/DocumentApi';
import type { DocumentGrantAction, DocumentMetadata, GrantAuditEvent } from '../../common/main/DocumentApi';
import { displayTime, documentName, errorLabel, grantLabel } from '../../common/main/D01Display';

const GRANT_ACTIONS: DocumentGrantAction[] = ['VIEW', 'EDIT', 'GENERATE', 'REVIEW', 'EXPORT', 'MANAGE_GRANTS'];
const GREEN = '#214F40';
const INK = '#192D25';
const MUTED = '#40554E';

@Component
export struct D01DocumentGrantPage {
  api: DocumentApi | null = null;
  onClose: () => void = () => {};
  onUnauthorized: () => void = () => {};
  onBusyChange: (busy: boolean) => void = () => {};
  onDeleted: (documentId: string) => void = () => {};
  @State private documents: DocumentMetadata[] = [];
  @State private documentCursor: string = '';
  @State private documentQuery: string = '';
  @State private selected: DocumentMetadata | null = null;
  @State private loginName: string = '';
  @State private actionIndex: number = -1;
  @State private busy: boolean = false;
  @State private loaded: boolean = false;
  @State private confirming: boolean = false;
  @State private grantActive: boolean = true;
  @State private feedback: string = '';
  @State private failure: string = '';
  @State private canReadAudit: boolean = false;
  @State private events: GrantAuditEvent[] = [];
  @State private auditCursor: string = '';
  @State private auditLoaded: boolean = false;

  aboutToAppear(): void {
    this.loadDocuments('');
  }

  private setBusy(busy: boolean): void {
    this.busy = busy;
    this.onBusyChange(busy);
  }

  private async loadDocuments(cursor: string): Promise<void> {
    const api = this.api;
    if (api === null || this.busy) return;
    this.setBusy(true);
    this.failure = '';
    try {
      const page = await api.listManagedDocuments(cursor);
      const next = page.nextCursor ?? '';
      if (next !== '' && next === cursor) throw new Error('无法继续加载文书');
      const documents = cursor === '' ? [] : this.documents.slice();
      for (const row of page.documents) {
        if (!documents.some((record: DocumentMetadata) => record.documentId === row.documentId)) documents.push(row);
      }
      this.documents = documents;
      this.documentCursor = next;
      this.canReadAudit = page.canReadAudit;
      this.loaded = true;
    } catch (error) {
      this.handleFailure(error, '暂时无法读取文书，请刷新后重试。');
    } finally {
      this.setBusy(false);
    }
  }

  private shownDocuments(): DocumentMetadata[] {
    const query = this.documentQuery.trim().toLowerCase();
    return this.documents.filter((row: DocumentMetadata): boolean =>
      documentName(row.title, row.createdAt).toLowerCase().includes(query) || displayTime(row.createdAt).includes(query));
  }

  private selectDocument(row: DocumentMetadata | null): void {
    if (this.busy) return;
    this.selected = row;
    this.loginName = '';
    this.actionIndex = -1;
    this.confirming = false;
    this.feedback = '';
    this.failure = '';
    this.clearAudit();
    if (row === null) this.loadDocuments('');
  }

  private clearAudit(): void {
    this.events = [];
    this.auditCursor = '';
    this.auditLoaded = false;
  }

  private async loadAudit(cursor: string): Promise<void> {
    const api = this.api;
    const doc = this.selected;
    if (api === null || doc === null || this.busy) return;
    this.setBusy(true);
    this.failure = '';
    try {
      const page = await api.listGrantAudit(doc.documentId, cursor);
      const next = page.nextCursor ?? '';
      if (next !== '' && next === cursor) throw new Error('无法继续加载授权记录');
      this.events = cursor === '' ? page.events : this.events.concat(page.events);
      this.auditCursor = next;
      this.auditLoaded = true;
    } catch (error) {
      this.clearAudit();
      this.handleFailure(error, '暂时无法读取授权记录，请重试。');
    } finally {
      this.setBusy(false);
    }
  }

  private canSubmit(): boolean {
    return !this.busy && this.selected !== null && this.loginName.trim() !== '' && this.actionIndex >= 0;
  }

  private confirm(active: boolean): void {
    if (!this.canSubmit()) return;
    this.grantActive = active;
    this.confirming = true;
    this.feedback = '';
    this.failure = '';
  }

  private async submit(): Promise<void> {
    const api = this.api;
    const doc = this.selected;
    if (api === null || doc === null || !this.canSubmit() || !this.confirming) return;
    const action = GRANT_ACTIONS[this.actionIndex];
    this.setBusy(true);
    this.failure = '';
    this.feedback = '';
    try {
      const changed = await api.setDocumentGrantByLogin(doc.documentId, this.loginName, action, this.grantActive);
      this.clearAudit();
      this.feedback = this.grantActive ? (changed ? '权限已授予。' : '该权限已经生效。') :
        (changed ? '权限已撤销。' : '该权限已经撤销。');
      this.confirming = false;
    } catch (error) {
      const unavailable = error instanceof ApiFailure && error.status === 404;
      this.handleFailure(error, '暂时无法确认授权结果，可以重试同一操作。');
      if (unavailable) {
        this.failure = '文书或账号已不可用，请核对后重试。';
        this.confirming = false;
      }
    } finally {
      this.setBusy(false);
    }
  }

  private confirmDeletion(doc: DocumentMetadata): void {
    if (this.busy || doc.canDelete !== true) return;
    this.getUIContext().showAlertDialog({
      title: '永久删除文书？',
      message: '将删除「' + documentName(doc.title, doc.createdAt) +
        '」及全部版本、审核、导出和审计记录。删除后无法恢复。',
      primaryButton: { value: '取消', action: () => {} },
      secondaryButton: { value: '永久删除', fontColor: '#A52E29', action: () => { this.deleteDocument(doc); } }
    });
  }

  private async deleteDocument(doc: DocumentMetadata): Promise<void> {
    const api = this.api;
    if (api === null || this.busy) return;
    this.setBusy(true);
    this.failure = '';
    this.feedback = '';
    try {
      await api.deleteDocument(doc.documentId);
      this.selected = null;
      this.documents = this.documents.filter((item: DocumentMetadata) => item.documentId !== doc.documentId);
      this.confirming = false;
      this.loginName = '';
      this.actionIndex = -1;
      this.clearAudit();
      this.feedback = '文书已永久删除。';
      this.onDeleted(doc.documentId);
    } catch (error) {
      this.handleFailure(error, '暂时无法确认删除结果，请刷新列表后核对。');
      return;
    } finally {
      this.setBusy(false);
    }
    await this.loadDocuments('');
  }

  private handleFailure(error: Object, fallback: string): void {
    if (error instanceof ApiFailure) {
      if (error.status === 401) this.onUnauthorized();
      if (error.status === 403 || error.status === 404) this.clearAudit();
      this.failure = errorLabel(error.status, error.code, fallback);
    } else {
      this.failure = fallback;
    }
  }

  private grantState(active: boolean | null): string {
    if (active === null) return '无记录';
    return active ? '生效' : '已撤销';
  }

  @Builder
  documentList() {
    Text('选择要授权的文书').fontSize(19).fontWeight(FontWeight.Medium).fontColor(INK)
    Row({ space: 8 }) {
      TextInput({ placeholder: '查找文书名称或创建时间', text: this.documentQuery })
        .height(46).layoutWeight(1).onChange((value: string) => { this.documentQuery = value; })
      Button('刷新', { type: ButtonType.Normal }).height(44).fontColor(GREEN).backgroundColor(Color.Transparent)
        .enabled(!this.busy).onClick(() => { this.loadDocuments(''); })
    }.width('100%')
    if (this.loaded && this.documents.length === 0 && this.failure === '') {
      Text('暂无可管理的文书。').fontSize(15).fontColor(MUTED)
    } else if (this.shownDocuments().length === 0 && this.documentQuery !== '') {
      Text(this.documentCursor === '' ? '没有找到符合条件的文书。' : '已加载的文书中没有匹配项，可以继续加载。')
        .fontSize(15).fontColor(MUTED)
    }
    ForEach(this.shownDocuments(), (row: DocumentMetadata) => {
      Button({ type: ButtonType.Normal }) {
        Column({ space: 6 }) {
          Text(documentName(row.title, row.createdAt)).fontSize(16).fontColor(INK)
          if (row.title && displayTime(row.createdAt) !== '') {
            Text(displayTime(row.createdAt)).fontSize(13).fontColor(MUTED)
          }
        }.padding(14).width('100%').alignItems(HorizontalAlign.Start)
      }.width('100%').constraintSize({ minHeight: 56 }).borderRadius(12).backgroundColor(Color.White)
        .enabled(!this.busy).onClick(() => { this.selectDocument(row); })
    }, (row: DocumentMetadata): string => row.documentId)
    if (this.documentCursor !== '') {
      Button('加载更多文书').height(44).enabled(!this.busy).onClick(() => { this.loadDocuments(this.documentCursor); })
    }
  }

  @Builder
  grantForm() {
    if (this.selected !== null) {
      Text(documentName(this.selected.title, this.selected.createdAt))
        .fontSize(20).fontWeight(FontWeight.Medium).fontColor(INK)
      if (this.selected.title && displayTime(this.selected.createdAt) !== '') {
        Text(displayTime(this.selected.createdAt)).fontSize(14).fontColor(MUTED)
      }
      Button('更换文书', { type: ButtonType.Normal }).height(44).backgroundColor('#E4EBE4').fontColor(GREEN)
        .enabled(!this.busy).onClick(() => { this.selectDocument(null); })
    }
    if (this.confirming) {
      Column({ space: 12 }) {
        Text(this.grantActive ? '确认授予权限' : '确认撤销权限').fontSize(19).fontWeight(FontWeight.Medium)
        Text('登录账号：' + this.loginName).fontSize(16).fontColor(INK)
        Text('权限：' + grantLabel(GRANT_ACTIONS[this.actionIndex])).fontSize(16).fontColor(INK)
        Row({ space: 10 }) {
          Button('取消').layoutWeight(1).height(46).backgroundColor('#E4EBE4').fontColor(GREEN)
            .enabled(!this.busy).onClick(() => { this.confirming = false; this.failure = ''; })
          Button(this.grantActive ? '确认授予' : '确认撤销').height(46).layoutWeight(1).backgroundColor(GREEN)
            .enabled(this.canSubmit()).onClick(() => { this.submit(); })
        }.width('100%')
      }.width('100%').alignItems(HorizontalAlign.Start).padding(16).backgroundColor(Color.White).borderRadius(12)
    } else {
      Text('对方的登录账号').fontSize(15).fontColor(INK)
      TextInput({ placeholder: '填写对方平时登录时使用的账号', text: this.loginName })
        .height(50).enabled(!this.busy).onChange((value: string) => {
          this.loginName = value;
          this.feedback = '';
          this.failure = '';
        })
      Text('文书权限').fontSize(15).fontColor(INK)
      Select(GRANT_ACTIONS.map((action: DocumentGrantAction): SelectOption => ({ value: grantLabel(action) })))
        .selected(this.actionIndex).value(this.actionIndex < 0 ? '请选择权限' : grantLabel(GRANT_ACTIONS[this.actionIndex]))
        .width('100%').enabled(!this.busy)
        .onSelect((index: number) => { this.actionIndex = index; this.feedback = ''; this.failure = ''; })
      Row({ space: 10 }) {
        Button('授予权限').height(48).layoutWeight(1).backgroundColor(GREEN)
          .enabled(this.canSubmit()).onClick(() => { this.confirm(true); })
        Button('撤销权限').height(48).layoutWeight(1).backgroundColor('#E4EBE4').fontColor(GREEN)
          .enabled(this.canSubmit()).onClick(() => { this.confirm(false); })
      }.width('100%')
    }
  }

  @Builder
  grantHistory() {
    Text('授权记录').fontSize(19).fontWeight(FontWeight.Medium).fontColor(INK).margin({ top: 14 })
    Button(this.auditLoaded ? '刷新记录' : '查看记录', { type: ButtonType.Normal }).height(44)
      .backgroundColor('#E4EBE4').fontColor(GREEN).enabled(!this.busy).onClick(() => { this.loadAudit(''); })
    if (this.auditLoaded && this.events.length === 0) {
      Text('暂无授权变更记录。').fontSize(15).fontColor(MUTED)
    }
    ForEach(this.events, (event: GrantAuditEvent) => {
      Column({ space: 6 }) {
        Text(grantLabel(event.grantAction) + ' · ' + this.grantState(event.previousActive) + ' → ' +
          this.grantState(event.newActive)).fontSize(15).fontColor(INK)
        Text('操作时间：' + displayTime(event.occurredAt)).fontSize(13).fontColor(MUTED)
        Text('操作账号：' + (event.actorLoginName ?? '未知账号')).fontSize(13).fontColor(MUTED)
        Text('接收账号：' + (event.accountLoginName ?? '未知账号')).fontSize(13).fontColor(MUTED)
      }.padding(14).width('100%').alignItems(HorizontalAlign.Start)
        .backgroundColor(Color.White).borderRadius(12)
    }, (event: GrantAuditEvent): string => event.eventId)
    if (this.auditCursor !== '') {
      Button('加载更多记录').height(44).enabled(!this.busy).onClick(() => { this.loadAudit(this.auditCursor); })
    }
  }

  build() {
    Scroll() {
      Column({ space: 14 }) {
        Row({ space: 10 }) {
          Text('文书授权').fontSize(27).fontWeight(FontWeight.Bold).fontColor(INK).layoutWeight(1)
          Button('返回', { type: ButtonType.Normal }).height(44).fontColor(GREEN).backgroundColor(Color.Transparent)
            .enabled(!this.busy).onClick(() => { this.onClose(); })
        }.width('100%')
        if (this.failure !== '') Text(this.failure).fontSize(15).fontColor('#A52E29')
        if (this.feedback !== '') Text(this.feedback).fontSize(15).fontColor(GREEN)
        if (this.busy) Text('正在处理…').fontSize(14).fontColor(MUTED)
        if (this.selected === null) {
          this.documentList()
        } else {
          this.grantForm()
          if (this.selected.canDelete === true && !this.confirming) {
            Button('永久删除文书', { type: ButtonType.Normal }).height(44).fontColor('#A52E29')
              .backgroundColor(Color.Transparent).enabled(!this.busy)
              .onClick(() => {
                const doc = this.selected;
                if (doc !== null) this.confirmDeletion(doc);
              })
          }
          if (this.canReadAudit && !this.confirming) this.grantHistory()
        }
      }.width('100%').constraintSize({ maxWidth: 760 }).alignItems(HorizontalAlign.Start).padding(22)
    }.align(Alignment.Top).width('100%').height('100%')
  }
}
