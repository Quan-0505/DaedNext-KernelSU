use crate::host_routing_plan::{
    build_resident_userspace_routing_matcher_with_geodata, build_routing_plan_with_geodata_resolver,
};
use serde_json::{Value, json};
use std::path::PathBuf;
pub fn routing_preview(
    config: &dae_config::Config,
    input: &Value,
    dirs: Vec<PathBuf>,
) -> Result<Value, String> {
    let ip: std::net::IpAddr = input["ip"]
        .as_str()
        .unwrap_or("")
        .parse()
        .map_err(|_| "A destination IP is required; use DNS lookup first")?;
    let port = input["port"]
        .as_u64()
        .filter(|n| *n > 0 && *n <= 65535)
        .ok_or("port must be 1..65535")? as u16;
    let domain = input["domain"].as_str().unwrap_or("");
    if domain.len() > 253 {
        return Err("domain too long".into());
    }
    let mut query = match input["network"].as_str().unwrap_or("tcp") {
        "tcp" => dae_routing::Query::tcp(ip, port, domain),
        "udp" => dae_routing::Query::udp(ip, port, domain),
        _ => return Err("network must be tcp or udp".into()),
    };
    if let Some(source) = input["sourceIp"].as_str().filter(|s| !s.is_empty()) {
        query.source = Some(source.parse().map_err(|_| "invalid source IP")?);
    }
    if let Some(port) = input["sourcePort"].as_u64() {
        query.source_port = Some(u16::try_from(port).map_err(|_| "invalid source port")?);
    }
    if let Some(dscp) = input["dscp"].as_u64() {
        if dscp > 63 {
            return Err("invalid DSCP".into());
        }
        query.dscp = Some(dscp as u8);
    }
    query.process_name = input["process"]
        .as_str()
        .filter(|s| !s.is_empty())
        .map(str::to_owned);
    let geodata = crate::geodata::GeodataResolver::new(dirs);
    let plan = build_routing_plan_with_geodata_resolver(config, &geodata)?;
    let matcher = build_resident_userspace_routing_matcher_with_geodata(config, &geodata)?;
    let (index, outcome) = matcher.trace_query(&query).map_err(|e| e.to_string())?;
    let id = outcome.outbound.value();
    let outbound = if outcome.outbound == dae_core_types::OutboundIndex::DIRECT {
        "direct".to_owned()
    } else if outcome.outbound == dae_core_types::OutboundIndex::BLOCK {
        "block".to_owned()
    } else {
        config
            .group
            .get(
                id.saturating_sub(dae_core_types::OutboundIndex::USER_DEFINED_MIN.value()) as usize,
            )
            .map(|g| g.name.clone())
            .ok_or("unknown outbound")?
    };
    Ok(
        json!({"scope":"saved-config-preview","compiledIndex":index,"rule":plan.rule_sources.get(index),"outbound":outbound,"mark":outcome.mark,"must":outcome.must,"network":input["network"],"ip":ip.to_string(),"domain":domain,"port":port,"liveConnection":false}),
    )
}
