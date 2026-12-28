pub mod context_sanitizer;
pub mod request_policy;
pub mod response_parser;

pub use context_sanitizer::{
    format_untrusted_page_block, sanitize_page_context, truncate_utf8_chars, SanitizedPageContext,
    DEFAULT_MAX_PAGE_CONTEXT_CHARS, DEFAULT_MAX_SELECTION_CHARS,
};
pub use request_policy::{
    evaluate_request_policy, is_allowed_model_id, validate_image_attachment, AiModeKind,
    AiPolicyDecision, AiPolicyInput, RateLimiter, DEFAULT_MAX_IMAGE_BYTES,
    DEFAULT_MAX_PROMPT_CHARS, DEFAULT_MIN_REQUEST_INTERVAL_MS,
};
pub use response_parser::{
    dedupe_and_validate_sources, normalize_grounding_status, parse_followup_suggestions,
    strip_markdown_for_speech, validate_source_url, GroundingStatus, NormalizedAiSource,
};
