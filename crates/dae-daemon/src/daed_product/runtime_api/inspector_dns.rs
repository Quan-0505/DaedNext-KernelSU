use super::*;

pub(in crate::daed_product) fn inspector_dns_query(
    app: &AppState,
    request: &HttpRequest,
) -> Result<Value, String> {
    let body = json_body(request)?;
    let domain = body["domain"]
        .as_str()
        .ok_or("domain required")?
        .trim_end_matches('.');
    if domain.is_empty() || domain.len() > 253 || !domain.is_ascii() {
        return Err("use an ASCII or punycode domain".into());
    }
    let qt = match body["type"].as_str().unwrap_or("A") {
        "A" => 1u16,
        "AAAA" => 28,
        "HTTPS" => 65,
        "TXT" => 16,
        _ => return Err("unsupported query type".into()),
    };
    let mut wire = vec![0x64, 0x6e, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0];
    for label in domain.split('.') {
        if label.is_empty()
            || label.len() > 63
            || !label
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
        {
            return Err("invalid DNS label".into());
        }
        wire.push(label.len() as u8);
        wire.extend_from_slice(label.as_bytes());
    }
    wire.push(0);
    wire.extend_from_slice(&qt.to_be_bytes());
    wire.extend_from_slice(&[0, 1]);
    let handle = app
        .runtime
        .inspector_handle()
        .ok_or("runtime stopped: enable proxy on a permitted network first")?;
    app.control_runtime
        .execute(
            ProductControlTaskKind::ProxyHttp,
            Duration::from_secs(10),
            move |_| async move {
                tokio::time::timeout(Duration::from_secs(8), handle.inspector_dns(wire))
                    .await
                    .map_err(|_| "DNS query timed out".to_owned())?
            },
        )
        .map_err(|e| e.to_string())?
}
