// Platform secure storage for the D01 session token.
// Uses the HarmonyOS Asset Store so the token is not kept in plain preferences.
// Device behaviour (unlock state, reinstall, multi-user) still needs real-device verification.

import { asset } from '@kit.AssetStoreKit';
import { util } from '@kit.ArkTS';
import { BusinessError } from '@kit.BasicServicesKit';
import type { SessionStorage } from '../main/SessionRestorer';
import { encodeStoredSession, restoreStoredToken } from './StoredSession';

const TOKEN_ALIAS: string = 'legal-document-generator.session.token';
const ASSET_NOT_FOUND: number = 24000002;

export class SessionStorageUnavailableError extends Error {
  readonly code: number;

  constructor(code: number, message: string) {
    super(message);
    this.name = 'SessionStorageUnavailableError';
    this.code = code;
  }
}

export class HarmonyAssetSessionStorage implements SessionStorage {
  private encoder: util.TextEncoder = util.TextEncoder.create('utf-8');
  private decoder: util.TextDecoder = util.TextDecoder.create('utf-8');

  private origin: string;

  constructor(origin: string) {
    this.origin = origin;
  }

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
      if (secret === undefined) {
        return '';
      }
      return restoreStoredToken(this.decoder.decodeToString(secret as Uint8Array), this.origin);
    } catch (error) {
      // Only "asset not found" means no stored session. Any other failure
      // (device locked, permission, service unavailable) must not be reported
      // as "not logged in", otherwise a valid token could be treated as absent.
      if (isAssetNotFound(error)) {
        return '';
      }
      throw asStorageError(error);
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
    attributes.set(asset.Tag.SECRET, this.encoder.encodeInto(encodeStoredSession(this.origin, token)));
    attributes.set(asset.Tag.ACCESSIBILITY, asset.Accessibility.DEVICE_FIRST_UNLOCKED);
    try {
      await asset.add(attributes);
    } catch (error) {
      throw asStorageError(error);
    }
  }

  async clear(): Promise<void> {
    const query: asset.AssetMap = new Map();
    query.set(asset.Tag.ALIAS, this.aliasValue());
    try {
      await asset.remove(query);
    } catch (error) {
      // Removing an absent alias is a no-op; other failures mean the token may
      // still exist and the caller must not claim the local session was cleared.
      if (!isAssetNotFound(error)) {
        throw asStorageError(error);
      }
    }
  }
}

function isAssetNotFound(error: Object): boolean {
  const businessError = error as BusinessError;
  return businessError.code === ASSET_NOT_FOUND;
}

function asStorageError(error: Object): SessionStorageUnavailableError {
  const businessError = error as BusinessError;
  const code: number = businessError.code === undefined ? -1 : businessError.code;
  const message: string = businessError.message === undefined ? 'secure storage unavailable' : businessError.message;
  return new SessionStorageUnavailableError(code, message);
}
