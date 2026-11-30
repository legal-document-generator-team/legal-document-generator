// Platform secure storage for the D01 session token.
// Uses the HarmonyOS Asset Store so the token is not kept in plain preferences.
// Device behaviour (unlock state, reinstall, multi-user) still needs real-device verification.

import { asset } from '@kit.AssetStoreKit';
import { util } from '@kit.ArkTS';
import type { SessionStorage } from '../main/SessionRestorer';

const TOKEN_ALIAS: string = 'legal-document-generator.session.token';

export class HarmonyAssetSessionStorage implements SessionStorage {
  private encoder: util.TextEncoder = util.TextEncoder.create('utf-8');
  private decoder: util.TextDecoder = util.TextDecoder.create('utf-8');

  private aliasValue(): Uint8Array {
    return this.encoder.encodeInto(TOKEN_ALIAS);
  }

  async read(): Promise<string> {
    const query: asset.AssetMap = new Map();
    query.set(asset.Tag.ALIAS, this.aliasValue());
    query.set(asset.Tag.RETURN_TYPE, asset.ReturnType.ALL);
    try {
      const results: asset.AssetMap[] = await asset.query(query);
      if (results.length === 0) {
        return '';
      }
      const secret = results[0].get(asset.Tag.SECRET);
      if (secret !== undefined) {
        return this.decoder.decodeToString(secret as Uint8Array);
      }
      return '';
    } catch (error) {
      // A missing asset is reported as an error; treat it as "no stored session".
      return '';
    }
  }

  async write(token: string): Promise<void> {
    if (token === '') {
      await this.clear();
      return;
    }
    await this.clear();
    const attributes: asset.AssetMap = new Map();
    attributes.set(asset.Tag.ALIAS, this.aliasValue());
    attributes.set(asset.Tag.SECRET, this.encoder.encodeInto(token));
    attributes.set(asset.Tag.ACCESSIBILITY, asset.Accessibility.DEVICE_FIRST_UNLOCKED);
    await asset.add(attributes);
  }

  async clear(): Promise<void> {
    const query: asset.AssetMap = new Map();
    query.set(asset.Tag.ALIAS, this.aliasValue());
    try {
      await asset.remove(query);
    } catch (error) {
      // Removing an alias that does not exist is a no-op for logout.
    }
  }
}
