export const D01_NAME: string = '民间借贷纠纷民事起诉状';

export function documentTypeLabel(type?: string): string {
  switch (type) {
    case 'D09': return '工业品买卖合同';
    case 'D10': return '城镇住房租赁合同';
    case 'D01': return D01_NAME;
    default: return '文书';
  }
}

export function isContract(type?: string): boolean {
  return type === 'D09' || type === 'D10';
}

export function titlePlaceholder(type?: string): string {
  switch (type) {
    case 'D01': return '如：借款材料整理';
    case 'D09': return '如：设备采购合同';
    case 'D10': return '如：住房租赁合同';
    default: return '请输入文书名称';
  }
}

export function factInputHint(type?: string): string {
  switch (type) {
    case 'D01': return '写明当事人、借款和还款经过、时间、金额及相关证据。';
    case 'D09': return '写明出卖人、买受人、货物名称与数量、价款、交付和验收约定。';
    case 'D10': return '写明出租人、承租人、房屋地址、租期、租金、押金和交接约定。';
    default: return '写明与文书相关的当事人和已确认的事项。';
  }
}

export function displayTime(value: string | null | undefined): string {
  if (value === undefined || value === null) return '';
  const time = new Date(value);
  if (!Number.isFinite(time.getTime())) return '';
  return time.getFullYear().toString() + '年' + two(time.getMonth() + 1) + '月' + two(time.getDate()) + '日 ' +
    two(time.getHours()) + ':' + two(time.getMinutes()) + ':' + two(time.getSeconds());
}

function two(value: number): string {
  return value.toString().padStart(2, '0');
}

export function documentName(title?: string | null, createdAt?: string | null, documentType?: string): string {
  const name = title?.trim() ?? '';
  if (name !== '') return name;
  const time = displayTime(createdAt);
  const typeName = documentTypeLabel(documentType);
  return time === '' ? typeName : typeName + ' · ' + time;
}

export function versionLabel(versionNo: number): string {
  return '第 ' + versionNo.toString() + ' 版';
}

export function documentState(status: string): string {
  switch (status) {
    case 'DRAFT': return '草稿';
    case 'CONFIRMED': return '信息已确认';
    case 'PENDING_REVIEW': return '待审核';
    case 'APPROVED': return '审核通过';
    case 'REJECTED': return '已退回';
    default: return '状态待更新';
  }
}

export function draftStateLabel(status: string): string {
  switch (status) {
    case 'saved': return '已保存';
    case 'saving': return '正在保存';
    case 'dirty': return '有未保存的修改';
    case 'conflict': return '文书已被更新，请核对后再保存';
    case 'error': return '保存失败，输入已保留';
    default: return '等待保存';
  }
}

export function generationLabel(status: string): string {
  switch (status) {
    case 'submitting': return '正在提交';
    case 'queued': return '正在排队';
    case 'running': return '正在生成';
    case 'succeeded': return '文书已生成并送审';
    case 'failed': return '生成失败，可以重试';
    case 'timed_out': return '生成超时，可以重试';
    default: return '等待生成';
  }
}

export function elementLabel(code: string): string {
  switch (code) {
    case 'plaintiff':
    case 'plaintiffName': return '原告信息';
    case 'defendant':
    case 'defendantName': return '被告信息';
    case 'claims': return '诉讼请求';
    case 'claimAmount': return '请求金额';
    case 'facts': return '事实与理由';
    case 'evidence': return '证据';
    case 'seller': return '出卖人';
    case 'buyer': return '买受人';
    case 'goods': return '标的物、规格与数量';
    case 'price': return '价款及支付约定';
    case 'delivery': return '交付方式、地点及时间';
    case 'inspection': return '质量要求及验收';
    case 'lessor': return '出租人';
    case 'lessee': return '承租人';
    case 'dwelling': return '租赁房屋及居住用途';
    case 'term': return '租赁起止日期';
    case 'rent': return '租金与付款方式';
    case 'deposit': return '押金约定';
    case 'handover': return '交付及返还约定';
    case 'additionalTerms': return '已约定的其他事项';
    case 'signature': return '具状人及日期';
    case 'preservation.court': return '曾办理诉前保全的法院';
    default: return '补充信息';
  }
}

export function sourceLabel(kind: string): string {
  switch (kind) {
    case 'INPUT': return '来自事实描述';
    case 'MANUAL': return '手动填写';
    default: return '待核对';
  }
}

export function issueLabel(kind: string): string {
  return kind === 'CONFLICT' ? '请核对冲突' : '请补充';
}

export function grantLabel(action: string): string {
  switch (action) {
    case 'VIEW': return '查看文书';
    case 'EDIT': return '编辑文书';
    case 'GENERATE': return '生成文书';
    case 'REVIEW': return '审核文书';
    case 'EXPORT': return '下载文书';
    case 'MANAGE_GRANTS': return '管理授权';
    default: return '文书权限';
  }
}

export function errorLabel(status: number, code: string, fallback: string): string {
  if (code === 'DOCUMENT_HAS_DERIVATIVES') return '此文书仍被派生文书引用，请先逐件删除派生文书。';
  if (code === 'DOCUMENT_BUSY') return '此文书正在生成或导出，请等待完成后重试。';
  if (code === 'ACTIVE_TASK_EXISTS') return '已有生成任务，刷新文书后查看进度。';
  if (code === 'RESULT_VALIDATION_FAILED') return '生成内容未通过检查，请核对填写的信息后重试。';
  if (code === 'TEMPLATE_NOT_APPLICABLE') return '此模板当前不可用，请刷新后重新选择。';
  if (status === 401) return '登录已失效，请重新登录。';
  if (status === 403) return '当前账号没有执行此操作的权限。';
  if (status === 404) return '所选内容已不可用，请刷新后重试。';
  if (status === 409) return '文书状态已变化，请刷新后核对。';
  if (status === 429) return '操作过于频繁，请稍后重试。';
  if (status >= 500) return '服务暂时不可用，请稍后重试。';
  return fallback;
}
