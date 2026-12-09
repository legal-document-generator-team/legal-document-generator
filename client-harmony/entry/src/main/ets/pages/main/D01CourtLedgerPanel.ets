import type { CourtLedgerState } from '../../common/main/DocumentApi';
import type { CourtLedgerChoice, CourtLedgerExcerpt, CourtLedgerGroup, CourtLedgerReviewView, CourtLedgerRow,
  CourtLedgerUnused } from '../../common/main/CourtLedgerReview';

const INK: string = '#234C40';
const CARD: string = '#E9EEE9';

function stateTitle(state: CourtLedgerState): Resource {
  switch (state) {
    case 'CONFLICT': return $r('app.string.ledger_state_conflict');
    case 'DERIVED': return $r('app.string.ledger_state_derived');
    case 'DEFAULT': return $r('app.string.ledger_state_default');
    case 'EXTRACTED': return $r('app.string.ledger_state_extracted');
    default: return $r('app.string.ledger_state_ask');
  }
}

function rowGroup(path: string): Resource | undefined {
  if (path.startsWith('parties.plaintiff.')) return $r('app.string.ledger_group_plaintiff');
  if (path.startsWith('parties.defendant.')) return $r('app.string.ledger_group_defendant');
  if (path.startsWith('parties.thirdParty.')) return $r('app.string.ledger_group_third_party');
  if (path.startsWith('parties.agents.')) return $r('app.string.ledger_group_agent');
  if (path.startsWith('signatures.')) return $r('app.string.ledger_group_signatory');
  return undefined;
}

function entityTitle(type: string): Resource {
  switch (type) {
    case 'DATE': return $r('app.string.ledger_unused_date');
    case 'AMOUNT': return $r('app.string.ledger_unused_amount');
    case 'CURRENCY': return $r('app.string.ledger_unused_currency');
    case 'RATE': return $r('app.string.ledger_unused_rate');
    default: return $r('app.string.ledger_unused_other');
  }
}

function reasonTitle(reason: string): Resource {
  switch (reason) {
    case 'REQUIRED_MISSING': return $r('app.string.ledger_reason_required_missing');
    case 'NOT_MENTIONED': return $r('app.string.ledger_reason_not_mentioned');
    case 'NO_RESPONSE': return $r('app.string.ledger_reason_no_response');
    case 'QUOTE_NOT_FOUND': return $r('app.string.ledger_reason_quote_not_found');
    case 'QUOTE_AMBIGUOUS': return $r('app.string.ledger_reason_quote_ambiguous');
    case 'CONTEXT_NOT_UNIQUE': return $r('app.string.ledger_reason_context_not_unique');
    case 'PART_OUTSIDE_CONTEXT': return $r('app.string.ledger_reason_part_outside_context');
    case 'OPTION_MISMATCH': return $r('app.string.ledger_reason_option_mismatch');
    case 'EVIDENCE_FIELD_MISMATCH': return $r('app.string.ledger_reason_evidence_field_mismatch');
    case 'VALUE_MISMATCH': return $r('app.string.ledger_reason_value_mismatch');
    case 'INVALID_TYPE_VALUE': return $r('app.string.ledger_reason_invalid_type_value');
    case 'AMOUNT_UNPARSEABLE': return $r('app.string.ledger_reason_amount_unparseable');
    case 'DATE_UNPARSEABLE': return $r('app.string.ledger_reason_date_unparseable');
    case 'ANCHOR_UNRESOLVED': return $r('app.string.ledger_reason_anchor_unresolved');
    case 'ROLE_UNVERIFIED': return $r('app.string.ledger_reason_role_unverified');
    case 'DERIVATION_WITHOUT_EVIDENCE': return $r('app.string.ledger_reason_derivation_without_evidence');
    case 'DERIVED_VALUE_INVALID': return $r('app.string.ledger_reason_derived_value_invalid');
    case 'DUPLICATE_FIELD': return $r('app.string.ledger_reason_duplicate_field');
    case 'FIELD_NOT_FOUND': return $r('app.string.ledger_reason_field_not_found');
    case 'FIELD_OUTSIDE_REQUEST': return $r('app.string.ledger_reason_field_outside_request');
    case 'FIELD_NOT_APPLICABLE': return $r('app.string.ledger_reason_field_not_applicable');
    case 'INVALID_ENTITY': return $r('app.string.ledger_reason_invalid_entity');
    case 'INVALID_JSON': return $r('app.string.ledger_reason_invalid_json');
    case 'INVALID_ITEM': return $r('app.string.ledger_reason_invalid_item');
    case 'BUDGET_EXHAUSTED': return $r('app.string.ledger_reason_budget_exhausted');
    case 'TIMEOUT': return $r('app.string.ledger_reason_timeout');
    case 'EXCHANGE_FAILED': return $r('app.string.ledger_reason_exchange_failed');
    default: return $r('app.string.ledger_review_reason');
  }
}

