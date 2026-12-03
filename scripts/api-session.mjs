// Node fetch has no cookie jar. Keep the server's session cookie private to this
// loopback origin, including the replacement issued when signing in.
export async function createApiSession({
  baseUrl, requireAdmin = false, env = process.env, fetchImpl = globalThis.fetch,
} = {}) {
  let base;
  try { base = new URL(baseUrl ?? env.HMJAI_BASE_URL ?? 'http://127.0.0.1:8080'); } catch { /* Validate below. */ }
  if (!base || base.protocol !== 'http:' || !['127.0.0.1', 'localhost', '[::1]'].includes(base.hostname)
      || base.pathname !== '/' || base.username || base.password || base.search || base.hash) {
    throw new Error('Demo API tools require a loopback HTTP base URL without credentials, path, query, or fragment.');
  }
  if (requireAdmin && (!env.HMJAI_ADMIN_USERNAME || !env.HMJAI_ADMIN_PASSWORD)) {
    throw new Error('Set HMJAI_ADMIN_USERNAME and HMJAI_ADMIN_PASSWORD to an administrator account before running this tool.');
  }
  let sessionCookie;

  async function send(path, options = {}) {
    const url = new URL(path, base);
    if (!path.startsWith('/api/v1/') || path.includes('\\') || url.origin !== base.origin || !url.pathname.startsWith('/api/v1/')) {
      throw new Error('Expected an API-relative path under /api/v1/.');
    }
    const headers = new Headers(options.headers);
    headers.delete('Cookie');
    if (sessionCookie) headers.set('Cookie', sessionCookie);
    let response;
    try {
      response = await fetchImpl(url.href, { ...options, headers, redirect: 'manual' });
    } catch {
      // Never echo request credentials, cookie values, tokens or arbitrary server bodies.
      throw new Error('Network request failed while contacting the loopback API.');
    }
    for (const cookie of response.headers.getSetCookie()) {
      const pair = cookie.split(';', 1)[0];
      if (pair.startsWith('JSESSIONID=')) {
        sessionCookie = /;\s*Max-Age=0(?:;|$)/i.test(cookie) || pair === 'JSESSIONID=' ? undefined : pair;
      }
    }
    if (response.status >= 300 && response.status < 400) {
      throw Object.assign(new Error(`API redirect rejected (HTTP ${response.status}).`), { status: response.status });
    }
    return response;
  }

  function check(response, expectedStatuses = []) {
    if (!response.ok && !expectedStatuses.includes(response.status)) {
      throw Object.assign(new Error(`API request failed (HTTP ${response.status}).`), { status: response.status });
    }
    return response;
  }

  async function request(path, { expectedStatuses = [], ...options } = {}) {
    const method = (options.method ?? 'GET').toUpperCase();
    const headers = new Headers(options.headers);
    if (!['GET', 'HEAD', 'OPTIONS'].includes(method)) {
      const response = check(await send('/api/v1/auth/csrf', { signal: options.signal }));
      let csrf;
      try { csrf = await response.json(); } catch { throw new Error('Invalid CSRF response.'); }
      if (typeof csrf?.token !== 'string' || !csrf.token || typeof csrf.headerName !== 'string'
          || !/^X-[A-Za-z0-9-]+$/i.test(csrf.headerName) || /[\r\n]/.test(csrf.token)) {
        throw new Error('Invalid CSRF response.');
      }
      headers.set(csrf.headerName, csrf.token);
    }
    return check(await send(path, { ...options, method, headers }), expectedStatuses);
  }

  const response = await request(`/api/v1/auth/${requireAdmin ? 'login' : 'guest'}`, {
    method: 'POST',
    ...(requireAdmin ? {
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username: env.HMJAI_ADMIN_USERNAME, password: env.HMJAI_ADMIN_PASSWORD }),
    } : {}),
  });
  let actor;
  try { actor = await response.json(); } catch { throw new Error('Invalid sign-in response.'); }
  if (requireAdmin && actor?.role !== 'ADMIN') throw new Error('An administrator account is required.');
  return { request };
}
