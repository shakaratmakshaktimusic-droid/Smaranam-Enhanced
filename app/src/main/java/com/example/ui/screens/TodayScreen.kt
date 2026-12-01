package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.blocker.FreedomMonitorService
import com.example.data.local.ScheduleEntity
import com.example.domain.DevotionalVerse
import com.example.domain.ScheduleCalculator
import com.example.domain.WebsiteCategory
import com.example.ui.FreedomUiState
import com.example.ui.theme.FreedomGlass
import com.example.ui.theme.FreedomMotion
import com.example.ui.theme.FreedomSwitch
import com.example.ui.theme.GlassCard
import com.example.ui.theme.GlassDivider
import com.example.ui.theme.GlassPillButton
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.LoraFontFamily
import com.example.ui.theme.PeacockFeatherEmblem
import com.example.ui.theme.SacredTilakDivider
import com.example.ui.theme.rememberFreedomHaptics
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Calm, anchored Today dashboard centered around Gaudiya Vaishnava Krishna-smaranam:
 *  - Smaranam peacock feather header + shield readiness pill
 *  - Quiet daily authentic Vedabase.io verse banner (IAST Sanskrit + Srila Prabhupada translation)
 *  - Single-line editable "My Offering Today:" intention field (no streaks or checkboxes)
 *  - Primary START A SESSION CTA pill & YouTube Study Mode card
 *  - Collapsible Active & Scheduled Sessions cards (untouched blocking controls)
 */
