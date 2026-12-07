use dae_ebpf_abi::ANDROID_FLOW_MAP_MAX_ENTRIES;

#[derive(Clone, Copy, Debug, Default, Eq, PartialEq)]
pub enum RuntimeMapProfile {
    LowMemory,
    #[default]
    Balanced,
    HighPerformance,
}

// Each protocol keeps the previous shared pool's full capacity. This preserves
// single-protocol headroom while isolating churn; budget memory for both maps.
const LOW_MEMORY_CAPACITIES: [(&str, u32); 6] = [
    ("cookie_pid_map", 8_192),
    ("domain_routing_map", 8_192),
    ("redirect_track", 8_192),
    ("redirect_udp", 8_192),
    ("routing_tuples_map", 16_384),
    ("udp_conn_state_map", 16_384),
];

const BALANCED_CAPACITIES: [(&str, u32); 6] = [
    ("cookie_pid_map", 32_768),
    ("domain_routing_map", 32_768),
    ("redirect_track", 32_768),
    ("redirect_udp", 32_768),
    ("routing_tuples_map", 65_536),
    ("udp_conn_state_map", 65_536),
];

const HIGH_PERFORMANCE_CAPACITIES: [(&str, u32); 6] = [
    ("cookie_pid_map", 65_536),
    ("domain_routing_map", 65_536),
    ("redirect_track", 65_536),
    ("redirect_udp", 65_536),
    ("routing_tuples_map", 131_072),
    ("udp_conn_state_map", 131_072),
];

const fn with_android_flow_caps(mut entries: [(&str, u32); 6]) -> [(&str, u32); 6] {
    let mut index = 0;
    while index < entries.len() {
        let (name, capacity) = entries[index];
        match name.as_bytes() {
            b"domain_routing_map" | b"redirect_track" | b"redirect_udp" | b"udp_conn_state_map"
                if capacity > ANDROID_FLOW_MAP_MAX_ENTRIES =>
            {
                entries[index].1 = ANDROID_FLOW_MAP_MAX_ENTRIES;
            }
            _ => {}
        }
        index += 1;
    }
    entries
}

const ANDROID_BALANCED_CAPACITIES: [(&str, u32); 6] = with_android_flow_caps(BALANCED_CAPACITIES);
const ANDROID_HIGH_PERFORMANCE_CAPACITIES: [(&str, u32); 6] =
    with_android_flow_caps(HIGH_PERFORMANCE_CAPACITIES);

const LOW_MEMORY_UDP_STATE_IDLE_TIMEOUT_NS: u64 = 60_000_000_000;
const BALANCED_UDP_STATE_IDLE_TIMEOUT_NS: u64 = 120_000_000_000;
const HIGH_PERFORMANCE_UDP_STATE_IDLE_TIMEOUT_NS: u64 = 300_000_000_000;

impl RuntimeMapProfile {
    pub fn parse(value: &str) -> Option<Self> {
        match value.trim().to_ascii_lowercase().replace('_', "-").as_str() {
            "low" | "low-memory" => Some(Self::LowMemory),
            "balanced" | "standard" => Some(Self::Balanced),
            "high" | "high-performance" => Some(Self::HighPerformance),
            _ => None,
        }
    }

    pub const fn name(self) -> &'static str {
        match self {
            Self::LowMemory => "low-memory",
            Self::Balanced => "balanced",
            Self::HighPerformance => "high-performance",
        }
    }

    pub const fn max_entries_overrides(self) -> &'static [(&'static str, u32)] {
        match self {
            Self::LowMemory => &LOW_MEMORY_CAPACITIES,
            Self::Balanced if cfg!(target_os = "android") => &ANDROID_BALANCED_CAPACITIES,
            Self::HighPerformance if cfg!(target_os = "android") => &ANDROID_HIGH_PERFORMANCE_CAPACITIES,
            Self::Balanced => &BALANCED_CAPACITIES,
            Self::HighPerformance => &HIGH_PERFORMANCE_CAPACITIES,
        }
    }

    pub const fn udp_state_idle_timeout_ns(self) -> u64 {
        match self {
            Self::LowMemory => LOW_MEMORY_UDP_STATE_IDLE_TIMEOUT_NS,
            Self::Balanced => BALANCED_UDP_STATE_IDLE_TIMEOUT_NS,
            Self::HighPerformance => HIGH_PERFORMANCE_UDP_STATE_IDLE_TIMEOUT_NS,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn android_caps_only_unpinned_flow_maps_and_keeps_lower_limits() {
        assert_eq!(with_android_flow_caps(LOW_MEMORY_CAPACITIES), LOW_MEMORY_CAPACITIES);
        assert_eq!(ANDROID_HIGH_PERFORMANCE_CAPACITIES, [
            ("cookie_pid_map", 65_536),
            ("domain_routing_map", 32_768),
            ("redirect_track", 32_768),
            ("redirect_udp", 32_768),
            ("routing_tuples_map", 131_072),
            ("udp_conn_state_map", 32_768),
        ]);
        assert_eq!(ANDROID_BALANCED_CAPACITIES[5], ("udp_conn_state_map", 32_768));
    }
}
