// Platform file storage for downloaded DOCX exports.
// Uses the system document picker so the user chooses a visible destination instead of
// silently writing to the application sandbox. Device behaviour (picker, MIME handling,
// handler compatibility) still needs real-device verification.

import { fileIo, picker } from '@kit.CoreFileKit';
import { common } from '@kit.AbilityKit';
import type { FileOpener, FileSaver } from '../main/ExportDownload';

export class HarmonyFileStore implements FileSaver, FileOpener {
  private context: common.UIAbilityContext;
  private suggestedFilename: string;
  private lastSavedUri: string = '';

  constructor(context: common.UIAbilityContext, suggestedFilename: string = '') {
    this.context = context;
    this.suggestedFilename = suggestedFilename;
  }

  async save(filename: string, bytes: ArrayBuffer): Promise<void> {
    const viewPicker = new picker.DocumentViewPicker(this.context);
    const options = new picker.DocumentSaveOptions();
    options.newFileNames = [this.suggestedFilename || filename];
    const uris: string[] = await viewPicker.save(options);
    if (uris.length === 0) {
      // The user cancelled the system save dialog; nothing was written.
      throw new Error('用户取消保存');
    }
    const uri: string = uris[0];
    const file = fileIo.openSync(uri, fileIo.OpenMode.READ_WRITE | fileIo.OpenMode.TRUNC);
    try {
      const written: number = fileIo.writeSync(file.fd, bytes);
      if (written !== bytes.byteLength) {
        throw new Error('文件写入不完整');
      }
    } finally {
      fileIo.closeSync(file);
    }
    this.lastSavedUri = uri;
  }

  async open(filename: string): Promise<void> {
    if (this.lastSavedUri === '') {
      throw new Error('尚未保存文件，无法打开');
    }
    await this.context.openLink(this.lastSavedUri);
  }
}
