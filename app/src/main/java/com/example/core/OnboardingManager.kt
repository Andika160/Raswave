package com.example.core

/**
 * First-launch onboarding state machine and eligibility policy.
 * Delegates decisions to rust_core via [NativeBridge] when the updated native
 * symbol is present, with a 1:1 Kotlin fallback for JVM tests and older prebuilt .so builds.
 */
enum class OnboardingStep(
    val index: Int,
    val code: String,
    val progressPct: Int,
    val canGoBack: Boolean,
    val canSkip: Boolean
) {
    WELCOME(index = 0, code = "WELCOME", progressPct = 25, canGoBack = false, canSkip = true),
    SEARCH_ENGINE(index = 1, code = "SEARCH_ENGINE", progressPct = 50, canGoBack = true, canSkip = true),
    PERSONALIZE(index = 2, code = "PERSONALIZE", progressPct = 75, canGoBack = true, canSkip = true),
    READY(index = 3, code = "READY", progressPct = 100, canGoBack = true, canSkip = false);

    companion object {
        fun fromIndex(index: Int): OnboardingStep =
            entries.firstOrNull { it.index == index } ?: if (index <= 0) WELCOME else READY

        fun fromCode(code: String): OnboardingStep =
            entries.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) } ?: WELCOME
    }
}

enum class OnboardingAction(val code: String) {
    NEXT("NEXT"),
    BACK("BACK"),
    SKIP("SKIP"),
    COMPLETE("COMPLETE"),
    RESTART("RESTART")
}

data class OnboardingDecision(
    val nextStep: OnboardingStep,
    val shouldExit: Boolean,
    val markCompleted: Boolean,
    val progressPct: Int,
    val canGoBack: Boolean,
    val canSkip: Boolean
)

object OnboardingManager {

    const val PREF_KEY_COMPLETED = "onboardingCompleted"

    fun shouldShowOnboarding(
        completed: Boolean,
        hasExistingUserData: Boolean,
        forceRestart: Boolean = false
    ): Boolean {
        NativeBridge.shouldShowOnboarding(completed, hasExistingUserData, forceRestart)?.let { return it }
        if (forceRestart) return true
        return !completed && !hasExistingUserData
    }

    fun evaluateTransition(
        currentStep: OnboardingStep,
        action: OnboardingAction
    ): OnboardingDecision {
        NativeBridge.evaluateOnboardingTransition(currentStep.index, action.code)?.let { native ->
            return OnboardingDecision(
                nextStep = OnboardingStep.fromIndex(native.stepIndex),
                shouldExit = native.shouldExit,
                markCompleted = native.markCompleted,
                progressPct = native.progressPct,
                canGoBack = native.canGoBack,
                canSkip = native.canSkip
            )
        }
        return evaluateTransitionFallback(currentStep, action)
    }

    internal fun evaluateTransitionFallback(
        currentStep: OnboardingStep,
        action: OnboardingAction
    ): OnboardingDecision = when (action) {
        OnboardingAction.NEXT -> when (currentStep) {
            OnboardingStep.WELCOME -> staying(OnboardingStep.SEARCH_ENGINE)
            OnboardingStep.SEARCH_ENGINE -> staying(OnboardingStep.PERSONALIZE)
            OnboardingStep.PERSONALIZE -> staying(OnboardingStep.READY)
            OnboardingStep.READY -> exitingCompleted()
        }
        OnboardingAction.BACK -> when (currentStep) {
            OnboardingStep.WELCOME -> staying(OnboardingStep.WELCOME)
            OnboardingStep.SEARCH_ENGINE -> staying(OnboardingStep.WELCOME)
            OnboardingStep.PERSONALIZE -> staying(OnboardingStep.SEARCH_ENGINE)
            OnboardingStep.READY -> staying(OnboardingStep.PERSONALIZE)
        }
        OnboardingAction.SKIP -> when (currentStep) {
            OnboardingStep.WELCOME, OnboardingStep.READY -> exitingCompleted()
            OnboardingStep.SEARCH_ENGINE -> staying(OnboardingStep.PERSONALIZE)
            OnboardingStep.PERSONALIZE -> staying(OnboardingStep.READY)
        }
        OnboardingAction.COMPLETE -> exitingCompleted()
        OnboardingAction.RESTART -> staying(OnboardingStep.WELCOME)
    }

    fun normalizeSearchEngine(rawCode: String): SearchEngine {
        val code = NativeBridge.normalizeOnboardingChoices(rawCode, ThemeMode.SYSTEM.name)?.first
            ?: normalizeSearchEngineCodeFallback(rawCode)
        return SearchEngine.entries.firstOrNull { it.name == code } ?: SearchEngine.DUCKDUCKGO
    }

    fun normalizeThemeMode(rawCode: String): ThemeMode {
        val code = NativeBridge.normalizeOnboardingChoices(SearchEngine.DUCKDUCKGO.name, rawCode)?.second
            ?: normalizeThemeModeCodeFallback(rawCode)
        return ThemeMode.entries.firstOrNull { it.name == code } ?: ThemeMode.SYSTEM
    }

    fun validateChoices(
        searchEngine: SearchEngine,
        themeMode: ThemeMode
    ): Pair<SearchEngine, ThemeMode> {
        val pair = NativeBridge.normalizeOnboardingChoices(searchEngine.name, themeMode.name)
            ?: (normalizeSearchEngineCodeFallback(searchEngine.name) to normalizeThemeModeCodeFallback(themeMode.name))
        val engine = SearchEngine.entries.firstOrNull { it.name == pair.first } ?: SearchEngine.DUCKDUCKGO
        val theme = ThemeMode.entries.firstOrNull { it.name == pair.second } ?: ThemeMode.SYSTEM
        return engine to theme
    }

    internal fun normalizeSearchEngineCodeFallback(raw: String): String =
        when (raw.trim().uppercase()) {
            "DUCKDUCKGO", "BRAVE", "BING", "GOOGLE", "STARTPAGE", "YAHOO", "YANDEX" -> raw.trim().uppercase()
            else -> "DUCKDUCKGO"
        }

    internal fun normalizeThemeModeCodeFallback(raw: String): String =
        when (raw.trim().uppercase()) {
            "LIGHT", "DARK", "SYSTEM" -> raw.trim().uppercase()
            else -> "SYSTEM"
        }

    private fun staying(step: OnboardingStep) = OnboardingDecision(
        nextStep = step,
        shouldExit = false,
        markCompleted = false,
        progressPct = step.progressPct,
        canGoBack = step.canGoBack,
        canSkip = step.canSkip
    )

    private fun exitingCompleted() = OnboardingDecision(
        nextStep = OnboardingStep.READY,
        shouldExit = true,
        markCompleted = true,
        progressPct = 100,
        canGoBack = true,
        canSkip = false
    )
}