@Composable
fun TodayScreen(
    uiState: FreedomUiState,
    remainingMillisFlow: StateFlow<Long>,
    dailyOfferingFlow: StateFlow<String>,
    currentVerseFlow: StateFlow<DevotionalVerse>,
    isFetchingVerseFlow: StateFlow<Boolean>,
    onUpdateDailyOffering: (String) -> Unit,
    onNextVerse: () -> Unit,
    onSelectScripture: (String) -> Unit,
    onStartSessionClick: () -> Unit,
    onStopSession: () -> Unit,
    onExtendSession: (Int) -> Unit,
    onToggleSchedule: (ScheduleEntity, Boolean) -> Unit,
    onOpenSettingsPermissions: () -> Unit,
    onOpenContentProtection: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val g = FreedomGlass.colors
    var activeExpanded by remember { mutableStateOf(true) }
    var scheduledExpanded by remember { mutableStateOf(true) }

    val greeting = remember {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        when {
            hour < 12 -> "Good Morning"
            hour < 17 -> "Good Afternoon"
            else -> "Good Evening"
        }
    }

    val activeSession = uiState.activeSession?.takeIf { it.active }
    val perms = uiState.permissions
    val isReady = perms?.isCoreBlockingReady == true
    val blocklistNamesById = remember(uiState.blocklists) {
        uiState.blocklists.associate { it.id to it.name }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Header with peacock feather emblem + shield readiness indicator
        item(key = "today_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(g.primarySoft)
                            .border(1.dp, g.devotionalGold.copy(alpha = 0.35f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        PeacockFeatherEmblem(
                            size = 26.dp,
                            contentDesc = "Smaranam peacock feather emblem"
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "Smaranam",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontFamily = LoraFontFamily,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = g.textPrimary
                    )
                }

                // Shield status pill
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(g.glassSurface)
                        .border(1.dp, g.glassBorder, RoundedCornerShape(50))
                        .clickable { onOpenSettingsPermissions() }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("today_shield_status_pill"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (isReady) Icons.Rounded.Shield else Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = if (isReady) g.shieldActive else g.lockedAmber,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isReady) "Shield Ready" else "Setup Needed",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isReady) g.shieldActive else g.lockedAmber
                    )
                }
            }
        }

        // Quiet Daily Rotating Authentic Vedabase Verse Banner
        item(key = "today_daily_verse") {
            DailyVerseBannerCard(
                currentVerseFlow = currentVerseFlow,
                isFetchingVerseFlow = isFetchingVerseFlow,
                onNextVerse = onNextVerse,
                onSelectScripture = onSelectScripture
            )
        }

        // Single-line "My Offering Today:" editable anchor (no streaks or checkboxes)
        item(key = "today_daily_offering") {
            DailyOfferingCard(
                dailyOfferingFlow = dailyOfferingFlow,
                onUpdateDailyOffering = onUpdateDailyOffering
            )
        }

        // Greeting + Primary CTA
        item(key = "today_greeting") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = greeting,
                    style = MaterialTheme.typography.headlineLarge,
                    color = g.textPrimary
                )
                Text(
                    text = if (activeSession != null) {
                        "Your shield is active — stay steady in offered duty (BG 9.27)."
                    } else {
                        "Offer your focus, study, and practical duty to Sri Krishna (BG 9.27)."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = g.textSecondary
                )
                Spacer(Modifier.height(6.dp))
                GlassPillButton(
                    text = if (activeSession != null) "Configure Sessions" else "Start a Session",
                    onClick = onStartSessionClick,
                    testTag = "today_start_session_button"
                )
            }
        }

        // YouTube Study Mode Quick Card (SafeSearch & Adult Protection run silently in backend)
        item(key = "today_youtube_study_card") {
            val studyOn = uiState.contentProtection.youtubeStudyModeEnabled
            val approvedCount = uiState.approvedYouTubeChannels.size
            val summaryText = if (studyOn) {
                "$approvedCount approved channels · YouTube, Morphe YT & ReVanced"
            } else {
                "Allow only verified channels across YouTube & Morphe YT"
            }

            GlassCard(
                accentBorderColor = if (studyOn) g.shieldActive else null,
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                onClick = onOpenContentProtection,
                modifier = Modifier.testTag("today_content_protection_card")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(if (studyOn) g.shieldActive.copy(alpha = 0.16f) else g.primarySoft),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = "YouTube Study Mode",
                            tint = if (studyOn) g.shieldActive else g.primaryAccent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "YouTube Study Mode",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = g.textPrimary
                        )
                        Text(
                            text = summaryText,
                            style = MaterialTheme.typography.bodySmall,
                            color = g.textSecondary
                        )
                    }
                    Text(
                        text = if (studyOn) "On" else "Set Up",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (studyOn) g.shieldActive else g.primaryAccent
                    )
                }
            }
        }

        // Collapsible Active Section
        item(key = "today_active_section") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CollapsibleSectionHeader(
                    title = "Active",
                    expanded = activeExpanded,
                    onToggle = { activeExpanded = !activeExpanded }
                )

                AnimatedVisibility(
                    visible = activeExpanded,
                    enter = expandVertically(FreedomMotion.ExpandSizeSpec) + fadeIn(FreedomMotion.FastFadeIn),
                    exit = shrinkVertically(FreedomMotion.ExpandSizeSpec) + fadeOut(FreedomMotion.FastFadeOut)
                ) {
                    if (activeSession == null) {
                        GlassCard(contentPadding = PaddingValues(20.dp)) {
                            Text(
                                text = "No Active Sessions",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = g.textPrimary
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Quickly focus on a task at hand and stay protected from distracting apps and websites.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = g.textSecondary
                            )
                            Spacer(Modifier.height(12.dp))
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                TextButton(
                                    onClick = onStartSessionClick,
                                    modifier = Modifier.testTag("today_empty_start_button")
                                ) {
                                    Text(
                                        text = "START A SESSION",
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 0.8.sp
                                        ),
                                        color = g.primaryAccent
                                    )
                                }
                            }
                        }
                    } else {
                        val catCount = remember(activeSession.blockedWebCategoriesCsv) {
                            WebsiteCategory.parseCsv(activeSession.blockedWebCategoriesCsv).size
                        }
                        val allowedCount = uiState.allowedPackagesFor(activeSession.blocklistId).size
                        GlassCard(
                            accentBorderColor = if (activeSession.strictMode) g.lockedAmber else g.shieldActive,
                            contentPadding = PaddingValues(20.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (activeSession.strictMode) {
                                            Icon(
                                                imageVector = Icons.Rounded.Lock,
                                                contentDescription = "Locked Mode",
                                                tint = g.lockedAmber,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Text(
                                            text = activeSession.label,
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                            color = g.textPrimary
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    val webDesc = when {
                                        activeSession.fullInternetBrowsingBlock -> "All browsing blocked"
                                        catCount > 0 -> "$catCount web categories blocked"
                                        else -> "Apps allowlist only"
                                    }
                                    Text(
                                        text = "$allowedCount allowed apps · $webDesc",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = g.textSecondary
                                    )
                                }

                                Spacer(Modifier.width(12.dp))

                                ActiveSessionCountdown(
                                    remainingMillisFlow = remainingMillisFlow,
                                    color = if (activeSession.strictMode) g.lockedAmber else g.primaryAccent
                                )
                            }

                            Spacer(Modifier.height(14.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${activeSession.blockedAttemptsCount} distractions blocked",
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = g.textSecondary
                                )

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { onExtendSession(15) },
                                        shape = RoundedCornerShape(50),
                                        border = BorderStroke(1.dp, g.primaryAccent.copy(alpha = 0.55f)),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                        modifier = Modifier.testTag("today_extend_15_button")
                                    ) {
                                        Text(
                                            text = "+15m",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = g.primaryAccent
                                        )
                                    }
                                    if (!activeSession.strictMode) {
                                        OutlinedButton(
                                            onClick = onStopSession,
                                            shape = RoundedCornerShape(50),
                                            border = BorderStroke(1.dp, g.dangerCoral.copy(alpha = 0.55f)),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                            modifier = Modifier.testTag("today_end_session_button")
                                        ) {
                                            Text(
                                                text = "End",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = g.dangerCoral
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Collapsible Scheduled Section
        item(key = "today_scheduled_section") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CollapsibleSectionHeader(
                    title = "Scheduled",
                    expanded = scheduledExpanded,
                    onToggle = { scheduledExpanded = !scheduledExpanded }
                )

                AnimatedVisibility(
                    visible = scheduledExpanded,
                    enter = expandVertically(FreedomMotion.ExpandSizeSpec) + fadeIn(FreedomMotion.FastFadeIn),
                    exit = shrinkVertically(FreedomMotion.ExpandSizeSpec) + fadeOut(FreedomMotion.FastFadeOut)
                ) {
                    if (uiState.schedules.isEmpty()) {
                        GlassCard(contentPadding = PaddingValues(20.dp)) {
                            Text(
                                text = "No Scheduled Sessions",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = g.textPrimary
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Schedule Later or Recurring sessions so Smaranam activates automatically when you need focus most.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = g.textSecondary
                            )
                        }
                    } else {
                        val timeFmt = remember { SimpleDateFormat("EEE, h:mm a", Locale.getDefault()) }
                        GlassCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                            uiState.schedules.forEachIndexed { idx, sched ->
                                val profileName = blocklistNamesById[sched.blocklistId] ?: "Blocklist"
                                val timingSummary = if (sched.isRecurring) {
                                    "${ScheduleCalculator.formatDaysSummary(sched.daysMask)} · " +
                                        "${ScheduleCalculator.formatMinuteOfDay(sched.startMinuteOfDay)}–${ScheduleCalculator.formatMinuteOfDay(sched.endMinuteOfDay)}"
                                } else {
                                    "One-time · ${timeFmt.format(Date(sched.oneTimeStartMs))}"
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 18.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (sched.strictMode) Icons.Rounded.Lock else Icons.Rounded.Schedule,
                                        contentDescription = null,
                                        tint = if (sched.strictMode) g.lockedAmber else g.primaryAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(14.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = sched.name,
                                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                                            color = g.textPrimary
                                        )
                                        Text(
                                            text = "$timingSummary · $profileName",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = g.textSecondary
                                        )
                                    }
                                    FreedomSwitch(
                                        checked = sched.enabled,
                                        onCheckedChange = { onToggleSchedule(sched, it) }
                                    )
                                }
                                if (idx < uiState.schedules.lastIndex) {
                                    GlassDivider()
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "today_bottom_spacer") {
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * Isolated composable collecting the 1-second timer so countdown ticks NEVER
 * recompose sibling cards, navigation chrome, or other screens.
 */
@Composable
private fun ActiveSessionCountdown(
    remainingMillisFlow: StateFlow<Long>,
    color: Color
) {
    val remainingMillis by remainingMillisFlow.collectAsStateWithLifecycle()
    Text(
        text = FreedomMonitorService.formatDuration(remainingMillis),
        style = MaterialTheme.typography.headlineSmall.copy(
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = "tnum"
        ),
        color = color
    )
}

@Composable
private fun CollapsibleSectionHeader(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val g = FreedomGlass.colors
    val haptics = rememberFreedomHaptics()
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 0f else -180f,
        animationSpec = FreedomMotion.CrispFloatSpec,
        label = "section_chevron"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable {
                haptics.tap()
                onToggle()
            }
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = g.textPrimary
        )
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = if (expanded) "Collapse $title" else "Expand $title",
            tint = g.textSecondary,
            modifier = Modifier.graphicsLayer { rotationZ = chevronRotation }
        )
    }
}

/**
 * Isolated composable collecting the daily Vedabase verse so verse refreshes
 * never recompose session or schedule cards below.
 */
@Composable
private fun DailyVerseBannerCard(
    currentVerseFlow: StateFlow<DevotionalVerse>,
    isFetchingVerseFlow: StateFlow<Boolean>,
    onNextVerse: () -> Unit,
    onSelectScripture: (String) -> Unit
) {
    val g = FreedomGlass.colors
    val context = LocalContext.current
    val haptics = rememberFreedomHaptics()
    val verse by currentVerseFlow.collectAsStateWithLifecycle()
    val isFetching by isFetchingVerseFlow.collectAsStateWithLifecycle()
    var showFullVerse by remember { mutableStateOf(false) }
    var selectedScriptureFilter by remember {
        mutableStateOf(
            when {
                verse.id.startsWith("sb_") -> "sb_"
                verse.id.startsWith("cc_") -> "cc_"
                verse.id.startsWith("noi_") -> "noi_"
                else -> "bg_"
            }
        )
    }

    GlassCard(
        onClick = { showFullVerse = true },
        accentBorderColor = g.devotionalGold.copy(alpha = 0.45f),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        modifier = Modifier.testTag("today_daily_verse_card")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(g.devotionalGold.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                PeacockFeatherEmblem(size = 15.dp, contentDesc = null)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = verse.citation,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.4.sp
                    ),
                    color = g.devotionalGold
                )
            }

            IconButton(
                onClick = {
                    haptics.tap()
                    onNextVerse()
                },
                modifier = Modifier
                    .size(48.dp)
                    .testTag("today_next_verse_button")
            ) {
                if (isFetching) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = g.devotionalGold
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Show another Vedabase verse",
                        tint = g.textSecondary,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }

        var scriptureMenuExpanded by remember { mutableStateOf(false) }
        val selectedScripture = when (selectedScriptureFilter) {
            "all" -> "All Scriptures"
            "sb_" -> "Srimad Bhagavatam"
            "cc_" -> "Chaitanya Charitamrita"
            "noi_" -> "Sri Upadesamrita"
            else -> "Bhagavad Gita"
        }
        Box(modifier = Modifier.fillMaxWidth()) {
            TextButton(
                onClick = { scriptureMenuExpanded = true },
                modifier = Modifier.testTag("scripture_selector")
            ) {
                Text(
                    text = "READING FROM  ·  $selectedScripture",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = g.primaryAccent
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Choose scripture",
                    tint = g.primaryAccent
                )
            }
            DropdownMenu(
                expanded = scriptureMenuExpanded,
                onDismissRequest = { scriptureMenuExpanded = false }
            ) {
                listOf(
                    "all" to "All Scriptures",
                    "bg_" to "Bhagavad Gita",
                    "sb_" to "Srimad Bhagavatam",
                    "cc_" to "Chaitanya Charitamrita",
                    "noi_" to "Sri Upadesamrita"
                ).forEach { (prefix, title) ->
                    DropdownMenuItem(
                        text = { Text(title) },
                        onClick = {
                            scriptureMenuExpanded = false
                            selectedScriptureFilter = prefix
                            onSelectScripture(prefix)
                        },
                        modifier = Modifier.testTag("scripture_option_$prefix")
                    )
                }
            }
        }

        if (verse.sanskritIast.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = verse.sanskritIast,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = LoraFontFamily,
                    fontStyle = FontStyle.Italic,
                    fontSize = 13.5.sp,
                    lineHeight = 20.5.sp
                ),
                color = g.devotionalGold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(10.dp))
            SacredTilakDivider()
            Spacer(Modifier.height(10.dp))
        } else {
            Spacer(Modifier.height(6.dp))
        }

        Text(
            text = verse.englishTranslation,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = LoraFontFamily,
                fontSize = 14.5.sp,
                lineHeight = 22.sp
            ),
            color = g.textPrimary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "— ${verse.citation}",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold
                ),
                color = g.primaryAccent,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(verse.vedabaseUrl))
                            )
                        }
                    }
                    .padding(vertical = 4.dp)
                    .testTag("today_verse_citation_link")
            )

            Text(
                text = if (verse.fromLiveVedabase) "vedabase.io" else "Vedabase · saved",
                style = MaterialTheme.typography.labelSmall,
                color = g.textSecondary.copy(alpha = 0.78f)
            )
        }
    }

    if (showFullVerse) {
        Dialog(
            onDismissRequest = { showFullVerse = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 18.dp),
                shape = RoundedCornerShape(28.dp),
                color = g.glassSurfaceElevated,
                border = BorderStroke(1.dp, g.devotionalGold.copy(alpha = 0.35f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "DAILY SCRIPTURE",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.5.sp
                            ),
                            color = g.devotionalGold
                        )
                        TextButton(onClick = { showFullVerse = false }) {
                            Text("Close", color = g.devotionalGold)
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        PeacockFeatherEmblem(size = 42.dp, contentDesc = null)
                        Text(
                            text = verse.citation,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFamily = LoraFontFamily,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = g.textPrimary
                        )
                        Text(
                            text = verse.pillar.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = g.textSecondary
                        )
                    }
                    SacredTilakDivider()
                    Text(
                        text = "Sanskrit",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = g.devotionalGold
                    )
                    Text(
                        text = verse.sanskritIast.ifBlank { "Sanskrit text is not available for this verse." },
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontFamily = LoraFontFamily,
                            fontSize = 19.sp,
                            lineHeight = 32.sp
                        ),
                        color = g.textPrimary
                    )
                    SacredTilakDivider()
                    Text(
                        text = "Translation",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = g.devotionalGold
                    )
                    Text(
                        text = verse.englishTranslation,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontFamily = LoraFontFamily,
                            fontSize = 17.sp,
                            lineHeight = 29.sp
                        ),
                        color = g.textPrimary
                    )
                    Text(
                        text = "Source: Vedabase",
                        style = MaterialTheme.typography.labelSmall,
                        color = g.textSecondary
                    )
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(verse.vedabaseUrl)))
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Read original commentary")
                    }
                }
            }
        }
    }

}

