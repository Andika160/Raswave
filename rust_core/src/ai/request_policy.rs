//! Request policy validation, AI mode checks, model allowlist, and bounded rate limiting
//! for Raswave AI Mode.

pub const DEFAULT_MAX_PROMPT_CHARS: usize = 4_000;
pub const DEFAULT_MIN_REQUEST_INTERVAL_MS: u64 = 1_500;
pub const DEFAULT_MAX_ACTIVE_CONVERSATIONS: usize = 30;
pub const DEFAULT_MAX_TURNS_IN_CONTEXT: usize = 16;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AiModeKind {
    Search,
    AskPage,
    SummarizePage,
    ExplainPage,
    ExplainSelection,
    ComparePages,
    FollowUp,
}

impl AiModeKind {
    pub fn from_code(code: &str) -> Option<Self> {
        match code.trim().to_ascii_uppercase().as_str() {
            "SEARCH" | "AI_SEARCH" => Some(Self::Search),
            "ASK_PAGE" => Some(Self::AskPage),
            "SUMMARIZE_PAGE" | "SUMMARIZE" => Some(Self::SummarizePage),
            "EXPLAIN_PAGE" | "EXPLAIN" => Some(Self::ExplainPage),
            "EXPLAIN_SELECTION" | "SELECTION" => Some(Self::ExplainSelection),
            "COMPARE_PAGES" | "COMPARE" => Some(Self::ComparePages),
            "FOLLOW_UP" | "CHAT" => Some(Self::FollowUp),
            _ => None,
        }
    }

    pub fn code(self) -> &'static str {
        match self {
            Self::Search => "SEARCH",
            Self::AskPage => "ASK_PAGE",
            Self::SummarizePage => "SUMMARIZE_PAGE",
            Self::ExplainPage => "EXPLAIN_PAGE",
            Self::ExplainSelection => "EXPLAIN_SELECTION",
            Self::ComparePages => "COMPARE_PAGES",
            Self::FollowUp => "FOLLOW_UP",
        }
    }

    pub fn requires_page_context(self) -> bool {
        matches!(
            self,
            Self::AskPage
                | Self::SummarizePage
                | Self::ExplainPage
                | Self::ExplainSelection
                | Self::ComparePages
        )
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AiPolicyInput<'a> {
    pub prompt: &'a str,
    pub mode_code: &'a str,
    pub model_id: &'a str,
    pub is_private_tab: bool,
    pub includes_page_context: bool,
    pub user_consented_page_send: bool,
    pub now_ms: u64,
    pub last_request_ms: u64,
    pub max_prompt_chars: usize,
    pub min_interval_ms: u64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AiPolicyDecision {
    pub allowed: bool,
    pub error_code: &'static str,
    pub reason: String,
    pub retry_after_ms: u64,
    pub normalized_prompt: String,
}

impl AiPolicyDecision {
    fn allow(normalized_prompt: String) -> Self {
        Self {
            allowed: true,
            error_code: "OK",
            reason: String::new(),
            retry_after_ms: 0,
            normalized_prompt,
        }
    }

    fn deny(error_code: &'static str, reason: impl Into<String>, retry_after_ms: u64) -> Self {
        Self {
            allowed: false,
            error_code,
            reason: reason.into(),
            retry_after_ms,
            normalized_prompt: String::new(),
        }
    }
}

pub const DEFAULT_MAX_IMAGE_BYTES: u64 = 4 * 1024 * 1024;

/// Checks whether a Gemini model ID is in the supported Firebase AI Logic / on-device allowlist.
pub fn is_allowed_model_id(model_id: &str) -> bool {
    matches!(
        model_id.trim(),
        "gemini-4-hydrogen"
            | "gemini-3.5-flash-lite"
            | "gemini-3.8-flash"
            | "gemini-nano-ondevice"
    )
}

/// Validates image attachment MIME type and byte size before multimodal Gemini upload.
pub fn validate_image_attachment(mime_type: &str, size_bytes: u64) -> &'static str {
    let normalized = mime_type.trim().to_ascii_lowercase();
    let mime_ok = matches!(
        normalized.as_str(),
        "image/jpeg" | "image/jpg" | "image/png" | "image/webp" | "image/heic" | "image/heif"
    );
    if !mime_ok {
        return "UNSUPPORTED_IMAGE_TYPE";
    }
    if size_bytes == 0 {
        return "EMPTY_IMAGE";
    }
    if size_bytes > DEFAULT_MAX_IMAGE_BYTES {
        return "IMAGE_TOO_LARGE";
    }
    "OK"
}

/// Strips dangerous control characters (except newlines and tabs) and trims surrounding whitespace.
fn normalize_prompt_text(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len().min(DEFAULT_MAX_PROMPT_CHARS));
    for ch in raw.chars() {
        if ch == '\n' || ch == '\t' || (!ch.is_control() && ch != '\u{202E}' && ch != '\u{202D}') {
            out.push(ch);
        }
    }
    out.trim().to_string()
}

