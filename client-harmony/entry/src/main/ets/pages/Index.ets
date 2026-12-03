/*
 * Copyright (c) 2026 Huawei Device Co., Ltd.
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import { common } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { D01MainPage } from './main/D01MainPage';
import { normalizeSecureOrigin } from '../common/network/RequestPolicy';

@Entry
@Component
struct Index {
  @State private serverAddress: string = '';
  @State private origin: string = '';
  @State private settingsOpen: boolean = false;
  @State private connectionError: string = '';
  @State private initializing: boolean = true;
  @State private saving: boolean = false;
  private backHandler: (() => boolean) | null = null;

  aboutToAppear(): void {
    this.loadSettings();
  }

  onBackPress(): boolean {
    if (this.saving) return true;
    if (this.settingsOpen) {
      this.settingsOpen = false;
      return true;
    }
    return this.backHandler === null ? false : this.backHandler();
  }

  private async loadSettings(): Promise<void> {
    const context = this.getUIContext().getHostContext() as common.UIAbilityContext;
    try {
      const preset = normalizeSecureOrigin(context.resourceManager.getStringByNameSync('default_service_origin'));
      this.origin = preset;
      const store = await preferences.getPreferences(context, { name: 'legal_service' });
      const saved = await store.get('service_origin', '');
      if (typeof saved === 'string') this.origin = normalizeSecureOrigin(saved) || preset;
    } catch (_) {
      this.connectionError = '暂时无法读取上次设置。';
    } finally {
      this.initializing = false;
    }
  }

  private openSettings(): void {
    this.serverAddress = this.origin;
    this.settingsOpen = true;
  }

  private async saveSettings(): Promise<void> {
    const address = normalizeSecureOrigin(this.serverAddress);
    if (address === '') {
      this.connectionError = '请输入以 https:// 开头的服务地址，可包含端口。';
      return;
    }
    this.saving = true;
    this.connectionError = '';
    try {
      const context = this.getUIContext().getHostContext() as common.UIAbilityContext;
      const store = await preferences.getPreferences(context, { name: 'legal_service' });
      await store.put('service_origin', address);
      await store.flush();
      this.origin = address;
      this.settingsOpen = false;
    } catch (_) {
      this.connectionError = '服务地址保存失败，请重试。';
    } finally {
      this.saving = false;
    }
  }

  build() {
    Column() {
      if (this.initializing) {
        Text('正在启动…').fontSize(16).fontColor('#40554E')
      } else if (this.settingsOpen) {
        Scroll() {
          Column({ space: 16 }) {
            Text('服务设置').fontSize(30).fontWeight(FontWeight.Bold).fontColor('#192D25')
            Text('服务地址').fontSize(15).fontColor('#40554E')
            TextInput({ placeholder: 'https://服务地址', text: this.serverAddress })
              .height(50).enabled(!this.saving).onChange((value: string) => {
                this.serverAddress = value;
                this.connectionError = '';
              })
            if (this.connectionError !== '') {
              Text(this.connectionError).fontSize(14).fontColor('#A52E29')
            }
            Button(this.saving ? '正在保存…' : '保存服务地址')
              .height(48).width('100%').backgroundColor('#214F40')
              .enabled(this.serverAddress.trim() !== '' && !this.saving).onClick(() => { this.saveSettings(); })
            Button('返回登录', { type: ButtonType.Normal }).height(46).width('100%')
              .backgroundColor(Color.Transparent).fontColor('#214F40').enabled(!this.saving)
              .onClick(() => { this.settingsOpen = false; })
          }.alignItems(HorizontalAlign.Start).padding(24).width('100%').constraintSize({ maxWidth: 520 })
        }.align(Alignment.Top).width('100%')
      } else {
        D01MainPage({ origin: this.origin, onServiceSettings: () => { this.openSettings(); },
          registerBack: (handler: (() => boolean) | null) => { this.backHandler = handler; } })
      }
    }.width('100%').height('100%').backgroundColor('#F5F4EF')
  }
}
