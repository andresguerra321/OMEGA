import { useCallback, useEffect, useRef, useState } from 'react';
import { blockRuntimeApiOrigin, configureRuntimeApiOrigin } from './api.js';
import { getBootstrapStatus, isDesktopApp, retrySelfHostedBootstrap } from './desktopBridge.js';

const PENDING_STATES = new Set(['idle', 'checking', 'starting']);
const CLOUD_CONFIG_ERROR_MSG =
  'Modo Cloud Managed requiere OMEGA_BACKEND_URL con un origen HTTPS válido (por ejemplo, https://api.tu-dominio.com).';

/**
 * Estado del arranque de contenedores de la app de escritorio (Tauri).
 * En web devuelve `null`: ahí el gateway lo sirve el propio despliegue.
 * Al pasar a `ready` emite `omega:backend-ready` para que la UI revalide el gateway
 * sin esperar al siguiente ciclo de telemetría.
 */
export function useDesktopBootstrap({ intervalMs = 2000 } = {}) {
  const [status, setStatus] = useState(null);
  const [retrying, setRetrying] = useState(false);
  const announced = useRef(false);

  const apply = useCallback((next) => {
    if (!next?.state) {
      next = { state: 'error', message: 'No se pudo consultar el inicio de OMEGA. Intenta de nuevo.' };
    }
    const candidateOrigin = String(next.backendUrl || next.backend_url || '').trim();
    const isCloudAction = String(next.action || '').startsWith('cloud_managed');
    if (isCloudAction && next.state !== 'ready') {
      blockRuntimeApiOrigin(next.message || CLOUD_CONFIG_ERROR_MSG);
    } else if (isCloudAction || candidateOrigin) {
      const applied = configureRuntimeApiOrigin(candidateOrigin, { requireHttps: isCloudAction });
      if (!applied && (isCloudAction || next.state === 'ready')) {
        const msg = next.state === 'error' && next.message ? next.message : CLOUD_CONFIG_ERROR_MSG;
        blockRuntimeApiOrigin(msg);
        next = {
          state: 'error',
          action: 'cloud_managed_config_error',
          backendUrl: '',
          message: msg,
        };
      }
    }
    setStatus(next);
    if (next.state === 'ready' && !announced.current) {
      announced.current = true;
      window.dispatchEvent(new Event('omega:backend-ready'));
    } else if (next.state !== 'ready') {
      announced.current = false;
    }
  }, []);

  useEffect(() => {
    if (!isDesktopApp()) return undefined;
    let cancelled = false;
    let timer;
    const tick = async () => {
      let next = null;
      try {
        next = await getBootstrapStatus();
      } catch {
        next = { state: 'error', message: 'No se pudo consultar el inicio de OMEGA. Intenta de nuevo.' };
      }
      if (cancelled) return;
      apply(next);
      // Seguimos consultando: un error puede resolverse al abrir Docker Desktop.
      timer = setTimeout(tick, next?.state === 'ready' ? 15000 : intervalMs);
    };
    void tick();
    return () => {
      cancelled = true;
      clearTimeout(timer);
    };
  }, [apply, intervalMs]);

  const retry = useCallback(async () => {
    setRetrying(true);
    try {
      apply(await retrySelfHostedBootstrap());
    } catch {
      const isCloud = String(status?.action || '').startsWith('cloud_managed');
      apply({
        state: 'error',
        action: status?.action || 'none',
        message: isCloud
          ? 'No se pudo revalidar la configuración Cloud Managed. Verifica OMEGA_BACKEND_URL e intenta de nuevo.'
          : 'No se pudo reiniciar OMEGA. Abre Docker Desktop e intenta de nuevo.',
      });
    } finally {
      setRetrying(false);
    }
  }, [apply, status?.action]);

  return {
    status,
    retry,
    retrying,
    blocking: isDesktopApp() && status?.state !== 'ready',
    pending: isDesktopApp() && (!status || PENDING_STATES.has(status.state)),
    failed: status?.state === 'error',
  };
}
