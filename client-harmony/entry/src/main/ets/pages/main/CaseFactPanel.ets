import { factInputHint, isContract } from '../../common/main/D01Display';
import {
  excerptPieces, excerptWindows, factTab, reviewDisplayValue, selectFactRow
} from '../../common/main/CaseFactReview';
import type { FactExcerpt, FactReviewRow, FactTab } from '../../common/main/CaseFactReview';

const TEXT = '#192D25';
const MUTED = '#40554E';
const GREEN = '#214F40';
const SURFACE = '#FFFFFF';
const SOFT = '#E9EEE9';

class FactReviewData implements IDataSource {
  private items: FactReviewRow[] = [];
  private listeners: DataChangeListener[] = [];

  totalCount(): number { return this.items.length; }
  getData(index: number): FactReviewRow { return this.items[index]; }
  registerDataChangeListener(listener: DataChangeListener): void { this.listeners.push(listener); }
  unregisterDataChangeListener(listener: DataChangeListener): void {
    this.listeners = this.listeners.filter((item: DataChangeListener): boolean => item !== listener);
  }
  replace(items: FactReviewRow[]): void {
    this.items = items;
    this.listeners.forEach((listener: DataChangeListener): void => listener.onDataReloaded());
  }
}

@Component
export struct CaseFactInput {
  @Prop documentType: string = 'D01';
  @Prop text: string = '';
  @Prop saveState: string = '';
  @Prop progress: string = '';
  @Prop busy: boolean = false;
  @Prop canEdit: boolean = false;
  @Prop canExtract: boolean = false;
  @Prop hasTask: boolean = false;
  onEdit: (text: string) => void = () => {};
  onSave: () => void = () => {};
  onExtract: () => void = () => {};
  onManual: () => void = () => {};

  build() {
    Column({ space: 12 }) {
      Text(isContract(this.documentType) ? '填写合同信息' : this.documentType === 'D01' ? '输入案情' : '填写文书信息').fontSize(23).fontWeight(FontWeight.Medium).fontColor(TEXT)
      Text(factInputHint(this.documentType)).fontSize(15).fontColor(MUTED)
      TextArea({ placeholder: isContract(this.documentType) ? '请填写已确认的合同约定' :
        this.documentType === 'D01' ? '请输入案情' : '请输入相关信息', text: this.text }).height(216).width('100%')
        .backgroundColor(SURFACE).enabled(this.canEdit && !this.busy)
        .accessibilityText(this.documentType === 'D01' ? '案情原文' : '录入原文').onChange((value: string) => this.onEdit(value))
      Row({ space: 8 }) {
        Text(this.saveState).fontSize(14).fontColor(MUTED).layoutWeight(1)
        if (this.canEdit) {
          Button('保存草稿', { type: ButtonType.Normal }).height(48)
            .backgroundColor(SOFT).fontColor(GREEN).enabled(!this.busy).onClick(() => this.onSave())
        }
      }.width('100%')
      if (this.progress !== '') {
        Text(this.progress).fontSize(15).lineHeight(22).fontColor(GREEN).width('100%')
          .padding(12).backgroundColor(SOFT).borderRadius(8)
      }
      if (this.canExtract) {
        Button(this.hasTask ? '查看提取结果' : '保存并提取').width('100%').height(48)
          .backgroundColor(GREEN).enabled(!this.busy && this.text.trim() !== '').onClick(() => this.onExtract())
      }
      if (this.canEdit) {
        Button(isContract(this.documentType) ? '按条款填写' : '直接填写', { type: ButtonType.Normal }).width('100%').height(48)
          .backgroundColor(SOFT).fontColor(GREEN).enabled(!this.busy).onClick(() => this.onManual())
      }
    }.width('100%').alignItems(HorizontalAlign.Start)
  }
}

@Component
export struct CaseFactReviewPanel {
  @Prop documentType: string = 'D01';
  @Prop @Watch('refresh') rows: FactReviewRow[] = [];
  @Prop source: string = '';
  @Prop progress: string = '';
  @Prop busy: boolean = false;
  @Prop canEdit: boolean = false;
  @Prop canRetry: boolean = false;
  onApply: (ids: string[]) => void = () => {};
  onFill: (path: string) => void = () => {};
  onBack: () => void = () => {};
  onManual: () => void = () => {};
  onRetry: () => void = () => {};
  @State private tab: FactTab = 'ready';
  @State private selected: string[] = [];
  @State private focused: string = '';
  @State private wide: boolean = false;
  private data: FactReviewData = new FactReviewData();

