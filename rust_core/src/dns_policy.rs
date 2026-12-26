use crate::tracker::{extract_host, is_private_or_local_host, normalize_host};

pub const DEFAULT_CF_SECURITY_DOH: &str = "https://security.cloudflare-dns.com/dns-query";
pub const DEFAULT_CF_DOH: &str = "https://cloudflare-dns.com/dns-query";
pub const DEFAULT_GOOGLE_DOH: &str = "https://dns.google/resolve";
pub const DEFAULT_QUAD9_DOH: &str = "https://dns.quad9.net:5053/dns-query";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DohEndpointValidity {
    Valid,
    Empty,
    InsecureCleartext,
    LocalOrPrivateTarget,
    MalformedUrl,
}

impl DohEndpointValidity {
    pub fn code(self) -> &'static str {
        match self {
            DohEndpointValidity::Valid => "VALID",
            DohEndpointValidity::Empty => "EMPTY",
            DohEndpointValidity::InsecureCleartext => "INSECURE_CLEARTEXT",
            DohEndpointValidity::LocalOrPrivateTarget => "LOCAL_TARGET",
            DohEndpointValidity::MalformedUrl => "MALFORMED",
        }
    }

    pub fn is_valid(self) -> bool {
        matches!(self, DohEndpointValidity::Valid)
    }
}

pub fn validate_doh_endpoint(endpoint: &str) -> DohEndpointValidity {
    let trimmed = endpoint.trim();
    if trimmed.is_empty() {
        return DohEndpointValidity::Empty;
    }
    let lower = trimmed.to_ascii_lowercase();
    if lower.starts_with("http://") {
        return DohEndpointValidity::InsecureCleartext;
    }
    if !lower.starts_with("https://") {
        return DohEndpointValidity::MalformedUrl;
    }
    let host = extract_host(&lower);
    if host.is_empty() {
        return DohEndpointValidity::MalformedUrl;
    }
    if is_private_or_local_host(&host) {
        return DohEndpointValidity::LocalOrPrivateTarget;
    }
    DohEndpointValidity::Valid
}

pub fn build_doh_failover_chain(primary: &str) -> Vec<String> {
    let mut chain = Vec::with_capacity(4);
    let clean_primary = primary.trim();
    if validate_doh_endpoint(clean_primary).is_valid() {
        chain.push(clean_primary.to_string());
    }
    for fallback in [DEFAULT_CF_DOH, DEFAULT_GOOGLE_DOH, DEFAULT_QUAD9_DOH] {
        if !chain.iter().any(|existing| existing == fallback) {
            chain.push(fallback.to_string());
        }
    }
    chain
}

pub fn unified_dns_cache_key(provider_key: &str, host: &str) -> String {
    let clean_host = normalize_host(host);
    let clean_provider = provider_key.trim().to_ascii_lowercase();
    if clean_provider.is_empty() {
        clean_host
    } else {
        format!("{clean_provider}|{clean_host}")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_cleartext_and_private_doh_endpoints() {
        assert_eq!(
            validate_doh_endpoint("http://dns.example/dns-query"),
            DohEndpointValidity::InsecureCleartext
        );
        assert_eq!(
            validate_doh_endpoint("https://192.168.1.1/dns-query"),
            DohEndpointValidity::LocalOrPrivateTarget
        );
        assert_eq!(
            validate_doh_endpoint(DEFAULT_CF_SECURITY_DOH),
            DohEndpointValidity::Valid
        );
    }

    #[test]
    fn builds_deduplicated_failover_chain() {
        let chain = build_doh_failover_chain(DEFAULT_CF_DOH);
        assert_eq!(chain[0], DEFAULT_CF_DOH);
        assert!(chain.iter().filter(|u| u.as_str() == DEFAULT_CF_DOH).count() == 1);
        assert!(chain.len() >= 3);
    }
}
