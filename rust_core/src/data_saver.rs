use crate::tracker::{extract_host, is_same_site};

const OAUTH_PATH_HINTS: &[&str] = &[
    "/oauth",
    "/auth",
    "/signin",
    "/login",
    "/sso",
    "/accounts/login",
    "/dialog/oauth",
];

const OAUTH_HOST_HINTS: &[&str] = &[
    "accounts.google.com",
    "login.microsoftonline.com",
    "appleid.apple.com",
    "github.com",
    "www.facebook.com",
    "auth0.com",
];

/// Returns true when a user-tapped link should open in a separate tab instead of
/// hijacking the current tab, while keeping same-site browsing and OAuth/SSO flows inline.
pub fn should_open_cross_site_in_new_tab(
    current_url: &str,
    target_url: &str,
    is_user_gesture: bool,
    open_external_in_new_tab: bool,
) -> bool {
    if !open_external_in_new_tab || !is_user_gesture {
        return false;
    }

    let target_lower = target_url.trim().to_ascii_lowercase();
    if !target_lower.starts_with("http://") && !target_lower.starts_with("https://") {
        return false;
    }

    let current_lower = current_url.trim().to_ascii_lowercase();
    if current_lower.is_empty()
        || current_lower.starts_with("about:")
        || current_lower.starts_with("data:")
        || current_lower.starts_with("file:")
    {
        return false;
    }

    let current_host = extract_host(&current_lower);
    let target_host = extract_host(&target_lower);
    if is_same_site(&current_host, &target_host) {
        return false;
    }

    // Never disrupt OAuth / SSO sign-in redirects by isolating them in a new tab.
    if OAUTH_HOST_HINTS.iter().any(|h| {
        target_host == *h
            || (target_host.len() > h.len()
                && target_host.ends_with(h)
                && target_host.as_bytes()[target_host.len() - h.len() - 1] == b'.')
    }) && OAUTH_PATH_HINTS.iter().any(|p| target_lower.contains(p))
    {
        return false;
    }
    if OAUTH_PATH_HINTS.iter().any(|p| current_lower.contains(p)) {
        return false;
    }

    true
}

#[inline]
fn ends_with_ascii_ignore_case(haystack: &str, lower_suffix: &str) -> bool {
    let h = haystack.as_bytes();
    let s = lower_suffix.as_bytes();
    if h.len() < s.len() {
        return false;
    }
    h[h.len() - s.len()..]
        .iter()
        .zip(s.iter())
        .all(|(a, b)| a.to_ascii_lowercase() == *b)
}

/// Estimates bytes saved when Data Saver blocks heavy non-essential subresources.
/// Returns `0` when the request should be allowed.
pub fn estimate_data_saver_blocked_bytes(
    request_url: &str,
    is_main_frame: bool,
    data_saver_enabled: bool,
    block_images: bool,
) -> u64 {
    if is_main_frame || !data_saver_enabled {
        return 0;
    }

    let clean = request_url
        .split('#')
        .next()
        .unwrap_or(request_url)
        .split('?')
        .next()
        .unwrap_or(request_url)
        .trim();

    if ends_with_ascii_ignore_case(clean, ".woff2")
        || ends_with_ascii_ignore_case(clean, ".woff")
        || ends_with_ascii_ignore_case(clean, ".ttf")
        || ends_with_ascii_ignore_case(clean, ".otf")
    {
        return 64 * 1024;
    }

    if ends_with_ascii_ignore_case(clean, ".mp4")
        || ends_with_ascii_ignore_case(clean, ".webm")
        || ends_with_ascii_ignore_case(clean, ".m3u8")
        || ends_with_ascii_ignore_case(clean, ".mpd")
        || ends_with_ascii_ignore_case(clean, ".m4s")
        || ends_with_ascii_ignore_case(clean, ".ts")
    {
        return 256 * 1024;
    }

    if block_images
        && (ends_with_ascii_ignore_case(clean, ".jpg")
            || ends_with_ascii_ignore_case(clean, ".jpeg")
            || ends_with_ascii_ignore_case(clean, ".png")
            || ends_with_ascii_ignore_case(clean, ".webp")
            || ends_with_ascii_ignore_case(clean, ".gif")
            || ends_with_ascii_ignore_case(clean, ".avif")
            || ends_with_ascii_ignore_case(clean, ".bmp"))
    {
        return 96 * 1024;
    }

    0
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn opens_cross_site_links_but_preserves_same_site_and_oauth() {
        assert!(should_open_cross_site_in_new_tab(
            "https://news.example.com/a",
            "https://docs.other.org/b",
            true,
            true
        ));
        assert!(!should_open_cross_site_in_new_tab(
            "https://www.example.co.id/a",
            "https://cdn.example.co.id/b",
            true,
            true
        ));
        assert!(!should_open_cross_site_in_new_tab(
            "https://app.example.com/",
            "https://accounts.google.com/o/oauth2/auth",
            true,
            true
        ));
        assert!(!should_open_cross_site_in_new_tab(
            "https://news.example.com/a",
            "https://docs.other.org/b",
            false,
            true
        ));
    }

    #[test]
    fn estimates_blocked_bytes_accurately() {
        assert_eq!(
            estimate_data_saver_blocked_bytes("https://cdn.x/font.woff2?v=1", false, true, false),
            64 * 1024
        );
        assert_eq!(
            estimate_data_saver_blocked_bytes("https://cdn.x/seg.m4s", false, true, false),
            256 * 1024
        );
        assert_eq!(
            estimate_data_saver_blocked_bytes("https://cdn.x/pic.webp", false, true, false),
            0
        );
        assert_eq!(
            estimate_data_saver_blocked_bytes("https://cdn.x/pic.webp", false, true, true),
            96 * 1024
        );
        assert_eq!(
            estimate_data_saver_blocked_bytes("https://cdn.x/video.mp4", true, true, true),
            0
        );
    }
}
