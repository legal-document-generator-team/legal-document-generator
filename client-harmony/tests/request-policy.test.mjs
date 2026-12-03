import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

// Run the actual platform-independent ArkTS source; this does not emulate HarmonyOS APIs.
const source = await readFile(new URL('../entry/src/main/ets/common/network/RequestPolicy.ets', import.meta.url), 'utf8');
const javascript = stripTypeScriptTypes(source, { mode: 'strip' });
const policyUrl = `data:text/javascript;base64,${Buffer.from(javascript).toString('base64')}`;
const policy = await import(policyUrl);
const clientSource = await readFile(new URL('../entry/src/main/ets/common/network/ApiClient.ets', import.meta.url), 'utf8');
const clientJs = stripTypeScriptTypes(clientSource.replace("'./RequestPolicy'", `'${policyUrl}'`), { mode: 'strip' });
const { ApiClient, MemorySession } = await import(`data:text/javascript;base64,${Buffer.from(clientJs).toString('base64')}`);

test('only explicit HTTPS origins with a valid port are accepted', () => {
  assert.equal(policy.isSecureOrigin('https://example.test:8443'), true);
  for (const origin of ['http://example.test', 'https://user@example.test', 'https://example.test/path',
    'https://example.test:0', 'https://example.test:65536', 'https://example.test\n']) {
    assert.equal(policy.isSecureOrigin(origin), false, origin);
  }
});

test('deployment CA is scoped to its exact HTTPS origin and port', () => {
  const trust = { origin: 'https://mmz.example.test:8445', caPem: 'deployment PEM' };
  assert.equal(policy.deploymentCaForRequest(trust, trust.origin + '/api/v1/me'), trust.caPem);
  for (const url of ['http://mmz.example.test:8445/api/v1/me', 'https://mmz.example.test:8444/api/v1/me',
    'https://mmz.example.test:84450/api/v1/me', 'https://other.test/api/v1/me']) {
    assert.equal(policy.deploymentCaForRequest(trust, url), undefined, url);
  }
  assert.equal(policy.deploymentCaForRequest(undefined, trust.origin + '/api/v1/me'), undefined);
});

test('API paths cannot inject headers, fragments or a new origin', () => {
  assert.equal(policy.isApiPath('/api/v1/documents/abc?limit=10'), true);
  for (const path of ['//other.test/api/v1', '/api/v10/documents', '/api/v1/x\r\nX:1',
    '/api/v1/x#fragment', '/api/v1/\\other.test', '/api/v1/../private',
    '/api/v1/%2e%2e/private', '/api/v1/a%2fb', '/api/v1/%']) {
    assert.equal(policy.isApiPath(path), false, path);
  }
});

test('bearer tokens and idempotency keys cannot contain whitespace or control characters', () => {
  assert.equal(policy.isBearerToken('opaque.token-1'), true);
  assert.equal(policy.isBearerToken('bad\r\nheader'), false);
  assert.equal(policy.isIdempotencyKey('x'.repeat(128)), true);
  for (const key of ['', 'x'.repeat(129), 'with space', 'bad\nkey']) {
    assert.equal(policy.isIdempotencyKey(key), false);
  }
});

test('only a 401 for the currently used token clears the session', () => {
  assert.equal(policy.shouldClearSession(401, 'old', 'old'), true);
  assert.equal(policy.shouldClearSession(401, 'old', 'new'), false);
  assert.equal(policy.shouldClearSession(401, '', ''), false);
  assert.equal(policy.shouldClearSession(403, 'old', 'old'), false);
});

test('login omits a previous token and other requests require a session', async () => {
  const session = new MemorySession();
  const sent = [];
  const client = new ApiClient('https://example.test', {
    send: async (request) => { sent.push(request); return { status: 200, body: '{}' }; }
  }, session);
  await assert.rejects(client.request({ method: 'GET', path: '/api/v1/me' }), /No active session/);
  session.setToken('https://example.test', 'old-token');
  await client.request({ method: 'POST', path: '/api/v1/sessions', jsonBody: '{}' });
  await client.request({ method: 'GET', path: '/api/v1/me' });
  assert.equal(sent[0].token, '');
  assert.equal(sent[1].token, 'old-token');
});

test('GET requests with a body are rejected before the transport can expose it in a URL', async () => {
  const session = new MemorySession();
  session.setToken('https://example.test', 'token');
  let calls = 0;
  const client = new ApiClient('https://example.test', {
    send: async () => { calls++; return { status: 200 }; }
  }, session);
  await assert.rejects(
    client.request({ method: 'GET', path: '/api/v1/me', jsonBody: '{"fixture":"private"}' }),
    /GET.*body/i
  );
  assert.equal(calls, 0);
});

