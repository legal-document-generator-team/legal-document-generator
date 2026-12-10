import type { FormField } from './D01FlowContracts';
import { elementLabel } from './D01Display';

export interface FormFieldPlacement {
  section: string;
  subsection: string;
}

const SALE_SECTIONS: string[] = [
  '合同及双方信息', '标的物', '价款与结算', '交付与验收', '其他条款', '签署'
];
const LEASE_SECTIONS: string[] = [
  '租赁双方', '房屋', '租期', '租金押金与费用', '交付与返还', '其他条款', '签署', '交割清单'
];
const OTHER = '其他条款';
const GOODS_ROW = /^标的物第 ([1-9][0-9]*) 行$/;
const CHECKLIST_PREFIX = '交割单 · ';

function salePlacement(group: string, code: string): FormFieldPlacement {
  if (group === '封面' || ['contractInformation', 'buyer', 'seller'].includes(code)) {
    return { section: '合同及双方信息', subsection: '' };
  }
  const row = GOODS_ROW.exec(group);
  if (row !== null) return { section: '标的物', subsection: '货物第 ' + row[1] + ' 行' };
  if (['标的物计价', '标的物合计', '质量标准、技术要求'].includes(group) || ['goods', 'quality'].includes(code)) {
    return { section: '标的物', subsection: '标的物概况' };
  }
  if (['费用', '结算', '发票'].includes(group) || ['price', 'settlement', 'invoice'].includes(code)) {
    return { section: '价款与结算', subsection: '' };
  }
  if (['包装', '附随品', '损耗', '检验', '交付', '安装调试', '质量保证'].includes(group) ||
    ['packaging', 'accessories', 'loss', 'delivery', 'inspection', 'installation', 'warranty'].includes(code)) {
    return { section: '交付与验收', subsection: '' };
  }
  if (['出卖人签署区', '买受人签署区', '合同份数', '合同生效'].includes(group) || code === 'effect') {
    return { section: '签署', subsection: '' };
  }
  return { section: OTHER, subsection: '' };
}

function leasePlacement(group: string, code: string): FormFieldPlacement {
  if (['甲方', '乙方'].includes(group) || ['lessor', 'lessee'].includes(code)) {
    return { section: '租赁双方', subsection: '' };
  }
  if (['房屋基本状况', '租赁用途', '房屋使用', '房屋维修'].includes(group) ||
    ['dwelling', 'use', 'useAndDecoration', 'maintenance'].includes(code)) {
    return { section: '房屋', subsection: '' };
  }
  if (group === '租赁期间' || code === 'term') {
    return { section: '租期', subsection: '' };
  }
  if (['租金', '押金', '费用承担', '甲方承担的费用', '乙方承担的费用'].includes(group) ||
    ['rent', 'deposit', 'fees'].includes(code)) {
    return { section: '租金押金与费用', subsection: '' };
  }
  if (group === '交付与返还' || code === 'handover') {
    return { section: '交付与返还', subsection: '' };
  }
  if (group.startsWith(CHECKLIST_PREFIX)) {
    return { section: '交割清单', subsection: group.slice(CHECKLIST_PREFIX.length) };
  }
  if (group === '交割单信息' || group === '交割单签署区' || code === 'inventory') {
    return { section: '交割清单', subsection: group || '交割单信息' };
  }
  if (['主合同签署区', '合同份数'].includes(group) || code === 'effect') {
    return { section: '签署', subsection: '' };
  }
  return { section: OTHER, subsection: '' };
}

export function formFieldPlacement(type: string | undefined, field: FormField): FormFieldPlacement {
  const group = field.group?.trim() ?? '';
  switch (type) {
    case 'D09': return salePlacement(group, field.code);
    case 'D10': return leasePlacement(group, field.code);
    default: return { section: group, subsection: '' };
  }
}

export function formSections(type: string | undefined, fields: FormField[]): string[] {
  const sections = new Set<string>();
  for (const field of fields) sections.add(formFieldPlacement(type, field).section);
  if (type === 'D09') return SALE_SECTIONS.filter(section => sections.has(section));
  if (type === 'D10') return LEASE_SECTIONS.filter(section => sections.has(section));
  if (!sections.has('')) return Array.from(sections);
  sections.delete('');
  return sections.size > 0 ? Array.from(sections).concat(OTHER) : [];
}

export function formSubsections(type: string | undefined, fields: FormField[], section: string): string[] {
  const subsections = new Set<string>();
  for (const field of fields) {
    const placement = formFieldPlacement(type, field);
    if (placement.section === section && placement.subsection !== '') subsections.add(placement.subsection);
  }
  return Array.from(subsections);
}

export function isInFormSection(placement: FormFieldPlacement, section: string, subsection: string): boolean {
  if (section === '') return true;
  const fieldSection = placement.section || OTHER;
  return fieldSection === section && (subsection === '' || placement.subsection === subsection);
}

export function formFieldLabel(field: FormField): string {
  if (field.label?.trim()) return field.label;
  const knownLabel = elementLabel(field.code);
  return knownLabel === '补充信息' ? legacyContractLabel(field.code) ?? knownLabel : knownLabel;
}

function legacyContractLabel(code: string): string | undefined {
  switch (code) {
    case 'contractInformation': return '合同编号及签订信息';
    case 'quality': return '质量标准及技术要求';
    case 'packaging': return '包装约定';
    case 'accessories': return '附随品';
    case 'settlement': return '结算方式与时间';
    case 'invoice': return '发票';
    case 'loss': return '损耗约定';
    case 'ownership': return '所有权转移';
    case 'risk': return '风险承担';
    case 'installation': return '安装调试';
    case 'guarantee': return '担保';
    case 'warranty': return '质量保证';
    case 'use': return '租赁用途';
    case 'subletting': return '转租约定';
    case 'fees': return '费用承担';
    case 'useAndDecoration': return '使用与装修';
    case 'maintenance': return '房屋维修';
    case 'purchasePriority': return '优先购买权';
    case 'confidentiality': return '保密约定';
    case 'lessorObligations': return '出租人权利与义务';
    case 'lesseeObligations': return '承租人权利与义务';
    case 'termination': return '合同变更与终止';
    case 'forceMajeure': return '不可抗力';
    case 'notices': return '通知与送达';
    case 'inventory': return '房屋交割清单';
    case 'breach': return '违约责任';
    case 'dispute': return '争议解决';
    case 'effect': return '生效及签署';
    default: return undefined;
  }
}
