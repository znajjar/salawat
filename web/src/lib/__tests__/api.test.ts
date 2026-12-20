import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiClient, ApiError } from '../api';

function createStrictWebIdlFetch(
  handler: (input: RequestInfo | URL, init?: RequestInit) => Promise<Response>
): typeof fetch {
  return function strictFetch(
    this: unknown,
    input: RequestInfo | URL,
    init?: RequestInit
  ): Promise<Response> {
    if (this !== undefined && this !== globalThis) {
      throw new TypeError("Failed to execute 'fetch' on 'Window': Illegal invocation");
    }
    return handler(input, init);
  } as typeof fetch;
}

describe('ApiClient transport & response validation', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('rejects 200 OK HTML SPA fallback responses with ApiError instead of returning {}', async () => {
    const htmlFallback = '<!doctype html><html><body><div id="root"></div></body></html>';

    // With explicit text/html Content-Type
    const htmlFetch = vi.fn(
      async () =>
        new Response(htmlFallback, {
          status: 200,
          headers: { 'Content-Type': 'text/html; charset=utf-8' },
        })
    );
    const apiHtml = new ApiClient({
      baseUrl: '',
      getToken: () => null,
      fetchImpl: htmlFetch as typeof fetch,
    });

    await expect(apiHtml.getConfig()).rejects.toSatisfy((err: unknown) => {
      expect(err).toBeInstanceOf(ApiError);
      expect((err as ApiError).status).toBe(200);
      expect((err as ApiError).message).toMatch(/HTML|non-JSON/i);
      return true;
    });

    // Without text/html header (malformed non-JSON body on 200 OK)
    const malformedFetch = vi.fn(
      async () =>
        new Response(htmlFallback, {
          status: 200,
          headers: { 'Content-Type': 'text/plain' },
        })
    );
    const apiMalformed = new ApiClient({
      baseUrl: '',
      getToken: () => null,
      fetchImpl: malformedFetch as typeof fetch,
    });

    await expect(apiMalformed.getConfig()).rejects.toSatisfy((err: unknown) => {
      expect(err).toBeInstanceOf(ApiError);
      expect((err as ApiError).status).toBe(200);
      expect((err as ApiError).message).toMatch(/non-JSON/i);
      return true;
    });
  });

  it('rejects 200 OK HTML SPA fallback even after a 401 token refresh retry', async () => {
    let calls = 0;
    const fetchMock = vi.fn(async () => {
      calls += 1;
      if (calls === 1) {
        return new Response(JSON.stringify({ error: 'expired' }), {
          status: 401,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      return new Response('<!doctype html><html>SPA fallback</html>', {
        status: 200,
        headers: { 'Content-Type': 'text/html' },
      });
    });

    const onUnauthorized = vi.fn();
    const api = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => 'old-token',
      refreshToken: async () => 'new-token',
      onUnauthorized,
      fetchImpl: fetchMock as typeof fetch,
    });

    await expect(api.getMe()).rejects.toSatisfy((err: unknown) => {
      expect(err).toBeInstanceOf(ApiError);
      expect((err as ApiError).status).toBe(200);
      return true;
    });
    expect(onUnauthorized).not.toHaveBeenCalled();
  });

  it('still allows 204 No Content and genuinely empty 200 OK responses', async () => {
    const fetch204 = vi.fn(async () => new Response(null, { status: 204 }));
    const api204 = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => 'tok',
      fetchImpl: fetch204 as typeof fetch,
    });
    expect(await api204.deleteLog('log-1')).toEqual({});

    const fetchEmpty200 = vi.fn(async () => new Response('', { status: 200 }));
    const apiEmpty200 = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => 'tok',
      fetchImpl: fetchEmpty200 as typeof fetch,
    });
    expect(await apiEmpty200.deleteLog('log-2')).toEqual({});
  });

  it('invokes fetch without WebIDL Illegal invocation for both global default and injected fetchImpl', async () => {
    const strictGlobal = createStrictWebIdlFetch(async () =>
      new Response(JSON.stringify({ status: 'ok' }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    );
    vi.stubGlobal('fetch', strictGlobal);

    const apiGlobal = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => null,
    });
    expect(await apiGlobal.getHealth()).toEqual({ status: 'ok' });

    const strictInjected = createStrictWebIdlFetch(async () =>
      new Response(JSON.stringify({ status: 'ok' }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    );
    const apiInjected = new ApiClient({
      baseUrl: 'https://api.example.com',
      getToken: () => null,
      fetchImpl: strictInjected,
    });
    expect(await apiInjected.getHealth()).toEqual({ status: 'ok' });
  });
});