/**
 * Isolated single-line editable intention anchor ("My Offering Today:")
 * with no checkboxes, streaks, or productivity tracking.
 */
@Composable
private fun DailyOfferingCard(
    dailyOfferingFlow: StateFlow<String>,
    onUpdateDailyOffering: (String) -> Unit
) {
    val g = FreedomGlass.colors
    val focusManager = LocalFocusManager.current
    val offering by dailyOfferingFlow.collectAsStateWithLifecycle()

    GlassCard(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        modifier = Modifier.testTag("today_daily_offering_card")
    ) {
        Text(
            text = "My Offering Today:",
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.3.sp
            ),
            color = g.devotionalGold
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = offering,
            onValueChange = onUpdateDailyOffering,
            placeholder = {
                Text(
                    text = "Offering my study and focus to Sri Krishna",
                    style = MaterialTheme.typography.bodyMedium,
                    color = g.textSecondary.copy(alpha = 0.72f)
                )
            },
            singleLine = true,
            maxLines = 1,
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                color = g.textPrimary
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = { focusManager.clearFocus() }
            ),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = g.devotionalGold.copy(alpha = 0.75f),
                unfocusedBorderColor = g.glassBorder,
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                cursorColor = g.devotionalGold
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("today_daily_offering_input")
        )
    }
}