@Component
export struct D01CourtLedgerPanel {
  @Prop view: CourtLedgerReviewView = { groups: [], unused: [], selected: [], available: false };
  @Prop selected: string[] = [];
  @Prop busy: boolean = false;
  @Prop canEdit: boolean = false;
  onToggle: (path: string, checked: boolean) => void = () => {};
  onChoose: (key: string) => void = () => {};
  onFill: (path: string) => void = () => {};
  onApply: () => void = () => {};
  onBack: () => void = () => {};
  onManual: () => void = () => {};
  @State private expanded: CourtLedgerState[] = ['CONFLICT', 'DERIVED', 'DEFAULT'];

  private toggle(state: CourtLedgerState): void {
    this.expanded = this.expanded.includes(state) ? this.expanded.filter(item => item !== state) :
      this.expanded.concat(state);
  }

  @Builder
  excerpt(item: CourtLedgerExcerpt) {
    Text() {
      Span(item.before)
      Span(item.quote).fontColor('#21493C').fontWeight(FontWeight.Bold)
        .decoration({ type: TextDecorationType.Underline, color: '#21493C' })
      Span(item.after)
    }.fontSize(14).lineHeight(22).copyOption(CopyOptions.LocalDevice)
      .width('100%').padding(8).borderRadius(6).backgroundColor('#F8FAF6')
  }

  @Builder
  alternatives(row: CourtLedgerRow) {
    Text($r('app.string.ledger_conflict_hint')).fontSize(14)
    ForEach(row.choices, (choice: CourtLedgerChoice) => {
      Column({ space: 5 }) {
        Row({ space: 8 }) {
          Radio({ value: choice.key, group: 'ledger:' + row.path }).checked(this.selected.includes(choice.key))
            .enabled(!this.busy && this.canEdit && choice.proposal !== undefined)
            .accessibilityText($r('app.string.ledger_pick_option', choice.value))
            .onChange((checked: boolean) => { if (checked) this.onChoose(choice.key); })
          Text(choice.value).fontSize(16).fontWeight(FontWeight.Medium).layoutWeight(1)
        }.width('100%')
        if (choice.excerpts.length === 0) {
          Text($r('app.string.ledger_option_unverified')).fontSize(13)
        }
        ForEach(choice.excerpts, (item: CourtLedgerExcerpt) => {
          this.excerpt(item)
        }, (item: CourtLedgerExcerpt, index: number): string => index.toString())
      }.width('100%').padding(8).alignItems(HorizontalAlign.Start).borderRadius(6).backgroundColor('#F3F6F0')
    }, (choice: CourtLedgerChoice): string => choice.key)
    if ((row.choices.length === 0 || row.choices.some(choice => choice.excerpts.length === 0)) &&
      row.excerpts.length > 0) {
      Text($r('app.string.ledger_conflict_evidence')).fontSize(13).fontWeight(FontWeight.Medium)
      ForEach(row.excerpts, (item: CourtLedgerExcerpt) => {
        this.excerpt(item)
      }, (item: CourtLedgerExcerpt, index: number): string => index.toString())
    }
    if (row.reason !== '') Text(reasonTitle(row.reason)).fontSize(13)
  }

