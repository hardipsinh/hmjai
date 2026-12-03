import assert from 'node:assert/strict';
import test from 'node:test';
import { createApiSession } from './api-session.mjs';

function json(value, status = 200, cookie) {
  return new Response(JSON.stringify(value), {
    status, headers: { 'Content-Type': 'application/json', ...(cookie ? { 'Set-Cookie': cookie } : {}) },
  });
}

test('guest keeps rotated cookie and refreshes CSRF before POST and DELETE', async () => {
  const calls = [];
  const replies = [
    json({ token: 'before', headerName: 'X-CSRF-TOKEN' }, 200, 'JSESSIONID=initial; Path=/; HttpOnly'),
    json({ role: 'USER', guest: true }, 201, 'JSESSIONID=signed-in; Path=/; HttpOnly'),
    json({ token: 'after', headerName: 'X-CSRF-TOKEN' }),
    json({ output: 'ok' }),
    json({ token: 'delete-token', headerName: 'X-CSRF-TOKEN' }),
    new Response(null, { status: 204 }),
    json({ code: 'NOT_FOUND' }, 404),
  ];
  const session = await createApiSession({ env: {}, fetchImpl: async (url, options) => {
    calls.push({ path: new URL(url).pathname, ...options, headers: new Headers(options.headers) });
    assert.ok(replies.length, 'unexpected request');
    return replies.shift();
  } });
  assert.deepEqual(await (await session.request('/api/v1/ask', { method: 'POST', body: '{}' })).json(), { output: 'ok' });
  await session.request('/api/v1/requests/request-id', { method: 'DELETE' });
  assert.equal((await session.request('/api/v1/conversations/missing/messages', { expectedStatuses: [404] })).status, 404);
  assert.deepEqual(calls.map(call => call.path), ['/api/v1/auth/csrf', '/api/v1/auth/guest', '/api/v1/auth/csrf', '/api/v1/ask', '/api/v1/auth/csrf', '/api/v1/requests/request-id', '/api/v1/conversations/missing/messages']);
  assert.equal(calls[1].headers.get('cookie'), 'JSESSIONID=initial');
  assert.equal(calls[1].headers.get('X-CSRF-TOKEN'), 'before');
  assert.equal(calls[2].headers.get('cookie'), 'JSESSIONID=signed-in');
  assert.equal(calls[3].headers.get('X-CSRF-TOKEN'), 'after');
  assert.equal(calls[5].headers.get('X-CSRF-TOKEN'), 'delete-token');
  assert.ok(calls.every(call => call.redirect === 'manual'));
});

test('admin requires explicit environment credentials before making any request', async () => {
  let calls = 0;
  for (const env of [{}, { HMJAI_ADMIN_USERNAME: 'admin' }, { HMJAI_ADMIN_PASSWORD: 'password' }]) {
    await assert.rejects(createApiSession({ requireAdmin: true, env, fetchImpl: async () => { calls++; } }), /HMJAI_ADMIN_USERNAME.*HMJAI_ADMIN_PASSWORD/);
  }
  assert.equal(calls, 0);
});

test('admin logs in with explicit credentials and rejects a non-admin actor', async () => {
  let index = 0;
  await assert.rejects(createApiSession({ requireAdmin: true,
    env: { HMJAI_ADMIN_USERNAME: 'operator', HMJAI_ADMIN_PASSWORD: 'test-password' },
    fetchImpl: async (url, options) => {
      if (index++ === 0) return json({ token: 'csrf', headerName: 'X-CSRF-TOKEN' });
      assert.equal(new URL(url).pathname, '/api/v1/auth/login');
      assert.deepEqual(JSON.parse(options.body), { username: 'operator', password: 'test-password' });
      return json({ role: 'USER', guest: false });
    },
  }), /administrator/i);
});

