import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { stripTypeScriptTypes } from 'node:module';
import test from 'node:test';

const source = await readFile(
  new URL('../entry/src/main/ets/common/main/SessionRestorer.ets', import.meta.url), 'utf8');
const javascript = stripTypeScriptTypes(source, { mode: 'strip' });
const moduleUrl = `data:text/javascript;base64,${Buffer.from(javascript).toString('base64')}`;
const { SessionRestorer, SessionFailure } = await import(moduleUrl);

function makeStorage(initial) {
  const state = { token: initial, writes: [], clears: 0 };
  return {
    state,
    async read() { return state.token; },
    async write(token) { state.token = token; state.writes.push(token); },
    async clear() { state.token = ''; state.clears++; }
  };
}

function makeContext() {
  const state = { token: '' };
  return {
    state,
    setToken(token) { state.token = token; },
    getToken() { return state.token; },
    clear() { state.token = ''; }
  };
}

function makeGateway(handler) {
  const calls = [];
  return {
    calls,
    async getMe() { calls.push('getMe'); return handler(calls.length); },
    async logout() { calls.push('logout'); return handler(calls.length); }
  };
}

test('no stored token restores as anonymous without calling the server', async () => {
  const storage = makeStorage('');
  const context = makeContext();
  const gateway = makeGateway(async () => undefined);
  const restorer = new SessionRestorer(storage, gateway, context);
  const state = await restorer.restore();
  assert.equal(state, 'anonymous');
  assert.equal(gateway.calls.length, 0);
  assert.equal(context.getToken(), '');
});

test('a stored token is validated and restored', async () => {
  const storage = makeStorage('stored-token');
  const context = makeContext();
  const gateway = makeGateway(async () => undefined);
  const restorer = new SessionRestorer(storage, gateway, context);
  const state = await restorer.restore();
  assert.equal(state, 'authenticated');
  assert.deepEqual(gateway.calls, ['getMe']);
  assert.equal(context.getToken(), 'stored-token');
});

test('a rejected stored token is cleared from storage and context', async () => {
  const storage = makeStorage('expired-token');
  const context = makeContext();
  const gateway = makeGateway(async () => { throw new SessionFailure(401, 'unauthorized'); });
  const restorer = new SessionRestorer(storage, gateway, context);
  const state = await restorer.restore();
  assert.equal(state, 'anonymous');
  assert.equal(storage.state.token, '');
  assert.equal(context.getToken(), '');
  assert.equal(storage.state.clears, 1);
});

test('a network failure keeps the stored token for a later retry', async () => {
  const storage = makeStorage('valid-token');
  const context = makeContext();
  const gateway = makeGateway(async () => { throw new Error('offline'); });
  const restorer = new SessionRestorer(storage, gateway, context);
  const state = await restorer.restore();
  assert.equal(state, 'unknown');
  assert.equal(storage.state.token, 'valid-token');
  assert.equal(storage.state.clears, 0);
});

test('logout clears the local session even when the server call fails', async () => {
  const storage = makeStorage('token');
  const context = makeContext();
  context.setToken('token');
  const gateway = makeGateway(async () => { throw new Error('timeout'); });
  const restorer = new SessionRestorer(storage, gateway, context);
  await restorer.logout();
  assert.equal(context.getToken(), '');
  assert.equal(storage.state.token, '');
  assert.equal(storage.state.clears, 1);
});

test('a 401 during work clears the persisted session', async () => {
  const storage = makeStorage('token');
  const context = makeContext();
  context.setToken('token');
  const gateway = makeGateway(async () => undefined);
  const restorer = new SessionRestorer(storage, gateway, context);
  await restorer.onUnauthorized();
  assert.equal(context.getToken(), '');
  assert.equal(storage.state.token, '');
});

test('restoring twice with the same token does not duplicate server checks', async () => {
  const storage = makeStorage('stored-token');
  const context = makeContext();
  const gateway = makeGateway(async () => undefined);
  const restorer = new SessionRestorer(storage, gateway, context);
  await restorer.restore();
  const second = await restorer.restore();
  assert.equal(second, 'authenticated');
  assert.equal(gateway.calls.length, 1);
});

test('unavailable secure storage keeps the session unknown instead of logged out', async () => {
  const storage = {
    async read() { throw new Error('device locked'); },
    async write() { throw new Error('device locked'); },
    async clear() { throw new Error('device locked'); }
  };
  const context = makeContext();
  const gateway = makeGateway(async () => undefined);
  const restorer = new SessionRestorer(storage, gateway, context);
  const state = await restorer.restore();
  assert.equal(state, 'unknown');
  assert.equal(gateway.calls.length, 0);
  assert.equal(context.getToken(), '');
});

test('logout surfaces a storage failure instead of claiming the local session was cleared', async () => {
  const storage = {
    async read() { return 'token'; },
    async write() {},
    async clear() { throw new Error('device locked'); }
  };
  const context = makeContext();
  context.setToken('token');
  const gateway = makeGateway(async () => undefined);
  const restorer = new SessionRestorer(storage, gateway, context);
  await assert.rejects(restorer.logout(), /device locked/);
});
