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

import { D01MainPage } from './main/D01MainPage';
import { isSecureOrigin } from '../common/network/RequestPolicy';

@Entry
@Component
struct Index {
  @State private serverAddress: string = '';
  @State private origin: string = '';
  @State private mode: string = '';
  @State private connectionError: string = '';

  onBackPress(): boolean {
    if (this.mode === '') return false;
    this.mode = '';
    return true;
  }

  build() {
    if (this.mode !== '') {
      D01MainPage({ mode: this.mode, origin: this.origin })
    } else {
      Column({ space: 14 }) {
        Text('D01 民事起诉状').fontSize(28).fontWeight(FontWeight.Bold).fontColor('#162B29')
        Text('连接项目 HTTPS 服务以录入文书或处理审核待办。').fontSize(14).fontColor('#365653')
        TextInput({ placeholder: 'https://服务地址:端口', text: this.serverAddress })
          .onChange((value: string) => {
            this.serverAddress = value;
            this.connectionError = '';
          })
        if (this.connectionError !== '') {
          Text(this.connectionError).fontSize(13).fontColor(Color.Red)
        }
        Button('连接服务').width('100%').backgroundColor('#226254').onClick(() => {
          const value = this.serverAddress.trim();
          if (!isSecureOrigin(value)) {
            this.connectionError = '请输入有效的 HTTPS 服务地址。';
            return;
          }
          this.origin = value;
          this.mode = 'production';
        })
        Button('打开本地演示', { type: ButtonType.Normal })
          .fontColor('#365653').backgroundColor(Color.Transparent)
          .onClick(() => {
            this.origin = '';
            this.mode = 'demo';
          })
      }
      .alignItems(HorizontalAlign.Start)
      .justifyContent(FlexAlign.Center)
      .padding(24)
      .width('100%')
      .height('100%')
      .backgroundColor('#F4F5F7')
    }
  }
}
