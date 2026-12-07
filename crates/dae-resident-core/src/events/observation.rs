//! Opt-in memory-only observations; never change the persistent logging policy.
use serde_json::{Value, json};
use std::collections::VecDeque;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Mutex, OnceLock};
static UNTIL: AtomicU64 = AtomicU64::new(0);
static SEQUENCE: AtomicU64 = AtomicU64::new(0);
static RING: OnceLock<Mutex<VecDeque<Value>>> = OnceLock::new();
fn now() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap_or_default()
        .as_secs()
}
pub fn interested(name: &str) -> bool {
    UNTIL.load(Ordering::Relaxed) > now()
        && matches!(
            name,
            "tcp_route_chosen"
                | "tcp_connection_finished"
                | "tcp_connection_failed"
                | "tcp_connection_blocked"
                | "udp_route_chosen"
                | "udp_session_started"
                | "udp_session_stopped"
                | "dns_query_completed"
        )
}
pub fn record(value: &Value) {
    let name = value["event"].as_str().unwrap_or("");
    if !interested(name) {
        return;
    }
    let mut out = serde_json::Map::new();
    // No arbitrary backend messages, credentials, node links or payloads.
    for key in [
        "event",
        "peer",
        "original_dst",
        "sniffed_domain",
        "outbound_kind",
        "outbound",
        "policy",
        "dialer",
        "final_mark",
        "qname",
        "qtype",
        "cache",
        "request_routing",
        "response_routing",
        "upstream",
        "rcode",
        "total_ms",
        "bytes_client_to_proxy",
        "bytes_proxy_to_client",
        "network",
    ] {
        if let Some(v) = value.get(key) {
            if v.is_number() || v.is_boolean() {
                out.insert(key.into(), v.clone());
            } else if let Some(t) = v.as_str() {
                out.insert(key.into(), json!(t.chars().take(256).collect::<String>()));
            }
        }
    }
    out.insert(
        "id".into(),
        json!(SEQUENCE.fetch_add(1, Ordering::Relaxed) + 1),
    );
    out.insert("observedAt".into(), json!(now()));
    let mut ring = RING
        .get_or_init(|| Mutex::new(VecDeque::new()))
        .lock()
        .unwrap_or_else(|e| e.into_inner());
    ring.push_back(Value::Object(out));
    while ring.len() > 256 {
        ring.pop_front();
    }
}
pub fn snapshot(lease: bool, dns: bool) -> Value {
    if lease {
        UNTIL.store(now() + 20, Ordering::Relaxed);
    }
    let ring = RING
        .get_or_init(|| Mutex::new(VecDeque::new()))
        .lock()
        .unwrap_or_else(|e| e.into_inner());
    let items: Vec<_> = ring
        .iter()
        .rev()
        .filter(|v| (v["event"] == "dns_query_completed") == dns)
        .take(128)
        .cloned()
        .collect();
    json!({"items":items,"mode":"recent-events","capacity":256,"leaseSeconds":20,"enabled":UNTIL.load(Ordering::Relaxed)>now(),"observedAt":now(),"complete":false})
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn opt_in_bounded_allowlist() {
        let _guard = crate::events::tests::event_test_guard();
        snapshot(true, false);
        for _ in 0..300 {
            record(
                &json!({"event":"tcp_route_chosen","password":"hidden","original_dst":"1.1.1.1:443"}),
            );
        }
        let s = snapshot(false, false);
        assert!(s["items"].as_array().unwrap().len() <= 128);
        assert!(s["items"][0].get("password").is_none());
        UNTIL.store(0, Ordering::Relaxed);
        assert!(!interested("tcp_route_chosen"));
    }
}