  aboutToAppear(): void { this.refresh(); }

  private refresh(): void {
    this.selected = this.selected.filter((id: string): boolean => this.rows.some((row: FactReviewRow): boolean =>
      row.id === id && row.action !== 'view' && row.action !== 'fill'));
    this.data.replace(this.rows.filter((row: FactReviewRow): boolean => factTab(row) === this.tab));
  }

  private pick(row: FactReviewRow, checked: boolean): void {
    this.selected = selectFactRow(this.rows, this.selected, row, checked);
  }

  private selectReady(): void {
    const ready = this.rows.filter((row: FactReviewRow): boolean => row.action === 'apply').map(row => row.id);
    this.selected = Array.from(new Set<string>(this.selected.concat(ready)));
  }

  private activeRow(): FactReviewRow | undefined {
    return this.rows.find((row: FactReviewRow): boolean => row.id === this.focused);
  }

  private reviewHeight(): number {
    const count = this.rows.filter((row: FactReviewRow): boolean => factTab(row) === this.tab).length;
    if (count <= 1 && (this.wide || this.focused === '')) return 224;
    return count === 2 && this.focused === '' ? 304 : 360;
  }

  @Builder
  tabButton(tab: FactTab, label: string) {
    Button(label + ' ' + this.rows.filter((row: FactReviewRow): boolean => factTab(row) === tab).length.toString(),
      { type: ButtonType.Normal }).height(48).layoutWeight(1)
      .backgroundColor(this.tab === tab ? GREEN : SOFT).fontColor(this.tab === tab ? '#FFFFFF' : TEXT)
      .onClick(() => { this.tab = tab; this.focused = ''; this.refresh(); })
  }

  @Builder
  excerpts(row: FactReviewRow) {
    Column({ space: 8 }) {
      Text('原文依据').fontWeight(FontWeight.Medium).fontColor(TEXT)
      ForEach(excerptWindows(this.source, row.evidence), (excerpt: FactExcerpt) => {
        Text() {
          ForEach(excerptPieces(this.source, excerpt), (piece: string, index: number) => {
            if (index % 2 === 1) {
              Span(piece).fontWeight(FontWeight.Bold).fontColor(GREEN)
                .decoration({ type: TextDecorationType.Underline, color: GREEN })
            } else {
              Span(piece)
            }
          }, (_piece: string, index: number): string => index.toString())
        }.fontSize(15).lineHeight(24).width('100%').copyOption(CopyOptions.LocalDevice)
      }, (excerpt: FactExcerpt): string => excerpt.start.toString() + ':' + excerpt.end.toString())
    }.alignItems(HorizontalAlign.Start).width('100%').padding(12).backgroundColor(SOFT).borderRadius(8)
  }

  @Builder
  item(row: FactReviewRow) {
    Column({ space: 8 }) {
      Row({ space: 8 }) {
        if (row.action !== 'fill' && row.action !== 'view') {
          Checkbox({ name: row.id }).select(this.selected.includes(row.id)).width(48).height(48)
            .enabled(this.canEdit && !this.busy).accessibilityText('采用 ' + row.label + ' ' + reviewDisplayValue(row.path, row.value))
            .onChange((checked: boolean) => this.pick(row, checked))
        }
        Column({ space: 4 }) {
          if (row.group !== '') Text(row.group).fontSize(13).fontColor(MUTED)
          Text(row.label).fontSize(16).fontWeight(FontWeight.Medium).fontColor(TEXT)
          if (row.value !== '') {
            Text(reviewDisplayValue(row.path, row.value)).fontSize(16).fontColor(TEXT).maxLines(this.focused === row.id ? 20 : 3)
          }
        }.layoutWeight(1).alignItems(HorizontalAlign.Start)
      }.width('100%')
      if (row.current !== '') {
        Text(reviewDisplayValue(row.path, row.value).trim() === reviewDisplayValue(row.path, row.current).trim()
          ? '已填写' : '当前表单值：' + reviewDisplayValue(row.path, row.current)).fontSize(14).fontColor(MUTED)
      }
      if (row.action === 'choice') Text('此栏有不同候选，请择一核对').fontSize(14).fontColor(MUTED)
      if (row.action === 'derived') Text('推导建议，需确认').fontSize(14).fontColor(MUTED)
      if (row.action === 'default') Text('默认建议，需确认').fontSize(14).fontColor(MUTED)
      if (row.action === 'fill') {
        Button('前往填写', { type: ButtonType.Normal }).height(48).backgroundColor(SOFT).fontColor(GREEN)
          .enabled(this.canEdit && !this.busy).onClick(() => this.onFill(row.path))
      }
      if (row.evidence.length > 0) {
        Button(this.focused === row.id && !this.wide ? '收起原文' : '查看原文', { type: ButtonType.Normal })
          .height(48).backgroundColor(SOFT).fontColor(GREEN)
          .onClick(() => { this.focused = this.focused === row.id && !this.wide ? '' : row.id; })
        if (!this.wide && this.focused === row.id) this.excerpts(row)
      }
    }.width('100%').alignItems(HorizontalAlign.Start).padding(12).borderRadius(8).backgroundColor(SURFACE)
  }

