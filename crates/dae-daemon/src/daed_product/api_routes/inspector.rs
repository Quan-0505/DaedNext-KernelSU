use super::*;
use dae_resident_dataplane::facade::{observation_snapshot, routing_preview};
pub(super) fn route(app: &AppState, request: &HttpRequest, path: &str) -> Option<HttpResponse> {
    if !path.starts_with("/inspector/") {
        return None;
    }
    let result = (|| -> Result<Value, String> {
        match (request.method.as_str(), path) {
            ("GET", "/inspector/capabilities") => Ok(
                json!({"schemaVersion":1,"resources":{"routingTrace":{"available":true,"scope":"saved-config-preview"},"connections":{"available":true,"mode":"active-tcp-and-recent-events","close":false},"dnsQuery":{"available":true,"requiresRuntime":true},"dnsEvents":{"available":true},"configValidation":{"available":true},"configHistory":{"available":true,"atomicVersionCheck":true},"nodeBatch":{"available":true}},"observation":{"retention":256,"leaseSeconds":20,"persistent":false}}),
            ),
            ("GET", "/inspector/connections") => {
                let mut v = observation_snapshot(true, false);
                let handle = app.runtime.inspector_handle();
                v["runtimeRunning"] = json!(handle.is_some());
                v["activeTcp"] = handle
                    .map(|h| h.inspector_connections())
                    .unwrap_or(json!({"items":[],"total":0}));
                Ok(v)
            }
            ("GET", "/inspector/dns/events") => Ok(observation_snapshot(true, true)),
            ("POST", "/inspector/routing/trace") => {
                let input = json_body(request)?;
                let preview =
                    materialize_runtime(&app.state, None, true).map_err(|e| e.to_string())?;
                let config = build_runtime_config_from_content(
                    preview["content"].as_str().ok_or("missing config")?,
                )
                .map_err(|e| e.to_string())?;
                routing_preview(
                    &config,
                    &input,
                    vec![
                        app.geodata_paths.read_directory(GeodataKind::Geoip),
                        app.geodata_paths.read_directory(GeodataKind::Geosite),
                    ],
                )
            }
            ("POST", "/inspector/config/validate") => {
                let body = json_body(request)?;
                let text = body["content"].as_str().ok_or("content required")?;
                if text.len() > 1024 * 1024 {
                    return Err("configuration too large".into());
                }
                let error = build_runtime_config_from_content(text)
                    .err()
                    .map(|e| e.to_string());
                let diagnostic=error.as_ref().map(|e|{let position=regex::Regex::new(r"line (\d+):(\d+)").unwrap().captures(e);json!({"message":e,"line":position.as_ref().and_then(|c|c[1].parse::<usize>().ok()),"column":position.as_ref().and_then(|c|c[2].parse::<usize>().ok()).map(|n|n+1)})});
                Ok(json!({"valid":error.is_none(),"diagnostic":diagnostic,"applied":false}))
            }
            ("POST", "/inspector/dns/query") => inspector_dns_query(app, request),
            _ => return Err("unsupported inspector operation".into()),
        }
    })();
    Some(match result {
        Ok(value) => HttpResponse::json(200, value),
        Err(error) => HttpResponse::json(400, json!({"error":error})),
    })
}
