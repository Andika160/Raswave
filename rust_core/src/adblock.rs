use std::collections::{HashMap, HashSet};

use crate::tracker::{extract_host, is_same_site, normalize_host};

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

/// Bitmask flags controlling active filter categories across JNI without extra allocations.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct FilterFlags {
    pub ad_block: bool,
    pub anti_tracking: bool,
    pub fingerprint_protection: bool,
    pub strict_third_party: bool,
}

impl FilterFlags {
    pub const AD_BLOCK: u32 = 1 << 0;
    pub const ANTI_TRACKING: u32 = 1 << 1;
    pub const FINGERPRINT: u32 = 1 << 2;
    pub const STRICT_THIRD_PARTY: u32 = 1 << 3;

    pub fn all() -> Self {
        Self {
            ad_block: true,
            anti_tracking: true,
            fingerprint_protection: true,
            strict_third_party: false,
        }
    }

    pub fn from_mask(mask: u32) -> Self {
        Self {
            ad_block: (mask & Self::AD_BLOCK) != 0,
            anti_tracking: (mask & Self::ANTI_TRACKING) != 0,
            fingerprint_protection: (mask & Self::FINGERPRINT) != 0,
            strict_third_party: (mask & Self::STRICT_THIRD_PARTY) != 0,
        }
    }

    pub fn any_enabled(&self) -> bool {
        self.ad_block || self.anti_tracking || self.fingerprint_protection || self.strict_third_party
    }

