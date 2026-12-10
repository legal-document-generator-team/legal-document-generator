import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

async function load(name, imports = {}) {
  let source = await readFile(new URL('../entry/src/main/ets/common/main/' + name + '.ets', import.meta.url), 'utf8');
  for (const [name, url] of Object.entries(imports)) source = source.replace(name, url);
  return 'data:text/javascript;base64,' + Buffer.from(stripTypeScriptTypes(source)).toString('base64');
}

const display = await load('D01Display');
const form = await import(await load('ContractFormPresentation', { './D01Display': display }));
const { formFieldLabel, formFieldPlacement, formSections, formSubsections, isInFormSection } = form;

async function loadFields(templateName) {
  const path = '../../server/src/main/resources/templates/' + templateName + '.json';
  const template = JSON.parse(await readFile(new URL(path, import.meta.url), 'utf8'));
  return template.fields.map(field => ({
    code: field.key, group: field.group, required: field.required, hint: field.hint,
    label: template.layout?.headings?.[field.key], options: field.options
  }));
}

const saleSections = ['合同及双方信息', '标的物', '价款与结算', '交付与验收', '其他条款', '签署'];
const leaseSections = ['租赁双方', '房屋', '租期', '租金押金与费用', '交付与返还', '其他条款', '签署', '交割清单'];

for (const [type, sections] of [['D09', saleSections], ['D10', leaseSections]]) {
  for (const version of ['original-v3', 'formal-v2']) {
    test(type + ' ' + version + ' exposes every bound field in one reachable group', async () => {
      const fields = await loadFields(type + '-' + version);
      assert.deepEqual(formSections(type, fields), sections);
      const opened = sections.flatMap(section => {
        const subgroups = formSubsections(type, fields, section);
        return (subgroups.length > 0 ? subgroups : ['']).flatMap(subgroup => fields.filter(field =>
          isInFormSection(formFieldPlacement(type, field), section, subgroup)).map(field => field.code));
      });
      assert.deepEqual(opened.sort(), fields.map(field => field.code).sort());
      if (version === 'formal-v2') {
        assert.ok(fields.every(field => formFieldLabel(field) !== '补充信息'));
      }
    });
  }
}

test('an extraction path selects the correct goods row or handover checklist subsection', async () => {
  const goods = (await loadFields('D09-original-v3')).find(field => field.code === 'goods24c2');
  const placement = formFieldPlacement('D09', goods);
  assert.deepEqual(placement, { section: '标的物', subsection: '货物第 24 行' });
  assert.equal(isInFormSection(placement, '标的物', '货物第 1 行'), false);
  assert.equal(isInFormSection(placement, '标的物', '货物第 24 行'), true);
  const keys = (await loadFields('D10-original-v3')).find(field => field.group?.includes('遥控器、钥匙'));
  assert.deepEqual(formFieldPlacement('D10', keys), { section: '交割清单', subsection: '遥控器、钥匙及凭证信息' });
});

test('unknown contract fields remain accessible and D01 keeps its template groups', () => {
  const field = { code: 'newField', group: '新栏目', required: false };
  assert.deepEqual(formFieldPlacement('D09', field), { section: '其他条款', subsection: '' });
  assert.deepEqual(formFieldPlacement('D10', field), { section: '其他条款', subsection: '' });
  assert.deepEqual(formFieldPlacement('D01', field), { section: '新栏目', subsection: '' });
});