  @Builder
  rowCard(row: CourtLedgerRow) {
    Column({ space: 8 }) {
      Row({ space: 10 }) {
        Text(stateTitle(row.state)).fontSize(13).fontColor(INK).fontWeight(FontWeight.Medium)
        if (rowGroup(row.path) !== undefined) Text(rowGroup(row.path)).fontSize(13).fontColor(INK)
      }
      Row({ space: 8 }) {
        if (row.proposal !== undefined && row.current.trim() === '') {
          Checkbox({ name: row.path, group: 'courtLedger' }).select(this.selected.includes(row.path))
            .accessibilityText($r('app.string.ledger_pick', row.label))
            .enabled(this.canEdit && !this.busy).onChange((checked: boolean) => { this.onToggle(row.path, checked); })
        }
        Text(row.label).fontSize(17).fontWeight(FontWeight.Medium).layoutWeight(1)
      }.width('100%')
      if (row.state === 'CONFLICT') {
        this.alternatives(row)
      } else if (row.state === 'ASK') {
        if (row.current.trim() === '') {
          Text($r('app.string.ledger_question', row.label)).fontSize(15)
          Text(reasonTitle(row.reason)).fontSize(14)
          Button($r('app.string.ledger_open_field'), { type: ButtonType.Normal }).height(44)
            .backgroundColor('#DCE8DA').fontColor(INK).enabled(this.canEdit && !this.busy)
            .accessibilityText($r('app.string.ledger_question', row.label))
            .onClick(() => { this.onFill(row.path); })
        }
      } else {
        Text(row.value).fontSize(16).copyOption(CopyOptions.LocalDevice)
        if (row.state === 'DEFAULT') {
          Text($r('app.string.ledger_default_basis')).fontSize(14)
        }
        if (row.dependencyLabels.length > 0) {
          Text($r('app.string.ledger_dependencies', row.dependencyLabels.join('、'))).fontSize(14)
        }
        if (row.asOf !== '') Text($r('app.string.ledger_asof', row.asOf)).fontSize(14)
        if (row.excerpts.length > 0 || row.fallback !== '') {
          Text($r('app.string.ledger_reference')).fontSize(13).fontWeight(FontWeight.Medium)
        }
        ForEach(row.excerpts, (item: CourtLedgerExcerpt) => {
          this.excerpt(item)
        }, (item: CourtLedgerExcerpt, index: number): string => index.toString())
        if (row.excerpts.length === 0 && row.fallback !== '') Text(row.fallback).fontSize(14)
        if (row.proposal === undefined) Text($r('app.string.ledger_verify')).fontSize(14)
      }
      if (row.current.trim() !== '') {
        Text($r('app.string.ledger_keep_current', row.current)).fontSize(13).fontColor(INK)
      }
    }.width('100%').alignItems(HorizontalAlign.Start).padding(12).backgroundColor(CARD).borderRadius(8)
  }

  @Builder
  group(group: CourtLedgerGroup) {
    Button({ type: ButtonType.Normal }) {
      Row({ space: 8 }) {
        Text(stateTitle(group.state)).fontSize(16).fontWeight(FontWeight.Medium).layoutWeight(1)
        Text($r('app.string.ledger_count', group.rows.length)).fontSize(13)
        Text(this.expanded.includes(group.state) ? $r('app.string.ledger_collapse') : $r('app.string.ledger_expand'))
          .fontSize(13)
      }.width('100%').padding({ left: 12, right: 12 })
    }.width('100%').height(46).borderRadius(8).backgroundColor('#DFE8DD').fontColor(INK)
      .onClick(() => { this.toggle(group.state); })
    if (this.expanded.includes(group.state)) {
      ForEach(group.rows, (row: CourtLedgerRow) => {
        this.rowCard(row)
      }, (row: CourtLedgerRow): string => row.path)
    }
  }

  build() {
    Column({ space: 12 }) {
      Text($r('app.string.ledger_title')).fontSize(18).fontWeight(FontWeight.Medium)
      if (this.view.available) {
        Text($r('app.string.ledger_intro')).fontSize(14)
        ForEach(this.view.groups, (group: CourtLedgerGroup) => {
          this.group(group)
        }, (group: CourtLedgerGroup): string => group.state)
        if (this.view.unused.length > 0) {
          Column({ space: 8 }) {
            Text($r('app.string.ledger_unused_title')).fontSize(16).fontWeight(FontWeight.Medium)
            Text($r('app.string.ledger_unused_intro')).fontSize(14)
            ForEach(this.view.unused, (item: CourtLedgerUnused) => {
              Column({ space: 6 }) {
                Row({ space: 6 }) {
                  Text(entityTitle(item.type)).fontSize(14).fontColor(INK)
                  Text(item.label).fontSize(16).layoutWeight(1).copyOption(CopyOptions.LocalDevice)
                }.width('100%')
                this.excerpt(item.excerpt)
              }.width('100%').alignItems(HorizontalAlign.Start)
            }, (item: CourtLedgerUnused, index: number): string => index.toString())
          }.width('100%').alignItems(HorizontalAlign.Start).padding(12).backgroundColor(CARD).borderRadius(8)
        }
        Button($r('app.string.ledger_apply', this.selected.length)).height(46).width('100%').backgroundColor(INK)
          .enabled(this.canEdit && !this.busy && this.selected.length > 0).onClick(() => { this.onApply(); })
      } else {
        Text($r('app.string.ledger_unavailable')).fontSize(14)
      }
      Row({ space: 12 }) {
        Button($r('app.string.ledger_back')).height(44).layoutWeight(1).enabled(!this.busy)
          .onClick(() => { this.onBack(); })
        Button($r('app.string.ledger_manual')).height(44).layoutWeight(1).enabled(!this.busy)
          .onClick(() => { this.onManual(); })
      }.width('100%')
    }.width('100%').alignItems(HorizontalAlign.Start)
  }
}
