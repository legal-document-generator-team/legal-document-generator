interface StoredSession {
  origin: string;
  token: string;
}

export function encodeStoredSession(origin: string, token: string): string {
  const record: StoredSession = { origin: origin, token: token };
  return JSON.stringify(record);
}

export function restoreStoredToken(value: string, origin: string): string {
  try {
    const record = JSON.parse(value) as StoredSession | null;
    if (record === null || record.origin !== origin || typeof record.token !== 'string' ||
      !/^[A-Za-z0-9_-]{43}$/.test(record.token)) {
      return '';
    }
    return record.token;
  } catch (_) {
    // Old records contain a raw token with no trustworthy origin.
    return '';
  }
}
