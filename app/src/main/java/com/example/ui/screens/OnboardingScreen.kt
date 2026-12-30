package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.OnboardingStep
import com.example.core.SearchEngine
import com.example.core.ThemeMode
import com.example.ui.components.GroupedSeparator
import com.example.ui.components.InsetGroupedSection
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.RustBlueDark
import com.example.ui.theme.RustBlueLight
import com.example.ui.theme.SafariDarkBg
import com.example.ui.theme.SafariDarkSurface
import com.example.ui.theme.SafariDarkSurfaceVariant
import com.example.ui.theme.SafariLightBg
import com.example.ui.theme.SafariLightSurface
import com.example.ui.theme.SafariLightSurfaceVariant

@Composable
fun OnboardingScreen(
    currentStep: OnboardingStep,
    selectedSearchEngine: SearchEngine,
    selectedThemeMode: ThemeMode,
    reduceMotion: Boolean,
    canExitBackOnWelcome: Boolean = false,
    isDefaultBrowser: Boolean = false,
    onRequestDefaultBrowser: () -> Unit = {},
    onBack: () -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit,
    onSelectSearchEngine: (SearchEngine) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onJumpToStep: (OnboardingStep) -> Unit,
    onStartBrowsing: () -> Unit
) {
    val strings = LocalAppStrings.current
    val bgColor = MaterialTheme.colorScheme.background
    val primaryTint = MaterialTheme.colorScheme.primary
    val backEnabled = currentStep.canGoBack || canExitBackOnWelcome

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .drawBehind {
                if (currentStep == OnboardingStep.WELCOME) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                primaryTint.copy(alpha = 0.08f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.5f, size.height * 0.22f),
                            radius = size.minDimension * 0.68f
                        ),
                        center = Offset(size.width * 0.5f, size.height * 0.22f),
                        radius = size.minDimension * 0.68f
                    )
                }
            }
            .testTag("onboarding_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 520.dp)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                .navigationBarsPadding()
        ) {
            // Minimal top progress bar + optional Skip action
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StepProgressDots(
                    currentStep = currentStep,
                    reduceMotion = reduceMotion
                )

                if (currentStep.canSkip) {
                    TextButton(
                        onClick = onSkip,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("onboarding_skip_button")
                    ) {
                        Text(
                            text = strings.onboardingSkip,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Spacer(Modifier.height(48.dp))
                }
            }

            // Main step content with subtle horizontal transition
            AnimatedContent(
                targetState = currentStep,
                modifier = Modifier.weight(1f),
                transitionSpec = {
                    if (reduceMotion) {
                        fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    } else {
                        val movingForward = targetState.index >= initialState.index
                        val slideIn = slideInHorizontally(
                            animationSpec = tween(260, easing = FastOutSlowInEasing)
                        ) { width -> if (movingForward) width / 8 else -width / 8 }
                        val slideOut = slideOutHorizontally(
                            animationSpec = tween(180, easing = FastOutSlowInEasing)
                        ) { width -> if (movingForward) -width / 10 else width / 10 }
                        (slideIn + fadeIn(tween(240))) togetherWith (slideOut + fadeOut(tween(150)))
                    }
                },
                label = "onboarding_step_transition"
            ) { step ->
                when (step) {
                    OnboardingStep.WELCOME -> WelcomeStepContent()
                    OnboardingStep.SEARCH_ENGINE -> SearchEngineStepContent(
                        selected = selectedSearchEngine,
                        onSelect = onSelectSearchEngine
                    )
                    OnboardingStep.PERSONALIZE -> PersonalizeStepContent(
                        selected = selectedThemeMode,
                        onSelect = onSelectThemeMode
                    )
                    OnboardingStep.READY -> ReadyStepContent(
                        selectedSearchEngine = selectedSearchEngine,
                        selectedThemeMode = selectedThemeMode,
                        isDefaultBrowser = isDefaultBrowser,
                        onChangeSearchEngine = { onJumpToStep(OnboardingStep.SEARCH_ENGINE) },
                        onChangeTheme = { onJumpToStep(OnboardingStep.PERSONALIZE) },
                        onRequestDefaultBrowser = onRequestDefaultBrowser
                    )
                }
            }

            // Consistent bottom navigation bar on every page: Back + Continue/Get Started/Start Browsing
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(
                    onClick = onBack,
                    enabled = backEnabled,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("onboarding_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = strings.onboardingBack,
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                val primaryLabel = when (currentStep) {
                    OnboardingStep.WELCOME -> strings.onboardingGetStarted
                    OnboardingStep.READY -> strings.onboardingStartBrowsing
                    else -> strings.onboardingContinue
                }
                val primaryAction = if (currentStep == OnboardingStep.READY) onStartBrowsing else onNext

                Button(
                    onClick = primaryAction,
                    shape = RoundedCornerShape(14.dp),
                    elevation = ButtonDefaults.buttonElevation(
                        defaultElevation = 0.dp,
                        pressedElevation = 0.dp
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .widthIn(min = 148.dp)
                        .testTag("onboarding_continue_button")
                ) {
                    Text(
                        text = primaryLabel,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1
                    )
                    if (currentStep != OnboardingStep.READY) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StepProgressDots(
    currentStep: OnboardingStep,
    reduceMotion: Boolean
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.testTag("onboarding_progress_indicator")
    ) {
        OnboardingStep.entries.forEach { step ->
            val isActive = step == currentStep
            val isCompleted = step.index < currentStep.index
            val targetWidth = if (isActive) 22.dp else 6.dp
            val width by animateDpAsState(
                targetValue = targetWidth,
                animationSpec = if (reduceMotion) tween(0) else tween(220, easing = FastOutSlowInEasing),
                label = "onboarding_dot_width"
            )
            val color by animateColorAsState(
                targetValue = when {
                    isActive -> MaterialTheme.colorScheme.primary
                    isCompleted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
                    else -> MaterialTheme.colorScheme.outlineVariant
                },
                animationSpec = if (reduceMotion) tween(0) else tween(220),
                label = "onboarding_dot_color"
            )
            Box(
                modifier = Modifier
                    .height(5.dp)
                    .width(width)
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}

@Composable
private fun WelcomeStepContent() {
    val strings = LocalAppStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            modifier = Modifier.size(86.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_raswave_logo),
                contentDescription = "Raswave",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        Spacer(Modifier.height(28.dp))

        Text(
            text = strings.onboardingWelcomeTitle,
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(10.dp))

        Text(
            text = strings.onboardingWelcomeSubtitle,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp)
        )

        Spacer(Modifier.height(40.dp))

        Column(
            modifier = Modifier.widthIn(max = 320.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            QuietFeatureRow(
                icon = Icons.Default.Shield,
                text = strings.onboardingFeaturePrivacy
            )
            QuietFeatureRow(
                icon = Icons.Default.AcUnit,
                text = strings.onboardingFeatureMemory
            )
            QuietFeatureRow(
                icon = Icons.Default.Memory,
                text = strings.onboardingFeatureRust
            )
        }
    }
}

@Composable
private fun QuietFeatureRow(
    icon: ImageVector,
    text: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}

@Composable
private fun SearchEngineStepContent(
    selected: SearchEngine,
    onSelect: (SearchEngine) -> Unit
) {
    val strings = LocalAppStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 12.dp)
    ) {
        Spacer(Modifier.height(16.dp))
        Text(
            text = strings.onboardingSearchTitle,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = strings.onboardingSearchSubtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))

        InsetGroupedSection {
            SearchEngine.entries.forEachIndexed { index, engine ->
                val isSelected = engine == selected
                SearchEngineChoiceRow(
                    engine = engine,
                    isSelected = isSelected,
                    subtitle = if (engine == SearchEngine.DUCKDUCKGO) strings.onboardingSearchPrivacyHint else null,
                    onClick = { onSelect(engine) }
                )
                if (index < SearchEngine.entries.lastIndex) {
                    GroupedSeparator(startPadding = 62.dp)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SearchEngineChoiceRow(
    engine: SearchEngine,
    isSelected: Boolean,
    subtitle: String?,
    onClick: () -> Unit
) {
    val rowBg = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        Color.Transparent
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("onboarding_engine_${engine.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SearchEngineBadge(engine = engine)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = engine.label,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        SelectionRadioDot(selected = isSelected)
    }
}

internal fun searchEngineIconRes(engine: SearchEngine): Int = when (engine) {
    SearchEngine.DUCKDUCKGO -> R.drawable.ic_site_duckduckgo
    SearchEngine.BRAVE -> R.drawable.ic_site_brave
    SearchEngine.BING -> R.drawable.ic_site_bing
    SearchEngine.GOOGLE -> R.drawable.ic_site_google
    SearchEngine.STARTPAGE -> R.drawable.ic_site_startpage
    SearchEngine.YAHOO -> R.drawable.ic_site_yahoo
    SearchEngine.YANDEX -> R.drawable.ic_site_yandex
}

@Composable
private fun SearchEngineBadge(engine: SearchEngine) {
    Surface(
        modifier = Modifier
            .size(32.dp)
            .testTag("onboarding_engine_logo_${engine.name.lowercase()}"),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
    ) {
        Image(
            painter = painterResource(id = searchEngineIconRes(engine)),
            contentDescription = engine.label,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun SelectionRadioDot(selected: Boolean) {
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(
                if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
            ),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(14.dp)
            )
        } else {
            Surface(
                modifier = Modifier.size(20.dp),
                shape = CircleShape,
                color = Color.Transparent,
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            ) {}
        }
    }
}

@Composable
private fun PersonalizeStepContent(
    selected: ThemeMode,
    onSelect: (ThemeMode) -> Unit
) {
    val strings = LocalAppStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 12.dp)
    ) {
        Spacer(Modifier.height(16.dp))
        Text(
            text = strings.onboardingThemeTitle,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = strings.onboardingThemeSubtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(28.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ThemePreviewOption(
                mode = ThemeMode.LIGHT,
                label = strings.onboardingThemeLight,
                hint = strings.onboardingThemeLightHint,
                selected = selected == ThemeMode.LIGHT,
                onClick = { onSelect(ThemeMode.LIGHT) },
                modifier = Modifier.weight(1f)
            )
            ThemePreviewOption(
                mode = ThemeMode.DARK,
                label = strings.onboardingThemeDark,
                hint = strings.onboardingThemeDarkHint,
                selected = selected == ThemeMode.DARK,
                onClick = { onSelect(ThemeMode.DARK) },
                modifier = Modifier.weight(1f)
            )
            ThemePreviewOption(
                mode = ThemeMode.SYSTEM,
                label = strings.onboardingThemeSystem,
                hint = strings.onboardingThemeSystemHint,
                selected = selected == ThemeMode.SYSTEM,
                onClick = { onSelect(ThemeMode.SYSTEM) },
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ThemePreviewOption(
    mode: ThemeMode,
    label: String,
    hint: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val borderWidth = if (selected) 2.dp else 0.75.dp

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp)
            .testTag("onboarding_theme_${mode.name.lowercase()}"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(152.dp),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(borderWidth, borderColor)
        ) {
            when (mode) {
                ThemeMode.LIGHT -> MiniBrowserWireframe(
                    bg = SafariLightBg,
                    card = SafariLightSurface,
                    bar = SafariLightSurfaceVariant,
                    accent = RustBlueLight,
                    modifier = Modifier.fillMaxSize()
                )
                ThemeMode.DARK -> MiniBrowserWireframe(
                    bg = SafariDarkBg,
                    card = SafariDarkSurface,
                    bar = SafariDarkSurfaceVariant,
                    accent = RustBlueDark,
                    modifier = Modifier.fillMaxSize()
                )
                ThemeMode.SYSTEM -> Row(modifier = Modifier.fillMaxSize()) {
                    MiniBrowserWireframe(
                        bg = SafariLightBg,
                        card = SafariLightSurface,
                        bar = SafariLightSurfaceVariant,
                        accent = RustBlueLight,
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        compactHalf = true
                    )
                    MiniBrowserWireframe(
                        bg = SafariDarkBg,
                        card = SafariDarkSurface,
                        bar = SafariDarkSurfaceVariant,
                        accent = RustBlueDark,
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        compactHalf = true
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = hint,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(6.dp))
        SelectionRadioDot(selected = selected)
    }
}

@Composable
private fun MiniBrowserWireframe(
    bg: Color,
    card: Color,
    bar: Color,
    accent: Color,
    modifier: Modifier = Modifier,
    compactHalf: Boolean = false
) {
    Column(
        modifier = modifier
            .background(bg)
            .padding(horizontal = if (compactHalf) 6.dp else 10.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(bar)
            ) {}
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(card)
                    .padding(horizontal = if (compactHalf) 4.dp else 7.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.65f)
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(accent.copy(alpha = 0.85f))
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(bar)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.8f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(bar)
                )
            }
        }

        // Miniature Safari-style bottom address pill
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(card)
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.55f)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(bar)
            )
        }
    }
}

@Composable
private fun ReadyStepContent(
    selectedSearchEngine: SearchEngine,
    selectedThemeMode: ThemeMode,
    isDefaultBrowser: Boolean,
    onChangeSearchEngine: () -> Unit,
    onChangeTheme: () -> Unit,
    onRequestDefaultBrowser: () -> Unit
) {
    val strings = LocalAppStrings.current
    val themeLabel = when (selectedThemeMode) {
        ThemeMode.SYSTEM -> strings.onboardingThemeSystem
        ThemeMode.LIGHT -> strings.onboardingThemeLight
        ThemeMode.DARK -> strings.onboardingThemeDark
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp)
            )
        }

        Spacer(Modifier.height(20.dp))

        Text(
            text = strings.onboardingReadyTitle,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = strings.onboardingReadySubtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 300.dp)
        )

        Spacer(Modifier.height(24.dp))

        InsetGroupedSection(header = strings.onboardingSummaryHeader) {
            SummaryPreferenceRow(
                icon = Icons.Default.Search,
                label = strings.settingsSearch,
                value = selectedSearchEngine.label,
                actionLabel = strings.onboardingChangeLabel,
                onClick = onChangeSearchEngine,
                testTag = "onboarding_summary_search_row"
            )
            GroupedSeparator(startPadding = 54.dp)
            SummaryPreferenceRow(
                icon = Icons.Default.Palette,
                label = strings.themeHeader,
                value = themeLabel,
                actionLabel = strings.onboardingChangeLabel,
                onClick = onChangeTheme,
                testTag = "onboarding_summary_theme_row"
            )
            GroupedSeparator(startPadding = 54.dp)
            DefaultBrowserRow(
                isDefault = isDefaultBrowser,
                onClick = onRequestDefaultBrowser
            )
        }
    }
}

@Composable
private fun DefaultBrowserRow(
    isDefault: Boolean,
    onClick: () -> Unit
) {
    val strings = LocalAppStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !isDefault, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("onboarding_default_browser_row"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.Language,
            contentDescription = null,
            tint = if (isDefault) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = strings.onboardingDefaultBrowserLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = if (isDefault) strings.onboardingDefaultBrowserActive else strings.onboardingDefaultBrowserHint,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        if (isDefault) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = strings.onboardingDefaultBrowserActive,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(14.dp)
                )
            }
        } else {
            Text(
                text = strings.onboardingDefaultBrowserSet,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun SummaryPreferenceRow(
    icon: ImageVector,
    label: String,
    value: String,
    actionLabel: String,
    onClick: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = actionLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
    }
}
