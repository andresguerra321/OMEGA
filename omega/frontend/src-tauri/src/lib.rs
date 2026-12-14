mod billing_checkout;
mod google_browser;
mod desktop_config;
mod docker_bootstrap;
mod env_loader;
mod pdf_vault_index;
mod usb_bridge;

use desktop_config::{
    apply_payload_and_save, build_summary, load_desktop_config, DesktopConfigSummary,
    SaveDesktopConfigPayload,
};
use docker_bootstrap::{
    load_or_create_secrets, reapply_gateway_services, run_self_hosted_bootstrap, BootstrapStatus,
    SharedBootstrapState,
};
use pdf_vault_index::{
    load_index, register_pdf_source, resolve_pdf_source, LocalPdfSourceRecord, ResolvedPdfSource,
};
use usb_bridge::{
    check_adb_status, check_ios_status, collect_device_snapshot, collect_ios_snapshot,
    harden_private_dns, install_ios_connector, install_portable_adb, open_ios_prerequisite, pick_adb_binary, pick_ios_backup_dir,
    read_ios_backup_artifacts, read_ios_backup_manifest,
};
use serde::Serialize;
use serde_json::Value;
use std::sync::{Arc, Mutex};
use std::thread;
use tauri::{Manager, State};
use tauri_plugin_shell::ShellExt;

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DesktopRuntimeInfo {
    pub runtime: &'static str,
    pub version: &'static str,
    pub platform: &'static str,
    pub arch: &'static str,
    pub deployment_mode: String,
    pub requires_docker: bool,
}

fn resolve_deployment_mode() -> String {
    let backend_url = std::env::var("OMEGA_BACKEND_URL").unwrap_or_default();
    let has_https_cloud = backend_url.trim().to_ascii_lowercase().starts_with("https://");
    std::env::var("OMEGA_DEPLOYMENT_MODE")
        .ok()
        .map(|v| v.trim().to_ascii_uppercase())
        .filter(|v| v == "CLOUD_MANAGED" || v == "SELF_HOSTED")
        .unwrap_or_else(|| {
            if has_https_cloud {
                "CLOUD_MANAGED".to_string()
            } else {
                "SELF_HOSTED".to_string()
            }
        })
}

#[tauri::command]
fn get_desktop_runtime_info() -> DesktopRuntimeInfo {
    let mode = resolve_deployment_mode();
    let requires_docker = mode == "SELF_HOSTED";

    DesktopRuntimeInfo {
        runtime: "tauri-v2",
        version: env!("CARGO_PKG_VERSION"),
        platform: std::env::consts::OS,
        arch: std::env::consts::ARCH,
        deployment_mode: mode,
        requires_docker,
    }
}

#[tauri::command]
fn get_bootstrap_status(state: State<'_, SharedBootstrapState>) -> BootstrapStatus {
    state
        .lock()
        .map(|g| g.clone())
        .unwrap_or_default()
}

fn normalize_cloud_backend_origin(raw: &str) -> Option<String> {
    let trimmed = raw.trim().trim_end_matches('/');
    if trimmed.len() <= "https://".len() {
        return None;
    }
    let (scheme, authority) = trimmed.split_at("https://".len());
    if !scheme.eq_ignore_ascii_case("https://") {
        return None;
    }
    if authority.is_empty()
        || authority.contains('/')
        || authority.contains('?')
        || authority.contains('#')
        || authority.contains('@')
        || authority.chars().any(|c| c.is_whitespace() || c.is_control())
    {
        return None;
    }
    let host_ok = if authority.starts_with('[') {
        if let Some(end_bracket) = authority.find(']') {
            let host_inner = &authority[1..end_bracket];
            let rest = &authority[end_bracket + 1..];
            let port_ok = rest.is_empty()
                || (rest.starts_with(':')
                    && rest[1..].parse::<u16>().map(|p| p > 0).unwrap_or(false));
            !host_inner.is_empty() && port_ok
        } else {
            false
        }
    } else if let Some((host, port_str)) = authority.rsplit_once(':') {
        !host.is_empty()
            && !host.contains(':')
            && port_str.parse::<u16>().map(|p| p > 0).unwrap_or(false)
    } else {
        !authority.is_empty()
    };
    if !host_ok {
        return None;
    }
    Some(format!("https://{authority}"))
}

fn build_cloud_managed_status_from_url(raw_url: &str) -> BootstrapStatus {
    match normalize_cloud_backend_origin(raw_url) {
        Some(origin) => BootstrapStatus {
            state: "ready".to_string(),
            action: "cloud_managed".to_string(),
            backend_url: origin,
            message: "Modo Cloud Managed activo (sin Docker local).".to_string(),
            compose_file: None,
        },
        None => BootstrapStatus {
            state: "error".to_string(),
            action: "cloud_managed_config_error".to_string(),
            backend_url: String::new(),
            message: "Modo Cloud Managed requiere OMEGA_BACKEND_URL con un origen HTTPS válido (por ejemplo, https://api.tu-dominio.com).".to_string(),
            compose_file: None,
        },
    }
}