test('rejects unsafe base URLs without making requests', async () => {
  for (const baseUrl of ['https://localhost:8080', 'http://example.com', 'http://localhost:8080/api', 'http://user:password@localhost:8080', 'http://localhost:8080/?secret=x', 'http://localhost:8080/#x']) {
    await assert.rejects(createApiSession({ baseUrl, env: {}, fetchImpl: () => assert.fail('must not fetch') }), /loopback HTTP/);
  }
});

test('redirects and HTTP failures never expose response bodies or follow a redirect', async () => {
  for (const status of [302, 401, 403]) {
    let calls = 0;
    await assert.rejects(createApiSession({ env: {}, fetchImpl: async (_url, options) => {
      calls++;
      assert.equal(options.redirect, 'manual');
      return new Response('secret-password cookie csrf-token', { status, headers: { Location: 'http://example.com' } });
    } }), error => error.status === status && !/secret-password|cookie|csrf-token|example.com/.test(error.message));
    assert.equal(calls, 1);
  }
});

test('invalid CSRF response prevents the mutation and hides supplied data', async () => {
  let calls = 0;
  await assert.rejects(createApiSession({ env: {}, fetchImpl: async () => {
    calls++;
    return json({ token: '', headerName: 'secret-value' });
  } }), /Invalid CSRF response/);
  assert.equal(calls, 1);
});

test('network failures do not expose errors that contain credentials', async () => {
  await assert.rejects(createApiSession({ env: {}, fetchImpl: async () => { throw new Error('secret-password'); } }), error => /Network request failed/.test(error.message) && !error.message.includes('secret-password'));
});

test('admin can read config with its authenticated cookie and no extra CSRF fetch', async () => {
  const paths = [];
  const session = await createApiSession({ baseUrl: 'http://[::1]:8080', requireAdmin: true,
    env: { HMJAI_ADMIN_USERNAME: 'operator', HMJAI_ADMIN_PASSWORD: 'test-password' },
    fetchImpl: async (url, options) => {
      paths.push(new URL(url).pathname);
      if (paths.length === 1) return json({ token: 'initial', headerName: 'X-CSRF-TOKEN' }, 200, 'JSESSIONID=initial; Path=/');
      if (paths.length === 2) return json({ role: 'ADMIN', guest: false }, 200, 'JSESSIONID=admin; Path=/; HttpOnly');
      assert.equal(new Headers(options.headers).get('cookie'), 'JSESSIONID=admin');
      return json({ runtime: { state: 'READY', runtimeMode: 'EMBEDDED' } });
    },
  });
  assert.equal((await (await session.request('/api/v1/admin/config')).json()).runtime.state, 'READY');
  assert.deepEqual(paths, ['/api/v1/auth/csrf', '/api/v1/auth/login', '/api/v1/admin/config']);
});

test('expired authenticated session stops writes before sending a generation request', async () => {
  const paths = [];
  const session = await createApiSession({ env: {}, fetchImpl: async url => {
    paths.push(new URL(url).pathname);
    if (paths.length === 1) return json({ token: 'before', headerName: 'X-CSRF-TOKEN' });
    if (paths.length === 2) return json({ role: 'USER', guest: true }, 201);
    return json({ message: 'private-response-body' }, 403);
  } });
  await assert.rejects(session.request('/api/v1/ask', { method: 'POST', body: '{}' }), error => error.status === 403 && !error.message.includes('private-response-body'));
  assert.deepEqual(paths, ['/api/v1/auth/csrf', '/api/v1/auth/guest', '/api/v1/auth/csrf']);
});

test('session refuses paths that could send its cookie outside the local API', async () => {
  let calls = 0;
  const session = await createApiSession({ env: {}, fetchImpl: async () => {
    calls++;
    return calls === 1 ? json({ token: 'before', headerName: 'X-CSRF-TOKEN' }) : json({ role: 'USER', guest: true }, 201);
  } });
  for (const path of ['http://example.com/api/v1/ask', '//example.com/api/v1/ask', '/api/v1/../../../elsewhere', '/api/v1/\\example.com']) {
    await assert.rejects(session.request(path), /API-relative path/);
  }
  assert.equal(calls, 2);
});
