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

    if is_private && perm == "NOTIFICATIONS" {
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
}
