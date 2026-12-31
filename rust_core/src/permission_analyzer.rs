use crate::download::is_apk_file;
use crate::security::{classify_url_risk, UrlRisk};
use crate::tracker::extract_host;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RiskLevel {
    Low,
    Medium,
    High,
    Critical,
}

impl RiskLevel {
    pub fn code(self) -> &'static str {
        match self {
            RiskLevel::Low => "LOW",
            RiskLevel::Medium => "MEDIUM",
            RiskLevel::High => "HIGH",
            RiskLevel::Critical => "CRITICAL",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DownloadRiskReport {
    pub risk: RiskLevel,
    pub is_apk: bool,
    pub reason: &'static str,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PermissionDecision {
    pub allowed: bool,
    pub reason: &'static str,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CanonicalOrigin {
    pub origin: String,
    pub scheme: String,
    pub host: String,
    pub port: Option<u16>,
    pub is_https: bool,
    pub is_secure_context: bool,
    pub is_suspicious_punycode: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PermissionAction {
    Allow,
    Deny,
    PromptSite,
    PromptAndroid,
    Unsupported,
}

impl PermissionAction {
    pub fn code(self) -> &'static str {
        match self {
            PermissionAction::Allow => "ALLOW",
            PermissionAction::Deny => "DENY",
            PermissionAction::PromptSite => "PROMPT_SITE",
            PermissionAction::PromptAndroid => "PROMPT_ANDROID",
            PermissionAction::Unsupported => "UNSUPPORTED",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SitePermissionPolicyResult {
    pub action: PermissionAction,
    pub canonical_origin: String,
    pub reason: &'static str,
}

fn is_valid_hostname_char(b: u8) -> bool {
    b.is_ascii_alphanumeric() || b == b'-' || b == b'.' || b == b'_'
}

fn is_localhost_name(host: &str) -> bool {
    host == "localhost"
        || host == "127.0.0.1"
        || host == "[::1]"
        || host == "::1"
        || host.ends_with(".localhost")
}

/// Parses and validates a Web Origin (`scheme://host[:port]`) according to RFC 6454.
/// Strips paths, queries, and fragments, normalizes scheme/host casing, omits default ports,
/// and rejects opaque schemes, empty hosts, userinfo (`@`), or invalid ports.
pub fn canonicalize_origin(raw_url: &str) -> Option<CanonicalOrigin> {
    let trimmed = raw_url.trim();
    if trimmed.is_empty() || trimmed.bytes().any(|b| b <= 0x20 || b == 0x7F) {
        return None;
    }

    let scheme_sep = trimmed.find("://")?;
    let scheme = trimmed[..scheme_sep].to_ascii_lowercase();
    if scheme != "http" && scheme != "https" {
        return None;
    }

    let after_scheme = &trimmed[scheme_sep + 3..];
    let end_idx = after_scheme
        .find(['/', '?', '#'])
        .unwrap_or(after_scheme.len());
    let authority = &after_scheme[..end_idx];
    if authority.is_empty() || authority.contains('@') {
        return None;
    }

    let (raw_host, raw_port): (&str, Option<&str>) = if authority.starts_with('[') {
        let close_bracket = authority.find(']')?;
        let host_slice = &authority[..=close_bracket];
        let rest = &authority[close_bracket + 1..];
        if rest.is_empty() {
            (host_slice, None)
        } else if let Some(port_str) = rest.strip_prefix(':') {
            (host_slice, Some(port_str))
        } else {
            return None;
        }
    } else if let Some(colon) = authority.rfind(':') {
        let before = &authority[..colon];
        let after = &authority[colon + 1..];
        if before.contains(':') {
            // Unbracketed IPv6 literal is not a valid URL authority
            return None;
        }
        (before, Some(after))
    } else {
        (authority, None)
    };

    let host = raw_host.trim_end_matches('.').to_ascii_lowercase();
    if host.is_empty() || host.len() > 253 {
        return None;
    }
    if host.starts_with('[') {
        if !host.ends_with(']') || host.len() < 4 {
            return None;
        }
        let inner = &host[1..host.len() - 1];
        if !inner
            .bytes()
            .all(|b| b.is_ascii_hexdigit() || b == b':' || b == b'.')
        {
            return None;
        }
    } else {
        if host.starts_with('.') || host.contains("..") || !host.bytes().all(is_valid_hostname_char) {
            return None;
        }
        if host.split('.').any(|label| {
            label.is_empty() || label.starts_with('-') || label.ends_with('-') || label.len() > 63
        }) {
            return None;
        }
    }

    let parsed_port: Option<u16> = match raw_port {
        None => None,
        Some(p_str) => {
            if p_str.is_empty() || !p_str.bytes().all(|b| b.is_ascii_digit()) {
                return None;
            }
            let p = p_str.parse::<u16>().ok()?;
            if p == 0 {
                return None;
            }
            let is_default = (scheme == "https" && p == 443) || (scheme == "http" && p == 80);
            if is_default {
                None
            } else {
                Some(p)
            }
        }
    };

    let origin = match parsed_port {
        Some(p) => format!("{scheme}://{host}:{p}"),
        None => format!("{scheme}://{host}"),
    };
    let is_https = scheme == "https";
    let is_secure_context = is_https || is_localhost_name(&host);
    let is_suspicious_punycode = host.contains("xn--");

    Some(CanonicalOrigin {
        origin,
        scheme,
        host,
        port: parsed_port,
        is_https,
        is_secure_context,
        is_suspicious_punycode,
    })
}

pub fn is_same_origin(url_a: &str, url_b: &str) -> bool {
    match (canonicalize_origin(url_a), canonicalize_origin(url_b)) {
        (Some(a), Some(b)) => a.origin == b.origin,
        _ => false,
    }
}

fn normalize_state_code(raw: &str) -> Option<&'static str> {
    match raw.trim().to_ascii_uppercase().as_str() {
        "ALLOW" | "ALLOWED" => Some("ALLOW"),
        "BLOCK" | "DENY" | "BLOCKED" => Some("BLOCK"),
        "ASK" | "PROMPT" => Some("ASK"),
        "NOT_SUPPORTED" | "UNSUPPORTED" => Some("NOT_SUPPORTED"),
        _ => None,
    }
}

fn fallback_default_state(perm: &str) -> &'static str {
    match perm {
        "CAMERA" | "MICROPHONE" | "GEOLOCATION" | "NOTIFICATIONS" | "CLIPBOARD"
        | "AUTO_DOWNLOAD" | "FILE_ACCESS" => "ASK",
        "POPUPS" | "AUTOPLAY" | "PROTECTED_MEDIA" => "BLOCK",
        "JAVASCRIPT" | "COOKIES" | "SITE_STORAGE" => "ALLOW",
        _ => "BLOCK",
    }
}

pub fn evaluate_site_permission_policy(
    origin_url: &str,
    permission_code: &str,
    site_state_code: &str,
    default_state_code: &str,
    is_private: bool,
    android_runtime_granted: bool,
) -> SitePermissionPolicyResult {
    let perm = permission_code.trim().to_ascii_uppercase();
    let known = matches!(
        perm.as_str(),
        "CAMERA"
            | "MICROPHONE"
            | "GEOLOCATION"
            | "NOTIFICATIONS"
            | "CLIPBOARD"
            | "POPUPS"
            | "AUTO_DOWNLOAD"
            | "AUTOPLAY"
            | "JAVASCRIPT"
            | "COOKIES"
            | "SITE_STORAGE"
            | "FILE_ACCESS"
            | "PROTECTED_MEDIA"
    );
    if !known {
        return SitePermissionPolicyResult {
            action: PermissionAction::Deny,
            canonical_origin: String::new(),
            reason: "unsupported_resource",
        };
    }

    let origin = match canonicalize_origin(origin_url) {
        Some(o) => o,
        None => {
            return SitePermissionPolicyResult {
                action: PermissionAction::Deny,
                canonical_origin: String::new(),
                reason: "invalid_origin",
            };
        }
    };

    let is_device_promptable = matches!(
        perm.as_str(),
        "CAMERA" | "MICROPHONE" | "GEOLOCATION" | "NOTIFICATIONS"
    );
    let is_sensitive_web_context = is_device_promptable || perm == "CLIPBOARD";

    if is_sensitive_web_context && origin.is_suspicious_punycode {
        return SitePermissionPolicyResult {
            action: PermissionAction::Deny,
            canonical_origin: origin.origin,
            reason: "untrusted_punycode_origin",
        };
    }

    if is_sensitive_web_context && !origin.is_secure_context {
        return SitePermissionPolicyResult {
            action: PermissionAction::Deny,
            canonical_origin: origin.origin,
            reason: "insecure_http_origin",
        };
    }

    if is_private && perm == "PROTECTED_MEDIA" {
        return SitePermissionPolicyResult {
            action: PermissionAction::Deny,
            canonical_origin: origin.origin,
            reason: "disabled_in_private_mode",
        };
    }

    let site_override = normalize_state_code(site_state_code);
    let global_default = normalize_state_code(default_state_code)
        .unwrap_or_else(|| fallback_default_state(perm.as_str()));

    let mut effective = site_override.unwrap_or(global_default);

    // In private tabs without an explicit in-session override, never silently inherit ALLOW
    // for sensitive hardware permissions (always downgrade to ASK or honor BLOCK).
    if is_private && is_device_promptable && site_override.is_none() && effective == "ALLOW" {
        effective = "ASK";
    }

    match effective {
        "NOT_SUPPORTED" => SitePermissionPolicyResult {
            action: PermissionAction::Unsupported,
            canonical_origin: origin.origin,
            reason: "not_supported",
        },
        "BLOCK" => SitePermissionPolicyResult {
            action: PermissionAction::Deny,
            canonical_origin: origin.origin,
            reason: "blocked_by_policy",
        },
        "ASK" => {
            if matches!(
                perm.as_str(),
                "CAMERA"
                    | "MICROPHONE"
                    | "GEOLOCATION"
                    | "NOTIFICATIONS"
                    | "CLIPBOARD"
                    | "AUTO_DOWNLOAD"
                    | "FILE_ACCESS"
            ) {
                SitePermissionPolicyResult {
                    action: PermissionAction::PromptSite,
                    canonical_origin: origin.origin,
                    reason: "ask_every_time",
                }
            } else if matches!(perm.as_str(), "POPUPS" | "AUTOPLAY" | "PROTECTED_MEDIA") {
                SitePermissionPolicyResult {
                    action: PermissionAction::Deny,
                    canonical_origin: origin.origin,
                    reason: "default_deny",
                }
            } else {
                SitePermissionPolicyResult {
                    action: PermissionAction::Allow,
                    canonical_origin: origin.origin,
                    reason: "default_allow",
                }
            }
        }
        "ALLOW" => {
            if is_device_promptable && !android_runtime_granted {
                SitePermissionPolicyResult {
                    action: PermissionAction::PromptAndroid,
                    canonical_origin: origin.origin,
                    reason: "android_runtime_permission_required",
                }
            } else {
                SitePermissionPolicyResult {
                    action: PermissionAction::Allow,
                    canonical_origin: origin.origin,
                    reason: "allowed",
                }
            }
        }
        _ => SitePermissionPolicyResult {
            action: PermissionAction::Deny,
            canonical_origin: origin.origin,
            reason: "unknown_policy",
        },
    }
}

pub fn analyze_download_risk(url: &str, file_name: &str, mime_type: &str) -> DownloadRiskReport {
    let url_risk = classify_url_risk(url);
    let is_apk = is_apk_file(file_name, mime_type);
    let lower_name = file_name.trim().to_ascii_lowercase();
    let is_installer_or_script = is_apk
        || lower_name.ends_with(".xapk")
        || lower_name.ends_with(".apks")
        || lower_name.ends_with(".exe")
        || lower_name.ends_with(".sh")
        || lower_name.ends_with(".jar");

    let host = extract_host(url);
    let is_ip_host = !host.is_empty()
        && host
            .bytes()
            .all(|b| b.is_ascii_digit() || b == b'.' || b == b':');

    match url_risk {
        UrlRisk::BlockedScheme => DownloadRiskReport {
            risk: RiskLevel::Critical,
            is_apk,
            reason: "blocked_download_scheme",
        },
        UrlRisk::CleartextHttp if is_installer_or_script => DownloadRiskReport {
            risk: RiskLevel::Critical,
            is_apk,
            reason: "cleartext_executable_or_apk",
        },
        UrlRisk::SuspiciousPunycode if is_installer_or_script => DownloadRiskReport {
            risk: RiskLevel::Critical,
            is_apk,
            reason: "punycode_executable_or_apk",
        },
        UrlRisk::CleartextHttp => DownloadRiskReport {
            risk: RiskLevel::High,
            is_apk,
            reason: "cleartext_http_download",
        },
        _ if is_apk && is_ip_host => DownloadRiskReport {
            risk: RiskLevel::High,
            is_apk: true,
            reason: "apk_from_raw_ip_host",
        },
        _ if is_apk => DownloadRiskReport {
            risk: RiskLevel::Medium,
            is_apk: true,
            reason: "android_apk_package",
        },
        UrlRisk::SuspiciousPunycode => DownloadRiskReport {
            risk: RiskLevel::High,
            is_apk: false,
            reason: "punycode_domain",
        },
        _ => DownloadRiskReport {
            risk: RiskLevel::Low,
            is_apk: false,
            reason: "verified_https_download",
        },
    }
}

pub fn evaluate_site_permission(
    origin_url: &str,
    permission_code: &str,
    is_private: bool,
) -> PermissionDecision {
    let url_risk = classify_url_risk(origin_url);
    let perm = permission_code.trim().to_ascii_uppercase();
    let sensitive = matches!(
        perm.as_str(),
        "CAMERA" | "MICROPHONE" | "GEOLOCATION" | "CLIPBOARD"
    );

    if matches!(url_risk, UrlRisk::BlockedScheme | UrlRisk::SuspiciousPunycode) {
        return PermissionDecision {
            allowed: false,
            reason: "untrusted_origin",
        };
    }

    // Standard web security context: sensitive hardware permissions require HTTPS or localhost.
    if sensitive && url_risk == UrlRisk::CleartextHttp {
        return PermissionDecision {
            allowed: false,
            reason: "insecure_http_origin",
        };
    }

    if is_private && perm == "PROTECTED_MEDIA" {
        return PermissionDecision {
            allowed: false,
            reason: "disabled_in_private_mode",
        };
    }

    PermissionDecision {
        allowed: true,
        reason: "origin_eligible",
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn flags_cleartext_apk_as_critical_and_https_pdf_as_low() {
        let bad = analyze_download_risk("http://files.example.com/app.apk", "app.apk", "");
        assert_eq!(bad.risk, RiskLevel::Critical);
        assert!(bad.is_apk);

        let good = analyze_download_risk("https://docs.example.com/spec.pdf", "spec.pdf", "application/pdf");
        assert_eq!(good.risk, RiskLevel::Low);
        assert!(!good.is_apk);
    }

    #[test]
    fn blocks_camera_on_cleartext_http() {
        let denied = evaluate_site_permission("http://example.com", "CAMERA", false);
        assert!(!denied.allowed);

        let allowed = evaluate_site_permission("https://meet.example.com", "CAMERA", false);
        assert!(allowed.allowed);

        let local = evaluate_site_permission("http://localhost:3000", "CAMERA", false);
        assert!(local.allowed);
    }

    #[test]
    fn canonicalizes_origins_and_rejects_unsafe_inputs() {
        let https_def = canonicalize_origin("HTTPS://Example.COM:443/path?a=1#frag").unwrap();
        assert_eq!(https_def.origin, "https://example.com");
        assert_eq!(https_def.host, "example.com");
        assert!(https_def.is_https);
        assert!(https_def.is_secure_context);

        let local = canonicalize_origin("http://localhost:8080/app").unwrap();
        assert_eq!(local.origin, "http://localhost:8080");
        assert!(local.is_secure_context);

        let ipv6 = canonicalize_origin("http://[::1]:3000/test").unwrap();
        assert_eq!(ipv6.origin, "http://[::1]:3000");
        assert!(ipv6.is_secure_context);

        assert!(canonicalize_origin("file:///etc/passwd").is_none());
        assert!(canonicalize_origin("javascript:alert(1)").is_none());
        assert!(canonicalize_origin("https://google.com@evil.com/").is_none());
        assert!(canonicalize_origin("data:text/html,hi").is_none());
    }

    #[test]
    fn evaluates_site_permission_policy_strictly() {
        // Ask every time never auto-grants even when Android permission is already granted
        let ask = evaluate_site_permission_policy(
            "https://meet.example.com/room",
            "CAMERA",
            "ASK",
            "ASK",
            false,
            true,
        );
        assert_eq!(ask.action, PermissionAction::PromptSite);
        assert_eq!(ask.canonical_origin, "https://meet.example.com");

        // Allow requires Android runtime permission
        let need_os = evaluate_site_permission_policy(
            "https://meet.example.com/room",
            "MICROPHONE",
            "ALLOW",
            "ASK",
            false,
            false,
        );
        assert_eq!(need_os.action, PermissionAction::PromptAndroid);

        let granted = evaluate_site_permission_policy(
            "https://meet.example.com/room",
            "MICROPHONE",
            "ALLOW",
            "ASK",
            false,
            true,
        );
        assert_eq!(granted.action, PermissionAction::Allow);

        // Private mode without explicit site override downgrades global ALLOW -> PromptSite
        let priv_res = evaluate_site_permission_policy(
            "https://maps.example.com/",
            "GEOLOCATION",
            "",
            "ALLOW",
            true,
            true,
        );
        assert_eq!(priv_res.action, PermissionAction::PromptSite);

        // Notifications follow secure-context + OS permission policy
        let notif_ask = evaluate_site_permission_policy(
            "https://news.example.com/",
            "NOTIFICATIONS",
            "ASK",
            "ASK",
            false,
            true,
        );
        assert_eq!(notif_ask.action, PermissionAction::PromptSite);

        let notif_need_os = evaluate_site_permission_policy(
            "https://news.example.com/",
            "NOTIFICATIONS",
            "ALLOW",
            "ASK",
            false,
            false,
        );
        assert_eq!(notif_need_os.action, PermissionAction::PromptAndroid);

        let notif_allow = evaluate_site_permission_policy(
            "https://news.example.com/",
            "NOTIFICATIONS",
            "ALLOW",
            "ASK",
            false,
            true,
        );
        assert_eq!(notif_allow.action, PermissionAction::Allow);

        // Unknown resources denied
        let unknown = evaluate_site_permission_policy(
            "https://example.com/",
            "MIDI_SYSEX",
            "ALLOW",
            "ALLOW",
            false,
            true,
        );
        assert_eq!(unknown.action, PermissionAction::Deny);
    }

    #[test]
    fn detects_cross_origin_redirects() {
        assert!(is_same_origin(
            "https://example.com/a",
            "https://example.com:443/b"
        ));
        assert!(!is_same_origin(
            "https://example.com/a",
            "https://sub.example.com/a"
        ));
        assert!(!is_same_origin(
            "https://example.com/a",
            "http://example.com/a"
        ));
    }
}
