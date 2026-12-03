// Pure request checks shared by the native transport and the local logic tests.
export function isSecureOrigin(origin: string): boolean {
  const match = /^https:\/\/([a-z0-9](?:[a-z0-9.-]*[a-z0-9])?)(?::([0-9]{1,5}))?$/i.exec(origin);
  if (match === null || match[1].includes('..')) {
    return false;
  }
  if (match[2] !== undefined) {
    const port = Number(match[2]);
    return port >= 1 && port <= 65535;
  }
  return true;
}

export interface DeploymentTrust {
  origin: string;
  caPem: string;
}

export function deploymentCaForRequest(trust: DeploymentTrust | undefined, url: string): string | undefined {
  if (trust === undefined || !isSecureOrigin(trust.origin) || !url.startsWith(trust.origin + '/')) {
    return undefined;
  }
  return trust.caPem;
}

export function isApiPath(path: string): boolean {
  if (!(path === '/api/v1' || path.startsWith('/api/v1/')) || /[\x00-\x20\x7f\\#]/.test(path)) {
    return false;
  }
  const pathname = path.split('?')[0];
  if (/%(?:2f|5c)/i.test(pathname)) {
    return false;
  }
  try {
    const decoded = decodeURIComponent(pathname);
    return !/[\x00-\x20\x7f\\]/.test(decoded) && !decoded.split('/').some((part: string) => part === '.' || part === '..');
  } catch (_) {
    return false;
  }
}

export function isBearerToken(token: string): boolean {
  return token.length > 0 && /^[\x21-\x7e]+$/.test(token);
}

export function isIdempotencyKey(key: string): boolean {
  return /^[\x21-\x7e]{1,128}$/.test(key);
}

// A late 401 from an old request must not delete a newly established session.
export function shouldClearSession(status: number, usedToken: string, currentToken: string): boolean {
  return status === 401 && usedToken.length > 0 && usedToken === currentToken;
}

export function safeHeaderValue(headers: Record<string, string | string[] | undefined>, name: string): string {
  let found = false;
  let result = '';
  for (const key of Object.keys(headers)) {
    if (key.toLowerCase() === name.toLowerCase()) {
      if (found) {
        return '';
      }
      found = true;
      const header = headers[key];
      const value = Array.isArray(header) && header.length === 1 ? header[0] : header;
      if (typeof value !== 'string' || value.length > 4096 || /[\x00-\x1f\x7f]/.test(value)) {
        return '';
      }
      result = value;
    }
  }
  return result;
}