test('401 and successful logout clear the matching session, and 204 has no body', async () => {
  const session = new MemorySession();
  let status = 401;
  const client = new ApiClient('https://example.test', {
    send: async () => ({ status, body: 'ignored' })
  }, session);
  session.setToken('https://example.test', 'token-1');
  await client.request({ method: 'GET', path: '/api/v1/me' });
  assert.equal(session.getToken('https://example.test'), '');
  session.setToken('https://example.test', 'token-2');
  status = 204;
  const result = await client.request({ method: 'DELETE', path: '/api/v1/sessions/current' });
  assert.equal(session.getToken('https://example.test'), '');
  assert.deepEqual(result, { status: 204 });
});

test('late 401 does not remove a newer login and failed writes are not retried', async () => {
  const session = new MemorySession();
  session.setToken('https://example.test', 'old-token');
  let complete;
  let calls = 0;
  const client = new ApiClient('https://example.test', {
    send: async () => { calls++; return new Promise((resolve) => { complete = resolve; }); }
  }, session);
  const pending = client.request({ method: 'POST', path: '/api/v1/documents' });
  session.setToken('https://example.test', 'new-token');
  complete({ status: 401 });
  await pending;
  assert.equal(session.getToken('https://example.test'), 'new-token');
  assert.equal(calls, 1);
  const failing = new ApiClient('https://example.test', {
    send: async () => { calls++; throw new Error('offline'); }
  }, session);
  await assert.rejects(failing.request({ method: 'POST', path: '/api/v1/documents' }), /offline/);
  assert.equal(calls, 2);
});

test('a session token is never sent to a different HTTPS origin', async () => {
  const session = new MemorySession();
  const sent = [];
  const transport = { send: async (request) => { sent.push(request); return { status: 200 }; } };
  const first = new ApiClient('https://one.example', transport, session);
  const second = new ApiClient('https://two.example', transport, session);
  session.setToken('https://one.example', 'one-token');
  await assert.rejects(second.request({ method: 'GET', path: '/api/v1/me' }), /No active session/);
  await first.request({ method: 'GET', path: '/api/v1/me' });
  session.setToken('https://two.example', 'two-token');
  await assert.rejects(first.request({ method: 'GET', path: '/api/v1/me' }), /No active session/);
  await second.request({ method: 'GET', path: '/api/v1/me' });
  assert.deepEqual(sent.map(({ url, token }) => [url, token]), [
    ['https://one.example/api/v1/me', 'one-token'], ['https://two.example/api/v1/me', 'two-token']
  ]);
});

test('a late response from an old origin cannot clear another origin session with the same token', async () => {
  const session = new MemorySession();
  let complete;
  const transport = { send: async () => new Promise((resolve) => { complete = resolve; }) };
  const first = new ApiClient('https://one.example', transport, session);
  session.setToken('https://one.example', 'same-token');
  const pending = first.request({ method: 'GET', path: '/api/v1/me' });
  session.setToken('https://two.example', 'same-token');
  complete({ status: 401 });
  await pending;
  assert.equal(session.getToken('https://two.example'), 'same-token');
});

test('only bounded, unambiguous response header values are exposed', () => {
  assert.equal(policy.safeHeaderValue({ 'Content-Type': 'application/json' }, 'content-type'), 'application/json');
  assert.equal(policy.safeHeaderValue({ 'Content-Disposition': 'attachment; filename="demo.docx"' }, 'content-disposition'),
    'attachment; filename="demo.docx"');
  assert.equal(policy.safeHeaderValue({ 'content-type': 'a', 'Content-Type': 'b' }, 'content-type'), '');
  assert.equal(policy.safeHeaderValue({ 'Content-Disposition': 'demo\r\nInjected: yes' }, 'content-disposition'), '');
  assert.equal(policy.safeHeaderValue({ 'Content-Disposition': 'x'.repeat(4097) }, 'content-disposition'), '');
  assert.equal(policy.safeHeaderValue({ 'Content-Length': ['768'] }, 'content-length'), '768');
  assert.equal(policy.safeHeaderValue({ 'Content-Length': ['768', '769'] }, 'content-length'), '');
});

test('binary exports and JSON errors preserve content metadata through the client', async () => {
  const session = new MemorySession();
  session.setToken('https://example.test', 'token');
  let status = 200;
  const client = new ApiClient('https://example.test', {
    send: async () => status === 200
      ? { status, body: new ArrayBuffer(4), contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
        contentDisposition: 'attachment; filename="demo.docx"' }
      : { status, body: new ArrayBuffer(2), contentType: 'application/json' }
  }, session);
  const success = await client.request({ method: 'POST', path: '/api/v1/documents/id/versions/id/exports', binary: true });
  assert.match(success.contentType, /wordprocessingml/);
  assert.match(success.contentDisposition, /demo\.docx/);
  status = 422;
  const failure = await client.request({ method: 'POST', path: '/api/v1/documents/id/versions/id/exports', binary: true });
  assert.equal(failure.contentType, 'application/json');
  assert.equal(failure.status, 422);
});