/// Evaluates all safety, privacy, length, mode, model, and rate-limit policies before an AI call.
pub fn evaluate_request_policy(input: &AiPolicyInput<'_>) -> AiPolicyDecision {
    let mode = match AiModeKind::from_code(input.mode_code) {
        Some(m) => m,
        None => {
            return AiPolicyDecision::deny("INVALID_MODE", "Unsupported AI Mode action.", 0);
        }
    };

    if !is_allowed_model_id(input.model_id) {
        return AiPolicyDecision::deny(
            "MODEL_NOT_ALLOWED",
            "Selected model is not permitted by Raswave policy.",
            0,
        );
    }

    let sends_page_data = input.includes_page_context || mode.requires_page_context();
    if input.is_private_tab && sends_page_data {
        return AiPolicyDecision::deny(
            "PRIVATE_TAB_BLOCKED",
            "Private Browsing tab content cannot be sent to Gemini AI.",
            0,
        );
    }

    if sends_page_data && !input.user_consented_page_send {
        return AiPolicyDecision::deny(
            "CONSENT_REQUIRED",
            "User consent is required before sending webpage content to AI.",
            0,
        );
    }

    let normalized = normalize_prompt_text(input.prompt);
    if normalized.is_empty() {
        return AiPolicyDecision::deny("EMPTY_PROMPT", "Prompt cannot be empty.", 0);
    }

    let max_chars = if input.max_prompt_chars == 0 {
        DEFAULT_MAX_PROMPT_CHARS
    } else {
        input.max_prompt_chars
    };
    let char_count = normalized.chars().count();
    if char_count > max_chars {
        return AiPolicyDecision::deny(
            "PROMPT_TOO_LONG",
            format!("Prompt exceeds maximum length ({char_count}/{max_chars} chars)."),
            0,
        );
    }

    let min_interval = if input.min_interval_ms == 0 {
        DEFAULT_MIN_REQUEST_INTERVAL_MS
    } else {
        input.min_interval_ms
    };
    if input.last_request_ms > 0 && input.now_ms >= input.last_request_ms {
        let elapsed = input.now_ms - input.last_request_ms;
        if elapsed < min_interval {
            let wait = min_interval - elapsed;
            return AiPolicyDecision::deny(
                "RATE_LIMITED",
                "Please wait a moment before sending another AI request.",
                wait,
            );
        }
    }

    AiPolicyDecision::allow(normalized)
}

/// Lightweight bounded in-memory sliding cooldown rate limiter.
#[derive(Debug, Clone)]
pub struct RateLimiter {
    last_request_ms: u64,
    min_interval_ms: u64,
    window_start_ms: u64,
    window_count: u32,
    max_per_minute: u32,
}

/// Snapshot of local in-app rate-limiter consumption (never fabricates server-side quotas).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct AiQuotaSnapshot {
    pub used_rpm: u32,
    pub max_rpm: u32,
    pub remaining_rpm: u32,
    pub cooldown_remaining_ms: u64,
    pub window_reset_ms: u64,
}

impl RateLimiter {
    pub fn new(min_interval_ms: u64, max_per_minute: u32) -> Self {
        Self {
            last_request_ms: 0,
            min_interval_ms: min_interval_ms.max(250),
            window_start_ms: 0,
            window_count: 0,
            max_per_minute: max_per_minute.max(1),
        }
    }

    pub fn try_acquire(&mut self, now_ms: u64) -> Result<(), u64> {
        if self.last_request_ms > 0 && now_ms >= self.last_request_ms {
            let elapsed = now_ms - self.last_request_ms;
            if elapsed < self.min_interval_ms {
                return Err(self.min_interval_ms - elapsed);
            }
        }
        if self.window_start_ms == 0 || now_ms.saturating_sub(self.window_start_ms) >= 60_000 {
            self.window_start_ms = now_ms;
            self.window_count = 0;
        }
        if self.window_count >= self.max_per_minute {
            let elapsed = now_ms.saturating_sub(self.window_start_ms);
            return Err(60_000u64.saturating_sub(elapsed).max(1_000));
        }
        self.last_request_ms = now_ms;
        self.window_count += 1;
        Ok(())
    }

    pub fn snapshot(&self, now_ms: u64) -> AiQuotaSnapshot {
        let window_expired = self.window_start_ms == 0 || now_ms.saturating_sub(self.window_start_ms) >= 60_000;
        let used = if window_expired { 0 } else { self.window_count.min(self.max_per_minute) };
        let window_reset_ms = if window_expired {
            0
        } else {
            60_000u64.saturating_sub(now_ms.saturating_sub(self.window_start_ms))
        };
        let cooldown = if self.last_request_ms > 0 && now_ms >= self.last_request_ms {
            self.min_interval_ms.saturating_sub(now_ms - self.last_request_ms)
        } else {
            0
        };
        AiQuotaSnapshot {
            used_rpm: used,
            max_rpm: self.max_per_minute,
            remaining_rpm: self.max_per_minute.saturating_sub(used),
            cooldown_remaining_ms: cooldown,
            window_reset_ms,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn base_input<'a>(prompt: &'a str) -> AiPolicyInput<'a> {
        AiPolicyInput {
            prompt,
            mode_code: "SEARCH",
            model_id: "gemini-4-hydrogen",
            is_private_tab: false,
            includes_page_context: false,
            user_consented_page_send: false,
            now_ms: 10_000,
            last_request_ms: 0,
            max_prompt_chars: DEFAULT_MAX_PROMPT_CHARS,
            min_interval_ms: DEFAULT_MIN_REQUEST_INTERVAL_MS,
        }
    }