fn build_cloud_managed_status() -> BootstrapStatus {
    let backend_url = std::env::var("OMEGA_BACKEND_URL").unwrap_or_default();
    build_cloud_managed_status_from_url(&backend_url)
}

#[tauri::command]
fn retry_self_hosted_bootstrap(
    app: tauri::AppHandle,
    state: State<'_, SharedBootstrapState>,
) -> BootstrapStatus {
    if resolve_deployment_mode() == "CLOUD_MANAGED" {
        let next = build_cloud_managed_status();
        if let Ok(mut g) = state.lock() {
            *g = next.clone();
        }
        return next;
    }
    let shared = state.inner().clone();
    // Evita lanzar dos `docker compose up` simultáneos si el usuario pulsa Reintentar varias veces.
    let busy = shared
        .lock()
        .map(|g| g.state == "checking" || g.state == "starting")
        .unwrap_or(false);
    if !busy {
        let resource_dir = app.path().resource_dir().ok();
        let app_data_dir = app.path().app_data_dir().ok();
        thread::spawn(move || {
            run_self_hosted_bootstrap(shared, resource_dir, app_data_dir);
        });
    }
    state.lock().map(|g| g.clone()).unwrap_or_default()
}

#[tauri::command]
async fn collect_host_telemetry_snapshot(app: tauri::AppHandle) -> Result<Value, String> {
    let sidecar = app
        .shell()
        .sidecar("omega-sensor")
        .map_err(|e| format!("No se pudo inicializar el sidecar omega-sensor: {e}"))?
        .args(["--once"]);

    let output = sidecar
        .output()
        .await
        .map_err(|e| format!("Fallo ejecutando omega-sensor: {e}"))?;

    if !output.status.success() {
        let stderr = String::from_utf8_lossy(&output.stderr);
        return Err(format!("omega-sensor devolvió error: {stderr}"));
    }

    let stdout = String::from_utf8_lossy(&output.stdout);
    serde_json::from_str::<Value>(stdout.trim())
        .map_err(|e| format!("Telemetría JSON inválida de omega-sensor: {e}"))
}

#[tauri::command]
fn get_desktop_runtime_config(app: tauri::AppHandle) -> Result<serde_json::Value, String> {
    let dir = app
        .path()
        .app_data_dir()
        .map_err(|e| format!("No se pudo resolver app_data_dir: {e}"))?;
    let cfg = load_desktop_config(&dir);
    let summary: DesktopConfigSummary = build_summary(&cfg);
    Ok(serde_json::json!({
        "ok": true,
        "config": summary
    }))
}

#[tauri::command]
async fn save_desktop_runtime_config(
    app: tauri::AppHandle,
    state: State<'_, SharedBootstrapState>,
    payload: SaveDesktopConfigPayload,
) -> Result<serde_json::Value, String> {
    let dir = app
        .path()
        .app_data_dir()
        .map_err(|e| format!("No se pudo resolver app_data_dir: {e}"))?;
    let resource_dir = app.path().resource_dir().ok();
    let shared = state.inner().clone();

    let saved = apply_payload_and_save(&dir, &payload)?;
    let summary = build_summary(&saved);

    if resolve_deployment_mode() == "SELF_HOSTED" {
        let reapply_res = tauri::async_runtime::spawn_blocking(move || {
            reapply_gateway_services(shared, resource_dir, &dir)
        })
        .await
        .map_err(|e| format!("Fallo interno recargando contenedores: {e}"))?;

        if let Err(err) = reapply_res {
            return Ok(serde_json::json!({
                "ok": false,
                "config": summary,
                "error": err
            }));
        }
    }

    Ok(serde_json::json!({
        "ok": true,
        "config": summary
    }))
}

#[tauri::command]
fn register_local_pdf_source(
    app: tauri::AppHandle,
    document_id: String,
    sha256: String,
    local_path: String,
) -> Result<LocalPdfSourceRecord, String> {
    let dir = app
        .path()
        .app_data_dir()
        .map_err(|e| format!("No se pudo resolver app_data_dir: {e}"))?;
    register_pdf_source(&dir, document_id, sha256, local_path)
}

#[tauri::command]
fn resolve_local_pdf_source(
    app: tauri::AppHandle,
    document_id: String,
    sha256: String,
    page: Option<u32>,
) -> Result<ResolvedPdfSource, String> {
    let dir = app
        .path()
        .app_data_dir()
        .map_err(|e| format!("No se pudo resolver app_data_dir: {e}"))?;
    Ok(resolve_pdf_source(&dir, &document_id, &sha256, page))
}

