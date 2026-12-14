import assert from 'node:assert/strict';
import test from 'node:test';
import {
  apiFetch,
  configureRuntimeApiOrigin,
  fetchApiHealth,
  getApiOrigin,
  resetRuntimeApiOriginForTests,
} from './api.js';
import { queryCasePartyConflicts } from './legalApi.js';

test('configureRuntimeApiOrigin enruta Cloud Managed HTTPS para salud y auth sin caer en 127.0.0.1:8080', async () => {
  const originalFetch = globalThis.fetch;
  const calledUrls = [];
  try {
    resetRuntimeApiOriginForTests();
    const configured = configureRuntimeApiOrigin('https://cloud.omega.example/');
    assert.equal(configured, 'https://cloud.omega.example');
    assert.equal(getApiOrigin(), 'https://cloud.omega.example');

    // Rechaza orígenes remotos sin HTTPS, rutas/queries sobrantes, hosts mal formados o credenciales embebidas
    assert.equal(configureRuntimeApiOrigin('http://evil.example:8080'), '');
    assert.equal(configureRuntimeApiOrigin('https://user:pass@cloud.omega.example'), '');
    assert.equal(configureRuntimeApiOrigin('https://[invalid]'), '');
    assert.equal(configureRuntimeApiOrigin('https://cloud.omega.example/api/v1'), '');
    assert.equal(configureRuntimeApiOrigin('https://cloud.omega.example?foo=1'), '');
    assert.equal(configureRuntimeApiOrigin('https://cloud.omega.example:0'), '');
    assert.equal(configureRuntimeApiOrigin('http://127.0.0.1:8080', { requireHttps: true }), '');
    assert.equal(getApiOrigin(), 'https://cloud.omega.example');

    globalThis.fetch = async (url) => {
      calledUrls.push(String(url));
      return new Response(JSON.stringify({ status: 'UP' }), {
        status: 200,
        headers: { 'content-type': 'application/json' },
      });
    };

    const health = await fetchApiHealth({ timeoutMs: 2000 });
    assert.equal(health.status, 'ok');
    await apiFetch('/auth/me', { skipAuth: true, timeoutMs: 2000 });

    assert.deepEqual(calledUrls, [
      'https://cloud.omega.example/actuator/health',
      'https://cloud.omega.example/api/v1/auth/me',
    ]);
  } finally {
    globalThis.fetch = originalFetch;
    resetRuntimeApiOriginForTests();
  }
});

test('apiFetch aplica timeout real cuando el backend no responde y reporta el origen configurado (sin :8080 fijo)', async () => {
  const originalFetch = globalThis.fetch;
  try {
    configureRuntimeApiOrigin('http://127.0.0.1:19235');
    globalThis.fetch = (_url, init) => new Promise((_resolve, reject) => {
      init?.signal?.addEventListener('abort', () => {
        reject(new DOMException('Aborted', 'AbortError'));
      });
    });

    await assert.rejects(
      () => apiFetch('/auth/me', { skipAuth: true, timeoutMs: 40 }),
      (err) => {
        assert.equal(err.isTimeout, true);
        assert.equal(err.isNetworkError, true);
        assert.match(err.message, /127\.0\.0\.1:19235/);
        assert.equal(err.message.includes(':8080'), false);
        return true;
      }
    );
  } finally {
    globalThis.fetch = originalFetch;
    resetRuntimeApiOriginForTests();
  }
});

