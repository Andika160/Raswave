//! Pure, zero-bloat first-launch onboarding state machine and eligibility policy.
//!
//! Handles:
//! - First-launch vs. app-update eligibility so upgraded users are never re-onboarded.
//! - Deterministic 4-step transition logic (Welcome -> Search Engine -> Personalize -> Ready).
//! - Validation and normalization of persisted SearchEngine & ThemeMode codes.

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum OnboardingStep {
    Welcome = 0,
    SearchEngine = 1,
    Personalize = 2,
    Ready = 3,
}

impl OnboardingStep {
    pub fn from_u8(value: u8) -> Self {
        match value {
            0 => Self::Welcome,
            1 => Self::SearchEngine,
            2 => Self::Personalize,
            _ => Self::Ready,
        }
    }

    pub fn index(self) -> u8 {
        self as u8
    }

    pub fn code(self) -> &'static str {
        match self {
            Self::Welcome => "WELCOME",
            Self::SearchEngine => "SEARCH_ENGINE",
            Self::Personalize => "PERSONALIZE",
            Self::Ready => "READY",
        }
    }

    pub fn progress_pct(self) -> u8 {
        match self {
            Self::Welcome => 25,
            Self::SearchEngine => 50,
            Self::Personalize => 75,
            Self::Ready => 100,
        }
    }

    pub fn can_go_back(self) -> bool {
        !matches!(self, Self::Welcome)
    }

    pub fn can_skip(self) -> bool {
        !matches!(self, Self::Ready)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum OnboardingAction {
    Next,
    Back,
    Skip,
    Complete,
    Restart,
}

impl OnboardingAction {
    pub fn from_code(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "BACK" | "PREV" | "PREVIOUS" => Self::Back,
            "SKIP" => Self::Skip,
            "COMPLETE" | "FINISH" | "START_BROWSING" => Self::Complete,
            "RESTART" | "RESET" => Self::Restart,
            _ => Self::Next,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct OnboardingDecision {
    pub next_step: OnboardingStep,
    pub should_exit: bool,
    pub mark_completed: bool,
    pub progress_pct: u8,
    pub can_go_back: bool,
    pub can_skip: bool,
}

impl OnboardingDecision {
    #[inline]
    fn staying(step: OnboardingStep) -> Self {
        Self {
            next_step: step,
            should_exit: false,
            mark_completed: false,
            progress_pct: step.progress_pct(),
            can_go_back: step.can_go_back(),
            can_skip: step.can_skip(),
        }
    }

    #[inline]
    fn exiting_completed(step: OnboardingStep) -> Self {
        Self {
            next_step: step,
            should_exit: true,
            mark_completed: true,
            progress_pct: 100,
            can_go_back: step.can_go_back(),
            can_skip: false,
        }
    }
}

/// Determines whether onboarding should be displayed on startup or restart.
///
/// - `force_restart`: always shows onboarding (Settings -> Restart Onboarding).
/// - `completed`: never shows onboarding again, including after app updates.
/// - `has_existing_user_data`: protects existing users upgrading from pre-onboarding
///   versions so they are never interrupted on update.
pub fn should_show_onboarding(
    completed: bool,
    has_existing_user_data: bool,
    force_restart: bool,
) -> bool {
    if force_restart {
        return true;
    }
    if completed || has_existing_user_data {
        return false;
    }
    true
}

/// Evaluates the next onboarding state for a given step index and action code.
pub fn evaluate_onboarding_transition(current_step: u8, action_code: &str) -> OnboardingDecision {
    let step = OnboardingStep::from_u8(current_step);
    let action = OnboardingAction::from_code(action_code);

    match action {
        OnboardingAction::Next => match step {
            OnboardingStep::Welcome => OnboardingDecision::staying(OnboardingStep::SearchEngine),
            OnboardingStep::SearchEngine => OnboardingDecision::staying(OnboardingStep::Personalize),
            OnboardingStep::Personalize => OnboardingDecision::staying(OnboardingStep::Ready),
            OnboardingStep::Ready => OnboardingDecision::exiting_completed(OnboardingStep::Ready),
        },
        OnboardingAction::Back => match step {
            OnboardingStep::Welcome => OnboardingDecision::staying(OnboardingStep::Welcome),
            OnboardingStep::SearchEngine => OnboardingDecision::staying(OnboardingStep::Welcome),
            OnboardingStep::Personalize => OnboardingDecision::staying(OnboardingStep::SearchEngine),
            OnboardingStep::Ready => OnboardingDecision::staying(OnboardingStep::Personalize),
        },
        OnboardingAction::Skip => match step {
            // Skipping from Welcome jumps directly into the browser with sensible defaults.
            OnboardingStep::Welcome | OnboardingStep::Ready => {
                OnboardingDecision::exiting_completed(OnboardingStep::Ready)
            }
            // Skipping an optional setup step moves cleanly to the next step.
            OnboardingStep::SearchEngine => OnboardingDecision::staying(OnboardingStep::Personalize),
            OnboardingStep::Personalize => OnboardingDecision::staying(OnboardingStep::Ready),
        },
        OnboardingAction::Complete => OnboardingDecision::exiting_completed(OnboardingStep::Ready),
        OnboardingAction::Restart => OnboardingDecision::staying(OnboardingStep::Welcome),
    }
}

/// Normalizes a search engine enum code to a supported Raswave default search engine.
pub fn normalize_search_engine_code(raw: &str) -> &'static str {
    match raw.trim().to_ascii_uppercase().as_str() {
        "DUCKDUCKGO" => "DUCKDUCKGO",
        "BRAVE" => "BRAVE",
        "BING" => "BING",
        "GOOGLE" => "GOOGLE",
        "STARTPAGE" => "STARTPAGE",
        "YAHOO" => "YAHOO",
        "YANDEX" => "YANDEX",
        _ => "DUCKDUCKGO",
    }
}

/// Normalizes a theme mode enum code to a supported Raswave appearance mode.
pub fn normalize_theme_mode_code(raw: &str) -> &'static str {
    match raw.trim().to_ascii_uppercase().as_str() {
        "LIGHT" => "LIGHT",
        "DARK" => "DARK",
        "SYSTEM" => "SYSTEM",
        _ => "SYSTEM",
    }
}

/// Validates and normalizes onboarding preferences for final summary and persistence.
pub fn validate_onboarding_summary(
    search_engine: &str,
    theme_mode: &str,
) -> (&'static str, &'static str) {
    (
        normalize_search_engine_code(search_engine),
        normalize_theme_mode_code(theme_mode),
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn eligibility_respects_fresh_install_upgrade_completion_and_restart() {
        assert!(should_show_onboarding(false, false, false));
        assert!(!should_show_onboarding(false, true, false)); // upgrade from pre-onboarding version
        assert!(!should_show_onboarding(true, false, false)); // already completed
        assert!(!should_show_onboarding(true, true, false)); // completed + updated
        assert!(should_show_onboarding(true, true, true)); // explicit restart from Settings
        assert!(should_show_onboarding(true, false, true));
    }

    #[test]
    fn forward_and_backward_transitions_cover_all_four_steps() {
        let s1 = evaluate_onboarding_transition(0, "NEXT");
        assert_eq!(s1.next_step, OnboardingStep::SearchEngine);
        assert!(!s1.should_exit);
        assert!(!s1.mark_completed);
        assert_eq!(s1.progress_pct, 50);
        assert!(s1.can_go_back);
        assert!(s1.can_skip);

        let s2 = evaluate_onboarding_transition(1, "NEXT");
        assert_eq!(s2.next_step, OnboardingStep::Personalize);
        assert_eq!(s2.progress_pct, 75);

        let s3 = evaluate_onboarding_transition(2, "NEXT");
        assert_eq!(s3.next_step, OnboardingStep::Ready);
        assert_eq!(s3.progress_pct, 100);
        assert!(!s3.can_skip);

        let done = evaluate_onboarding_transition(3, "NEXT");
        assert!(done.should_exit);
        assert!(done.mark_completed);

        let back2 = evaluate_onboarding_transition(3, "BACK");
        assert_eq!(back2.next_step, OnboardingStep::Personalize);
        assert!(!back2.should_exit);

        let back0 = evaluate_onboarding_transition(0, "BACK");
        assert_eq!(back0.next_step, OnboardingStep::Welcome);
        assert!(!back0.should_exit);
        assert!(!back0.can_go_back);
    }

    #[test]
    fn skip_complete_and_restart_behave_predictably() {
        let skip_welcome = evaluate_onboarding_transition(0, "SKIP");
        assert!(skip_welcome.should_exit);
        assert!(skip_welcome.mark_completed);

        let skip_search = evaluate_onboarding_transition(1, "SKIP");
        assert_eq!(skip_search.next_step, OnboardingStep::Personalize);
        assert!(!skip_search.should_exit);

        let skip_theme = evaluate_onboarding_transition(2, "SKIP");
        assert_eq!(skip_theme.next_step, OnboardingStep::Ready);
        assert!(!skip_theme.should_exit);

        let complete = evaluate_onboarding_transition(1, "COMPLETE");
        assert!(complete.should_exit);
        assert!(complete.mark_completed);

        let restart = evaluate_onboarding_transition(3, "RESTART");
        assert_eq!(restart.next_step, OnboardingStep::Welcome);
        assert!(!restart.should_exit);
        assert!(!restart.mark_completed);
        assert_eq!(restart.progress_pct, 25);
    }

    #[test]
    fn normalizers_accept_all_supported_codes_and_fallback_safely() {
        assert_eq!(normalize_search_engine_code("brave"), "BRAVE");
        assert_eq!(normalize_search_engine_code(" Startpage "), "STARTPAGE");
        assert_eq!(normalize_search_engine_code("yandex"), "YANDEX");
        assert_eq!(normalize_search_engine_code("unknown_engine"), "DUCKDUCKGO");

        assert_eq!(normalize_theme_mode_code("light"), "LIGHT");
        assert_eq!(normalize_theme_mode_code("DARK"), "DARK");
        assert_eq!(normalize_theme_mode_code("invalid"), "SYSTEM");

        assert_eq!(
            validate_onboarding_summary("google", "dark"),
            ("GOOGLE", "DARK")
        );
        assert_eq!(
            validate_onboarding_summary("", ""),
            ("DUCKDUCKGO", "SYSTEM")
        );
    }
}
