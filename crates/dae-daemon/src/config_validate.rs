use std::path::Path;

use dae_config::Config;
use dae_config::merger::merge_config_file;
use dae_config::schema::build_config;

pub fn validate_config_file(path: impl AsRef<Path>) -> Result<usize, String> {
    let path = path.as_ref();
    let merged = merge_config_file(path.to_path_buf()).map_err(|err| err.to_string())?;
    let config = build_config(&merged.sections).map_err(|err| err.to_string())?;
    validate_dns_config(&config, path.parent())?;
    Ok(merged.entries.len())
}

pub(crate) fn validate_dns_config(config: &Config, config_dir: Option<&Path>) -> Result<(), String> {
    dae_resident_dataplane::facade::validate_resident_dns_config(
        config,
        config_dir.into_iter().map(Path::to_path_buf),
    )
    .map_err(|err| format!("DNS configuration validation failed: {err}"))
}

pub fn load_config_file(path: impl AsRef<Path>) -> Result<Config, String> {
    let merged = merge_config_file(path.as_ref().to_path_buf()).map_err(|err| err.to_string())?;
    build_config(&merged.sections).map_err(|err| err.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn dns_validation_checks_request_and_response_actions() {
        for (block, action) in [("request", "missing_upstream"), ("response", "missing_upstream")] {
            let text = format!(
                "global {{}}\n routing {{ fallback: direct }}\n\
                 dns {{ routing {{ {block} {{ qname(full:example.org) -> {action}\n fallback: {} }} }} }}",
                if block == "request" { "asis" } else { "accept" }
            );
            let sections = dae_config::parser::parse_config(&text)
                .expect("rule is syntactically valid");
            let config = build_config(&sections).expect("schema accepts a rule action");
            let err = validate_dns_config(&config, None).unwrap_err();
            assert!(err.contains("missing_upstream"), "{err}");
        }
    }
}