    #[test]
    fn allows_valid_search_prompt() {
        let decision = evaluate_request_policy(&base_input("  Apa itu Rust?  "));
        assert!(decision.allowed);
        assert_eq!(decision.error_code, "OK");
        assert_eq!(decision.normalized_prompt, "Apa itu Rust?");
    }

    #[test]
    fn rejects_empty_and_control_only_prompt() {
        let decision = evaluate_request_policy(&base_input("   \u{0000}\u{0007}\u{202E}  "));
        assert!(!decision.allowed);
        assert_eq!(decision.error_code, "EMPTY_PROMPT");
    }

    #[test]
    fn rejects_prompt_exceeding_boundary() {
        let long_prompt = "a".repeat(DEFAULT_MAX_PROMPT_CHARS + 1);
        let decision = evaluate_request_policy(&base_input(&long_prompt));
        assert!(!decision.allowed);
        assert_eq!(decision.error_code, "PROMPT_TOO_LONG");
    }

    #[test]
    fn allows_prompt_at_exact_boundary() {
        let exact_prompt = "x".repeat(DEFAULT_MAX_PROMPT_CHARS);
        let decision = evaluate_request_policy(&base_input(&exact_prompt));
        assert!(decision.allowed);
    }

    #[test]
    fn blocks_private_tab_page_context() {
        let mut input = base_input("Summarize this");
        input.mode_code = "SUMMARIZE_PAGE";
        input.is_private_tab = true;
        input.includes_page_context = true;
        input.user_consented_page_send = true;
        let decision = evaluate_request_policy(&input);
        assert!(!decision.allowed);
        assert_eq!(decision.error_code, "PRIVATE_TAB_BLOCKED");
    }

    #[test]
    fn requires_consent_before_sending_page() {
        let mut input = base_input("Explain this");
        input.mode_code = "EXPLAIN_PAGE";
        input.includes_page_context = true;
        input.user_consented_page_send = false;
        let decision = evaluate_request_policy(&input);
        assert!(!decision.allowed);
        assert_eq!(decision.error_code, "CONSENT_REQUIRED");
    }

    #[test]
    fn rejects_deprecated_or_unknown_model() {
        let mut input = base_input("Hello");
        input.model_id = "gemini-1.5-flash";
        let decision = evaluate_request_policy(&input);
        assert!(!decision.allowed);
        assert_eq!(decision.error_code, "MODEL_NOT_ALLOWED");
    }

    #[test]
    fn enforces_cooldown_rate_limit() {
        let mut input = base_input("Follow up");
        input.last_request_ms = 9_200;
        input.now_ms = 10_000;
        let decision = evaluate_request_policy(&input);
        assert!(!decision.allowed);
        assert_eq!(decision.error_code, "RATE_LIMITED");
        assert_eq!(decision.retry_after_ms, 700);
    }

    #[test]
    fn limiter_blocks_burst_over_minute_cap() {
        let mut limiter = RateLimiter::new(500, 2);
        assert!(limiter.try_acquire(1_000).is_ok());
        assert!(limiter.try_acquire(2_000).is_ok());
        assert!(limiter.try_acquire(3_000).is_err());
        assert!(limiter.try_acquire(62_000).is_ok());
    }

    #[test]
    fn validates_image_attachments_mime_and_size() {
        assert_eq!(validate_image_attachment("image/jpeg", 1024), "OK");
        assert_eq!(validate_image_attachment("IMAGE/PNG", 2048), "OK");
        assert_eq!(validate_image_attachment("image/webp", DEFAULT_MAX_IMAGE_BYTES), "OK");
        assert_eq!(validate_image_attachment("image/jpg", 512), "OK");
        assert_eq!(validate_image_attachment("image/heic", 1024), "OK");
        assert_eq!(validate_image_attachment("image/heif", 1024), "OK");
        assert_eq!(validate_image_attachment("application/pdf", 1024), "UNSUPPORTED_IMAGE_TYPE");
        assert_eq!(validate_image_attachment("image/svg+xml", 1024), "UNSUPPORTED_IMAGE_TYPE");
        assert_eq!(validate_image_attachment("image/jpeg", 0), "EMPTY_IMAGE");
        assert_eq!(
            validate_image_attachment("image/jpeg", DEFAULT_MAX_IMAGE_BYTES + 1),
            "IMAGE_TOO_LARGE"
        );
    }
}