#[tauri::command]
fn list_local_pdf_sources(app: tauri::AppHandle) -> Result<Vec<LocalPdfSourceRecord>, String> {
    let dir = app
        .path()
        .app_data_dir()
        .map_err(|e| format!("No se pudo resolver app_data_dir: {e}"))?;
    Ok(load_index(&dir).into_values().collect())
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let bootstrap_state: SharedBootstrapState = Arc::new(Mutex::new(BootstrapStatus::default()));
    let sensor_daemon: Arc<Mutex<Option<tauri_plugin_shell::process::CommandChild>>> =
        Arc::new(Mutex::new(None));
    let sensor_for_exit = sensor_daemon.clone();

    let app = tauri::Builder::default()
        .manage(bootstrap_state.clone())
        .plugin(tauri_plugin_shell::init())
        .setup(move |app| {
            let mode = resolve_deployment_mode();
            if mode == "CLOUD_MANAGED" {
                let next = build_cloud_managed_status();
                if let Ok(mut s) = bootstrap_state.lock() {
                    *s = next;
                }
            } else {
                if let Ok(data_dir) = app.path().app_data_dir() {
                    if let Ok(secrets) = load_or_create_secrets(&data_dir) {
                        let bind_addr = if cfg!(target_os = "linux") {
                            "0.0.0.0:18791"
                        } else {
                            "127.0.0.1:18791"
                        };
                        if let Ok(sidecar) = app
                            .shell()
                            .sidecar("omega-sensor")
                            .map(|cmd| cmd.args(["--serve", bind_addr]))
                        {
                            if let Ok((_rx, mut child)) = sidecar.spawn() {
                                let _ = child.write(
                                    format!("{}\n", secrets.internal_service_token).as_bytes(),
                                );
                                if let Ok(mut guard) = sensor_daemon.lock() {
                                    *guard = Some(child);
                                }
                            }
                        }
                    }
                }
                // Auto-orquestación Docker en segundo plano al abrir la app
                let shared = bootstrap_state.clone();
                let resource_dir = app.path().resource_dir().ok();
                let app_data_dir = app.path().app_data_dir().ok();
                thread::spawn(move || {
                    run_self_hosted_bootstrap(shared, resource_dir, app_data_dir);
                });
            }
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            billing_checkout::open_billing_checkout,
            google_browser::open_google_authorization,
            get_desktop_runtime_info,
            get_bootstrap_status,
            retry_self_hosted_bootstrap,
            collect_host_telemetry_snapshot,
            register_local_pdf_source,
            resolve_local_pdf_source,
            list_local_pdf_sources,
            get_desktop_runtime_config,
            save_desktop_runtime_config,
            check_adb_status,
            pick_adb_binary,
            install_portable_adb,
            install_ios_connector,
            open_ios_prerequisite,
            collect_device_snapshot,
            harden_private_dns,
            check_ios_status,
            collect_ios_snapshot,
            pick_ios_backup_dir,
            read_ios_backup_manifest,
            read_ios_backup_artifacts
        ])
        .build(tauri::generate_context!())
        .expect("error while building OMEGA Tauri v2 application");

    app.run(move |_app_handle, event| {
        if matches!(event, tauri::RunEvent::Exit) {
            if let Ok(mut guard) = sensor_for_exit.lock() {
                if let Some(child) = guard.take() {
                    let _ = child.kill();
                }
            }
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cloud_managed_url_validation_accepts_valid_https_origins_and_rejects_unsafe_values() {
        assert_eq!(
            normalize_cloud_backend_origin("https://cloud.omega.example/"),
            Some("https://cloud.omega.example".to_string())
        );
        assert_eq!(
            normalize_cloud_backend_origin("HTTPS://api.omega.example:8443///"),
            Some("https://api.omega.example:8443".to_string())
        );
        assert_eq!(normalize_cloud_backend_origin(""), None);
        assert_eq!(normalize_cloud_backend_origin("https://"), None);
        assert_eq!(normalize_cloud_backend_origin("http://cloud.omega.example"), None);
        assert_eq!(normalize_cloud_backend_origin("https://user:pass@cloud.omega.example"), None);
        assert_eq!(normalize_cloud_backend_origin("https://cloud.omega.example/api/v1"), None);
        assert_eq!(normalize_cloud_backend_origin("https://cloud.omega.example:0"), None);
        assert_eq!(normalize_cloud_backend_origin("https://cloud.omega.example:99999"), None);

        let err_status = build_cloud_managed_status_from_url("http://insecure.example");
        assert_eq!(err_status.state, "error");
        assert_eq!(err_status.action, "cloud_managed_config_error");
        assert!(err_status.backend_url.is_empty());

        let ok_status = build_cloud_managed_status_from_url("https://cloud.omega.example/");
        assert_eq!(ok_status.state, "ready");
        assert_eq!(ok_status.action, "cloud_managed");
        assert_eq!(ok_status.backend_url, "https://cloud.omega.example");
    }
}
