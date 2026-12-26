use crate::security::{classify_url_risk, UrlRisk};
use crate::tracker::extract_host;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RedirectVerdict {
    Allow,
    WarnDowngrade,
    BlockLoop,
    BlockUnsafeScheme,
}

impl RedirectVerdict {
    pub fn code(self) -> &'static str {
        match self {
            RedirectVerdict::Allow => "ALLOW",
            RedirectVerdict::WarnDowngrade => "WARN_DOWNGRADE",
            RedirectVerdict::BlockLoop => "BLOCK_LOOP",
            RedirectVerdict::BlockUnsafeScheme => "BLOCK_UNSAFE",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RedirectAnalysis {
    pub verdict: RedirectVerdict,
    pub target_risk: UrlRisk,
    pub reason: &'static str,
}

pub fn analyze_redirect(from_url: &str, to_url: &str, hop_count: u32) -> RedirectAnalysis {
    if hop_count >= 6 {
        return RedirectAnalysis {
            verdict: RedirectVerdict::BlockLoop,
            target_risk: classify_url_risk(to_url),
            reason: "redirect_hop_limit_exceeded",
        };
    }

    let from_clean = from_url.trim();
    let to_clean = to_url.trim();
    if to_clean.is_empty() {
        return RedirectAnalysis {
            verdict: RedirectVerdict::BlockUnsafeScheme,
            target_risk: UrlRisk::BlockedScheme,
            reason: "empty_redirect_target",
        };
    }

    if !from_clean.is_empty() && from_clean.eq_ignore_ascii_case(to_clean) && hop_count > 0 {
        return RedirectAnalysis {
            verdict: RedirectVerdict::BlockLoop,
            target_risk: classify_url_risk(to_clean),
            reason: "self_redirect_loop",
        };
    }

    let target_risk = classify_url_risk(to_clean);
    if target_risk == UrlRisk::BlockedScheme {
        return RedirectAnalysis {
            verdict: RedirectVerdict::BlockUnsafeScheme,
            target_risk,
            reason: "unsafe_redirect_scheme",
        };
    }

    let from_https = from_clean.to_ascii_lowercase().starts_with("https://");
    let to_http = to_clean.to_ascii_lowercase().starts_with("http://");
    if from_https && to_http {
        let target_host = extract_host(to_clean);
        return RedirectAnalysis {
            verdict: RedirectVerdict::WarnDowngrade,
            target_risk: if target_host.is_empty() {
                UrlRisk::BlockedScheme
            } else {
                UrlRisk::CleartextHttp
            },
            reason: "https_to_http_downgrade",
        };
    }

    RedirectAnalysis {
        verdict: RedirectVerdict::Allow,
        target_risk,
        reason: "safe_redirect",
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn detects_loops_downgrades_and_unsafe_schemes() {
        let loop_res = analyze_redirect("https://a.com/x", "https://a.com/x", 2);
        assert_eq!(loop_res.verdict, RedirectVerdict::BlockLoop);

        let too_many = analyze_redirect("https://a.com", "https://b.com", 6);
        assert_eq!(too_many.verdict, RedirectVerdict::BlockLoop);

        let downgrade = analyze_redirect("https://secure.com/login", "http://insecure.com/next", 1);
        assert_eq!(downgrade.verdict, RedirectVerdict::WarnDowngrade);

        let script = analyze_redirect("https://a.com", "javascript:alert(1)", 1);
        assert_eq!(script.verdict, RedirectVerdict::BlockUnsafeScheme);

        let ok = analyze_redirect("https://a.com", "https://b.com/done", 1);
        assert_eq!(ok.verdict, RedirectVerdict::Allow);
    }
}
