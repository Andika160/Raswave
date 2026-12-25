pub mod adblock;
pub mod data_saver;
pub mod dns;
pub mod download;
pub mod extension;
pub mod favicon;
pub mod jni_bridge;
pub mod memory;
pub mod security;
pub mod tracker;
pub mod updater;

pub use adblock::{FilterCategory, FilterDecision, FilterEngine, FilterFlags};
pub use data_saver::{estimate_data_saver_blocked_bytes, should_open_cross_site_in_new_tab};
pub use dns::{is_sinkhole_ip, parse_doh_json_response, DnsCache, DohAnswer};
pub use download::{
    build_mime_candidates, format_bytes, guess_file_name, is_apk_file, resolve_mime_for_file_name,
    sha256_hex,
};
pub use extension::{
    match_single_pattern, matches_any_pattern, parse_user_script, ParsedUserScript, RunAt,
};
pub use favicon::{extract_icon_candidates, parse_search_suggestions};
pub use memory::{
    parse_tab_snapshots_tsv, select_tabs_to_suspend, MemoryMode, MemoryPolicy, TabSnapshot,
};
pub use security::{build_privacy_headers, classify_url_risk, UrlRisk};
pub use tracker::{
    extract_host, is_private_or_local_host, is_same_site, normalize_host, percent_decode,
    percent_encode_query, registrable_domain, ProtectionLevel, UrlSanitizer,
};
pub use updater::{
    compare_semver, parse_github_latest_release, parse_tag_to_version_code, GithubReleaseInfo,
};