    pub fn allows_category(&self, cat: FilterCategory) -> bool {
        match cat {
            FilterCategory::Ad | FilterCategory::Malvertising => self.ad_block,
            FilterCategory::Tracker | FilterCategory::Analytics | FilterCategory::Social => {
                self.anti_tracking
            }
            FilterCategory::Miner => self.ad_block || self.anti_tracking,
            FilterCategory::Fingerprint => self.fingerprint_protection,
            FilterCategory::ThirdParty => self.strict_third_party,
            FilterCategory::Custom => true,
            FilterCategory::Allowed => false,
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

impl FilterDecision {
    pub fn allow() -> Self {
        Self {
            blocked: false,
            category: FilterCategory::Allowed,
            matched_rule: String::new(),
            estimated_bytes_saved: 0,
        }
    }
}

/// Memory-efficient EasyList/EasyPrivacy rule matcher.
/// Uses O(label-count) domain suffix HashMap lookups before scanning compact URL patterns.
pub struct FilterEngine {
    domain_rules: HashMap<String, FilterCategory>,
    url_patterns: Vec<(String, FilterCategory)>,
    custom_domain_rules: HashMap<String, FilterCategory>,
    custom_url_patterns: Vec<(String, FilterCategory)>,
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
            custom_domain_rules: HashMap::new(),
            custom_url_patterns: Vec::new(),
            whitelist_domains: HashSet::new(),
            exception_domains: HashSet::new(),
        }
    }

    pub fn clear_and_load(&mut self, base_rules: &str, custom_rules: &str) -> usize {
        self.domain_rules.clear();
        self.url_patterns.clear();
        self.custom_domain_rules.clear();
        self.custom_url_patterns.clear();
        self.exception_domains.clear();

        let mut count = self.parse_rules(base_rules, false);
        count += self.parse_rules(custom_rules, true);
        count
    }

    pub fn load_rules(&mut self, raw_rules: &str) -> usize {
        self.clear_and_load(raw_rules, "")
    }

    pub fn replace_custom_rules(&mut self, raw_rules: &str) -> usize {
        self.custom_domain_rules.clear();
        self.custom_url_patterns.clear();
        self.parse_rules(raw_rules, true)
    }

    fn parse_rules(&mut self, raw_rules: &str, is_custom: bool) -> usize {
        let mut category = if is_custom {
            FilterCategory::Custom
        } else {
            FilterCategory::Ad
        };
        let mut loaded = 0usize;

        for raw in raw_rules.lines() {
            let line = raw.trim();
            if line.is_empty() {
                continue;
            }
            if line.starts_with('!') || line.starts_with('#') {
                if !is_custom {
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
                }
                continue;
            }

            if let Some(exc) = line.strip_prefix("@@||") {
                let dom = exc
                    .split('$')
                    .next()
                    .unwrap_or("")
                    .trim_end_matches('^')
                    .to_ascii_lowercase();
                if !dom.is_empty() && !dom.contains('/') {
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
                    if is_custom {
                        self.custom_domain_rules.insert(cleaned, FilterCategory::Custom);
                    } else {
                        self.domain_rules.insert(cleaned, category);
                    }
                    loaded += 1;
                    continue;
                }
            }

            let pattern = line
                .strip_prefix("||")
                .unwrap_or(line)
                .split('$')
                .next()
                .unwrap_or("")
                .trim_end_matches('^')
                .to_ascii_lowercase();
            if pattern.len() >= 3 {
                if is_custom {
                    self.custom_url_patterns
                        .push((pattern, FilterCategory::Custom));
                } else {
                    self.url_patterns.push((pattern, category));
                }
                loaded += 1;
            }
        }
        loaded
    }

    pub fn set_site_whitelisted(&mut self, host: &str, whitelisted: bool) {
        let normalized = normalize_host(host);
        if normalized.is_empty() {
            return;
        }
        if whitelisted {
            self.whitelist_domains.insert(normalized);
        } else {
            self.whitelist_domains.remove(&normalized);
        }
    }

    pub fn rule_count(&self) -> usize {
        self.domain_rules.len()
            + self.url_patterns.len()
            + self.custom_domain_rules.len()
            + self.custom_url_patterns.len()
    }

    pub fn is_known_threat_domain(&self, host: &str) -> bool {
        let norm = normalize_host(host);
        if norm.is_empty() {
            return false;
        }
        if self.is_host_in_set(&norm, &self.whitelist_domains)
            || self.is_host_in_set(&norm, &self.exception_domains)
        {
            return false;
        }
        let mut candidate = norm.as_str();
        loop {
            if let Some(cat) = self.domain_rules.get(candidate) {
                if *cat == FilterCategory::Malvertising || *cat == FilterCategory::Miner {
                    return true;
                }
            }
            match candidate.find('.') {
                Some(idx) => candidate = &candidate[idx + 1..],
                None => return false,
            }
        }
    }

    pub fn evaluate(
        &self,
        request_url: &str,
        page_host: &str,
        strict_third_party: bool,
    ) -> FilterDecision {
        let flags = FilterFlags {
            strict_third_party,
            ..FilterFlags::all()
        };
        self.evaluate_with_flags(request_url, page_host, flags)
    }

    pub fn evaluate_with_flags(
        &self,
        request_url: &str,
        page_host: &str,
        flags: FilterFlags,
    ) -> FilterDecision {
        let has_custom =
            !self.custom_domain_rules.is_empty() || !self.custom_url_patterns.is_empty();
        if !flags.any_enabled() && !has_custom {
            return FilterDecision::allow();
        }

        let page_norm = normalize_host(page_host);
        if !page_norm.is_empty() && self.is_host_in_set(&page_norm, &self.whitelist_domains) {
            return FilterDecision::allow();
        }

        let req_lower = request_url.to_ascii_lowercase();
        let req_host = extract_host(&req_lower);

        if !req_host.is_empty() && self.is_host_in_set(&req_host, &self.exception_domains) {
            return FilterDecision::allow();
        }

        // 1. O(label count) suffix check (custom rules first, then bundled lists)
        if !req_host.is_empty() {
            let mut candidate = req_host.as_str();
            loop {
                if let Some(cat) = self.custom_domain_rules.get(candidate) {
                    return FilterDecision {
                        blocked: true,
                        category: *cat,
                        matched_rule: format!("||{}^", candidate),
                        estimated_bytes_saved: estimate_bytes(&req_lower),
                    };
                }
                if let Some(cat) = self.domain_rules.get(candidate) {
                    if flags.allows_category(*cat) {
                        return FilterDecision {
                            blocked: true,
                            category: *cat,
                            matched_rule: format!("||{}^", candidate),
                            estimated_bytes_saved: estimate_bytes(&req_lower),
                        };
                    }
                }
                match candidate.find('.') {
                    Some(idx) => candidate = &candidate[idx + 1..],
                    None => break,
                }
            }
        }

        // 2. Substring and path-anchored URL rules
        for (pat, cat) in &self.custom_url_patterns {
            if req_lower.contains(pat) {
                return FilterDecision {
                    blocked: true,
                    category: *cat,
                    matched_rule: pat.clone(),
                    estimated_bytes_saved: estimate_bytes(&req_lower),
                };
            }
        }
        for (pat, cat) in &self.url_patterns {
            if flags.allows_category(*cat) && req_lower.contains(pat) {
                return FilterDecision {
                    blocked: true,
                    category: *cat,
                    matched_rule: pat.clone(),
                    estimated_bytes_saved: estimate_bytes(&req_lower),
                };
            }
        }

        // 3. Optional strict third-party script/pixel/telemetry blocking
        if flags.strict_third_party
            && !page_norm.is_empty()
            && !req_host.is_empty()
            && !is_same_site(&page_norm, &req_host)
            && (req_lower.contains(".js")
                || req_lower.contains("/pixel")
                || req_lower.contains("/beacon")
                || req_lower.contains("/telemetry"))
        {
            return FilterDecision {
                blocked: true,
                category: FilterCategory::ThirdParty,
                matched_rule: "strict:third-party".to_string(),
                estimated_bytes_saved: estimate_bytes(&req_lower),
            };
        }

        FilterDecision::allow()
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
    fn blocks_subdomain_ad_and_respects_whitelist_and_exceptions() {
        let mut engine = FilterEngine::new();
        engine.clear_and_load(
            "! [AD]\n||doubleclick.net^\n||example-ads.com/script.js^\n! [MINER]\n||coinhive.com^\n@@||safe-coin.example^\n! [MINER]\n||safe-coin.example^",
            "||my-custom-block.org^",
        );

        let blocked = engine.evaluate("https://ads.doubleclick.net/pagead.js", "example.com", false);
        assert!(blocked.blocked);
        assert_eq!(blocked.category, FilterCategory::Ad);

        let path_blocked =
            engine.evaluate("https://example-ads.com/script.js?v=1", "news.org", false);
        assert!(path_blocked.blocked);
        let path_allowed =
            engine.evaluate("https://example-ads.com/article.html", "news.org", false);
        assert!(!path_allowed.blocked);

        assert!(engine.is_known_threat_domain("sub.coinhive.com"));
        assert!(!engine.is_known_threat_domain("safe-coin.example"));

        let custom_only = FilterFlags::from_mask(0);
        let custom_hit = engine.evaluate_with_flags(
            "https://sub.my-custom-block.org/x.js",
            "news.org",
            custom_only,
        );
        assert!(custom_hit.blocked);
        assert_eq!(custom_hit.category, FilterCategory::Custom);

        engine.set_site_whitelisted("example.com", true);
        let allowed = engine.evaluate("https://ads.doubleclick.net/pagead.js", "example.com", false);
        assert!(!allowed.blocked);
    }

    #[test]
    fn strict_third_party_respects_multipart_suffixes() {
        let engine = FilterEngine::new();
        let flags = FilterFlags::from_mask(FilterFlags::STRICT_THIRD_PARTY);
        let third_party =
            engine.evaluate_with_flags("https://ads.tracker.co.id/lib.js", "m.bank.co.id", flags);
        assert!(third_party.blocked);
        assert_eq!(third_party.category, FilterCategory::ThirdParty);

        let first_party =
            engine.evaluate_with_flags("https://cdn.bbc.co.uk/app.js", "www.bbc.co.uk", flags);
        assert!(!first_party.blocked);
    }
}