  @Builder
  reviewList() {
    Column({ space: 8 }) {
      if (this.rows.some((row: FactReviewRow): boolean => factTab(row) === this.tab)) {
        List({ space: 8 }) {
          LazyForEach(this.data, (row: FactReviewRow) => {
            ListItem() { this.item(row) }
          }, (row: FactReviewRow): string => row.id)
        }.width('100%').height(this.reviewHeight()).cachedCount(4)
      } else {
        Text(this.tab === 'ready' ? '暂无可直接采用的候选。可查看待核对项，或直接填写。' :
          this.tab === 'review' ? '暂无待核对项。' : '暂无补充事实。').fontSize(15).fontColor(MUTED).padding(12)
      }
    }.alignItems(HorizontalAlign.Start)
  }

  build() {
    Column({ space: 10 }) {
      Text('核对结果').fontSize(23).fontColor(TEXT).fontWeight(FontWeight.Medium)
      if (this.progress !== '') Text(this.progress).fontSize(15).fontColor(MUTED)
      Row({ space: 6 }) {
        this.tabButton('ready', '可采用')
        this.tabButton('review', '待核对')
        this.tabButton('additional', '补充事实')
      }.width('100%')
      if (this.tab === 'ready' && this.rows.some((row: FactReviewRow): boolean => row.action === 'apply')) {
        Button('选中全部可采用项', { type: ButtonType.Normal }).height(48).fontColor(GREEN).backgroundColor(SOFT)
          .enabled(this.canEdit && !this.busy).onClick(() => this.selectReady())
      }
      if (this.wide) {
        Row({ space: 14 }) {
          Column() { this.reviewList() }.layoutWeight(1)
          Scroll() {
            Column() {
              if (this.activeRow() !== undefined) {
                this.excerpts(this.activeRow()!)
              } else {
                Text('选择一项查看原文依据。').fontSize(15).fontColor(MUTED).padding(12)
              }
            }.width('100%')
          }.layoutWeight(1).height(this.reviewHeight()).align(Alignment.TopStart)
        }.width('100%').alignItems(VerticalAlign.Top)
      } else {
        this.reviewList()
      }
      Button('采用所选（' + this.selected.length.toString() + '）').width('100%').height(48).backgroundColor(GREEN)
        .enabled(this.canEdit && !this.busy && this.selected.length > 0).onClick(() => this.onApply(this.selected))
      Row({ space: 8 }) {
        Button(isContract(this.documentType) ? '返回合同信息' :
          this.documentType === 'D01' ? '返回案情' : '返回文书信息', { type: ButtonType.Normal }).height(48).fontColor(GREEN).backgroundColor(SOFT)
          .enabled(!this.busy).onClick(() => this.onBack())
        if (this.canEdit) {
          Button('继续填写', { type: ButtonType.Normal }).height(48).fontColor(GREEN).backgroundColor(SOFT)
            .enabled(!this.busy).onClick(() => this.onManual())
        }
        if (this.canRetry) {
          Button('重新提取', { type: ButtonType.Normal }).height(48).fontColor(GREEN).backgroundColor(SOFT)
            .enabled(!this.busy).onClick(() => this.onRetry())
        }
      }.width('100%')
    }.alignItems(HorizontalAlign.Start).width('100%')
      .onAreaChange((_old: Area, area: Area) => { this.wide = Number.parseFloat(area.width.toString()) >= 700; })
  }
}
