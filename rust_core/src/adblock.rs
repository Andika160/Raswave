use std::collections::{HashMap, HashSet};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum FilterCategory {
    Ad,
    Tracker,
    Analytics,
    Social,
    Miner,
    Fingerprint,
    Malvertising,
    ThirdParty,
    Custom,
    Allowed,
}

impl FilterCategory {
    pub fn code(&self) -> &'static str {
        match self {
            FilterCategory::Ad => "AD",
            FilterCategory::Tracker => "TRACKER",
            FilterCategory::Analytics => "ANALYTICS",
            FilterCategory::Social => "SOCIAL",
            FilterCategory::Miner => "MINER",
            FilterCategory::Fingerprint => "FINGERPRINT",
            FilterCategory::Malvertising => "MALVERTISING",
            FilterCategory::ThirdParty => "THIRD_PARTY",
            FilterCategory::Custom => "CUSTOM",
            FilterCategory::Allowed => "ALLOWED",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FilterDecision {
    pub blocked: bool,
    pub category: FilterCategory,
    pub matched_rule: String,
    pub estimated_bytes_saved: u64,
}

/// Memory-efficient EasyList/EasyPrivacy rule matcher.
/// Uses domain suffix HashMap lookups (O(labels)) before scanning short substring rules.
pub struct FilterEngine {
    domain_rules: HashMap<String, FilterCategory>,
    url_patterns: Vec<(String, FilterCategory)>,
    whitelist_domains: HashSet<String>,
    exception_domains: HashSet<String>,
}

impl Default for FilterEngine {
    fn default() -> Self {
        Self::new()
    }
}

impl FilterEngine {
    pub fn new() -> Self {
        Self {
            domain_rules: HashMap::new(),
            url_patterns: Vec::new(),
            whitelist_domains: HashSet::new(),
            exception_domains: HashSet::new(),
        }
    }

    pub fn load_rules(&mut self, raw_rules: &str) -> usize {
        let mut category = FilterCategory::Ad;
        let mut loaded = 0usize;

        for raw in raw_rules.lines() {
            let line = raw.trim();
            if line.is_empty() {
                continue;
            }
            if line.starts_with('!') || line.starts_with('#') {
                if line.contains("[TRACKER]") {
                    category = FilterCategory::Tracker;
                } else if line.contains("[ANALYTICS]") {
                    category = FilterCategory::Analytics;
                } else if line.contains("[SOCIAL]") {
                    category = FilterCategory::Social;
                } else if line.contains("[MINER]") {
                    category = FilterCategory::Miner;
                } else if line.contains("[FINGERPRINT]") {
                    category = FilterCategory::Fingerprint;
                } else if line.contains("[MALVERTISING]") {
                    category = FilterCategory::Malvertising;
                } else if line.contains("[AD]") {
                    category = FilterCategory::Ad;
                }
                continue;
            }

            if let Some(exc) = line.strip_prefix("@@||") {
                let dom = exc.trim_end_matches('^').to_ascii_lowercase();
                if !dom.is_empty() {
                    self.exception_domains.insert(dom);
                }
                continue;
            }

            if let Some(dom_rule) = line.strip_prefix("||") {
                let cleaned = dom_rule
                    .split('$')
                    .next()
                    .unwrap_or("")
                    .trim_end_matches('^')
                    .to_ascii_lowercase();
                if !cleaned.is_empty() && !cleaned.contains('/') {
                    self.domain_rules.insert(cleaned, category);
                    loaded += 1;
                    continue;
                }
            }

            let pattern = line.split('$').next().unwrap_or("").to_ascii_lowercase();
            if !pattern.is_empty() {
                self.url_patterns.push((pattern, category));
                loaded += 1;
            }
        }
        loaded
    }

    pub fn set_site_whitelisted(&mut self, host: &str, whitelisted: bool) {
        let normalized = normalize_host(host);
        if whitelisted {
            self.whitelist_domains.insert(normalized);
        } else {
            self.whitelist_domains.remove(&normalized);
        }
    }

    pub fn rule_count(&self) -> usize {
        self.domain_rules.len() + self.url_patterns.len()
    }

    pub fn evaluate(&self, request_url: &str, page_host: &str, strict_third_party: bool) -> FilterDecision {
        let page_norm = normalize_host(page_host);
        if !page_norm.is_empty() && self.is_host_in_set(&page_norm, &self.whitelist_domains) {
            return FilterDecision {
                blocked: false,
                category: FilterCategory::Allowed,
                matched_rule: String::new(),
                estimated_bytes_saved: 0,
            };
        }

        let req_lower = request_url.to_ascii_lowercase();
        let req_host = extract_host(&req_lower);

        if !req_host.is_empty() && self.is_host_in_set(&req_host, &self.exception_domains) {
            return FilterDecision {
                blocked: false,
                category: FilterCategory::Allowed,
                matched_rule: String::new(),
                estimated_bytes_saved: 0,
            };
        }

        // O(label count) suffix check against domain rules
        if !req_host.is_empty() {
            let mut candidate = req_host.as_str();
            loop {
                if let Some(cat) = self.domain_rules.get(candidate) {
                    return FilterDecision {
                        blocked: true,
                        category: *cat,
                        matched_rule: format!("||{}^", candidate),
                        estimated_bytes_saved: estimate_bytes(&req_lower),
                    };
                }
                match candidate.find('.') {
                    Some(idx) => candidate = &candidate[idx + 1..],
                    None => break,
                }
            }
        }

        // Substring URL rules
        for (pat, cat) in &self.url_patterns {
            if req_lower.contains(pat) {
                return FilterDecision {
                    blocked: true,
                    category: *cat,
                    matched_rule: pat.clone(),
                    estimated_bytes_saved: estimate_bytes(&req_lower),
                };
            }
        }

        // Optional strict third-party script/pixel blocking
        if strict_third_party
            && !page_norm.is_empty()
            && !req_host.is_empty()
            && !is_same_site(&page_norm, &req_host)
            && (req_lower.ends_with(".js") || req_lower.contains("/pixel") || req_lower.contains("/beacon"))
        {
            return FilterDecision {
                blocked: true,
                category: FilterCategory::ThirdParty,
                matched_rule: "strict:third-party-script".to_string(),
                estimated_bytes_saved: estimate_bytes(&req_lower),
            };
        }

        FilterDecision {
            blocked: false,
            category: FilterCategory::Allowed,
            matched_rule: String::new(),
            estimated_bytes_saved: 0,
        }
    }

    fn is_host_in_set(&self, host: &str, set: &HashSet<String>) -> bool {
        let mut cur = host;
        loop {
            if set.contains(cur) {
                return true;
            }
            match cur.find('.') {
                Some(idx) => cur = &cur[idx + 1..],
                None => return false,
            }
        }
    }
}

pub fn normalize_host(host: &str) -> String {
    host.trim()
        .trim_start_matches("www.")
        .trim_end_matches('.')
        .to_ascii_lowercase()
}

pub fn extract_host(url_str: &str) -> String {
    if let Ok(parsed) = url::Url::parse(url_str) {
        if let Some(host) = parsed.host_str() {
            return normalize_host(host);
        }
    }
    String::new()
}

pub fn is_same_site(a: &str, b: &str) -> bool {
    let ea = registrable_domain(a);
    let eb = registrable_domain(b);
    !ea.is_empty() && ea == eb
}

fn registrable_domain(host: &str) -> String {
    let parts: Vec<&str> = host.split('.').collect();
    if parts.len() <= 2 {
        host.to_string()
    } else {
        format!("{}.{}", parts[parts.len() - 2], parts[parts.len() - 1])
    }
}

fn estimate_bytes(url: &str) -> u64 {
    if url.contains(".js") {
        45_000
    } else if url.contains(".css") {
        22_000
    } else if url.contains(".png") || url.contains(".jpg") || url.contains(".webp") {
        60_000
    } else if url.contains(".gif") || url.contains("pixel") || url.contains("beacon") {
        8_000
    } else {
        16_000
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn blocks_subdomain_ad_and_respects_whitelist() {
        let mut engine = FilterEngine::new();
        engine.load_rules("! [AD]\n||doubleclick.net^\n! [MINER]\n||coinhive.com^");
        let blocked = engine.evaluate("https://ads.doubleclick.net/pagead.js", "example.com", false);
        assert!(blocked.blocked);
        assert_eq!(blocked.category, FilterCategory::Ad);

        engine.set_site_whitelisted("example.com", true);
        let allowed = engine.evaluate("https://ads.doubleclick.net/pagead.js", "example.com", false);
        assert!(!allowed.blocked);
    }
}