test('apiFetch aplica timeout real también cuando el servidor envía encabezados 200 pero deja el cuerpo JSON o blob incompleto', async () => {
  const originalFetch = globalThis.fetch;
  try {
    configureRuntimeApiOrigin('https://cloud.omega.example');
    const makeStalledBodyResponse = (contentType) => {
      const stream = new ReadableStream({
        start(controller) {
          controller.enqueue(new TextEncoder().encode('{'));
          // Nunca cierra el stream (cuerpo colgado tras encabezados)
        },
      });
      return new Response(stream, {
        status: 200,
        headers: { 'content-type': contentType },
      });
    };

    globalThis.fetch = async () => makeStalledBodyResponse('application/json');
    const startedJson = Date.now();
    await assert.rejects(
      () => apiFetch('/auth/me', { skipAuth: true, timeoutMs: 60 }),
      (err) => {
        assert.equal(err.isTimeout, true);
        assert.equal(err.isNetworkError, true);
        assert.match(err.message, /cloud\.omega\.example/);
        return true;
      }
    );
    assert.ok(Date.now() - startedJson < 800, 'La lectura JSON colgada debe abortarse dentro del límite');

    globalThis.fetch = async () => makeStalledBodyResponse('application/pdf');
    const startedBlob = Date.now();
    await assert.rejects(
      () => apiFetch('/reports/download', { skipAuth: true, responseType: 'blob', timeoutMs: 60 }),
      (err) => {
        assert.equal(err.isTimeout, true);
        assert.equal(err.isNetworkError, true);
        return true;
      }
    );
    assert.ok(Date.now() - startedBlob < 800, 'La descarga blob colgada debe abortarse dentro del límite');
  } finally {
    globalThis.fetch = originalFetch;
    resetRuntimeApiOriginForTests();
  }
});

test('queryCasePartyConflicts distingue 200 sin coincidencias de errores 429 y 503', async () => {
  const originalFetch = globalThis.fetch;
  try {
    configureRuntimeApiOrigin('https://legal.omega.example');

    // Caso 1: 200 con 0 coincidencias -> lista vacía
    globalThis.fetch = async (url) => {
      if (String(url).endsWith('/auth/csrf')) {
        return new Response(JSON.stringify({ token: 'tok', headerName: 'X-XSRF-TOKEN' }), {
          status: 200,
          headers: { 'content-type': 'application/json' },
        });
      }
      return new Response(JSON.stringify({ totalMatches: 0, restrictedMatches: 0, matches: [] }), {
        status: 200,
        headers: { 'content-type': 'application/json' },
      });
    };
    const clean = await queryCasePartyConflicts({ clientName: 'Empresa Limpia S.A.' });
    assert.deepEqual(clean, []);

    // Caso 2: 429 rate limit -> devuelve grupo marcado failed: true
    globalThis.fetch = async (url) => {
      if (String(url).endsWith('/auth/csrf')) {
        return new Response(JSON.stringify({ token: 'tok', headerName: 'X-XSRF-TOKEN' }), {
          status: 200,
          headers: { 'content-type': 'application/json' },
        });
      }
      return new Response(JSON.stringify({ detail: 'Demasiadas consultas' }), {
        status: 429,
        headers: { 'content-type': 'application/json' },
      });
    };
    const limited = await queryCasePartyConflicts({ clientName: 'Empresa Limpia S.A.' });
    assert.equal(limited.length, 1);
    assert.equal(limited[0].failed, true);
    assert.equal(limited[0].status, 429);
    assert.match(limited[0].errorMessage, /Límite temporal/i);

    // Caso 3: 503 servicio no disponible -> devuelve grupo marcado failed: true
    globalThis.fetch = async (url) => {
      if (String(url).endsWith('/auth/csrf')) {
        return new Response(JSON.stringify({ token: 'tok', headerName: 'X-XSRF-TOKEN' }), {
          status: 200,
          headers: { 'content-type': 'application/json' },
        });
      }
      return new Response(JSON.stringify({ detail: 'Servicio no disponible' }), {
        status: 503,
        headers: { 'content-type': 'application/json' },
      });
    };
    const unavailable = await queryCasePartyConflicts({ counterpartyName: 'Contraparte Demo' });
    assert.equal(unavailable.length, 1);
    assert.equal(unavailable[0].failed, true);
    assert.equal(unavailable[0].status, 503);
    assert.match(unavailable[0].errorMessage, /No se pudo completar la verificación automática/i);
  } finally {
    globalThis.fetch = originalFetch;
    resetRuntimeApiOriginForTests();
  }
});
