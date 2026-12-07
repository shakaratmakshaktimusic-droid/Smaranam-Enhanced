package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.blocker.FreedomMonitorService
import com.example.data.local.ScheduleEntity
import com.example.domain.DailySadhanaItem
import com.example.domain.DevotionalVerse
import com.example.domain.ScheduleCalculator
import com.example.domain.ScriptureFilter
import com.example.domain.WebsiteCategory
import com.example.ui.FreedomUiState
import com.example.ui.theme.DevotionalGoldDark
import com.example.ui.theme.ForestDarkOnPrimary
import com.example.ui.theme.ForestDarkPrimary
import com.example.ui.theme.ForestDarkTextPrimary
import com.example.ui.theme.ForestDarkTextSecondary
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
import com.example.ui.theme.ShieldActiveDark
import com.example.ui.theme.colorOsPressScale
import com.example.ui.theme.rememberFreedomHaptics
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Unified Vrindavan Twilight Glow Today Dashboard:
 *  - Smaranam peacock feather header + live shield readiness pill
 *  - Full-bleed Sri Krishna twilight hero artwork with primary focus CTA
 *  - 3 balanced pastel/twilight Quick Action tiles (Start Session, Blocklists, Study Mode)
 *  - Scripture selector pills (All, Gita, Bhagavatam, Chaitanya C., Upadesamrita) + glowing
 *    lotus pond Verse of the Day frame + explicit Refresh & centered Full-Passage Reader
 *  - Simple customizable Daily Sadhana checklist (auto-resets daily; zero streaks or counters)
 *  - Single-line "My Offering Today:" intention card
 *  - Collapsible Active & Scheduled Sessions cards (all blocking controls intact)
 */
@Composable
fun TodayScreen(
    uiState: FreedomUiState,
    remainingMillisFlow: StateFlow<Long>,
    dailyOfferingFlow: StateFlow<String>,
    currentVerseFlow: StateFlow<DevotionalVerse>,
    selectedScriptureFlow: StateFlow<ScriptureFilter>,
    isFetchingVerseFlow: StateFlow<Boolean>,
    dailySadhanaFlow: StateFlow<List<DailySadhanaItem>>,
    onUpdateDailyOffering: (String) -> Unit,
    onNextVerse: () -> Unit,
    onSelectScripture: (ScriptureFilter) -> Unit,
    onToggleSadhana: (String) -> Unit,
    onAddSadhana: (String) -> Unit,
    onRemoveSadhana: (String) -> Unit,
    onStartSessionClick: () -> Unit,
    onOpenBlocklists: () -> Unit,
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
    val studyOn = uiState.contentProtection.youtubeStudyModeEnabled
    val blocklistNamesById = remember(uiState.blocklists) {
        uiState.blocklists.associate { it.id to it.name }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // 1. Header with peacock feather emblem + live shield readiness pill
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
                            .background(g.devotionalGold.copy(alpha = if (g.isDark) 0.16f else 0.12f))
                            .border(1.dp, g.devotionalGold.copy(alpha = 0.45f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        PeacockFeatherEmblem(
                            size = 24.dp,
                            contentDesc = "Smaranam peacock feather emblem"
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Smaranam",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFamily = LoraFontFamily,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = g.textPrimary
                        )
                        Text(
                            text = "Companion for conscious focus",
                            style = MaterialTheme.typography.labelSmall,
                            color = g.textMuted
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(50))
                        .background(g.glassSurface)
                        .border(
                            1.dp,
                            if (isReady) g.shieldActive.copy(alpha = 0.45f) else g.lockedAmber.copy(alpha = 0.45f),
                            RoundedCornerShape(50)
                        )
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

        // 2. Sri Krishna Vrindavan Twilight Hero Artwork Card
        item(key = "today_focus_hero") {
            KrishnaTwilightHeroCard(
                greeting = greeting,
                isSessionActive = activeSession != null,
                onStartSessionClick = onStartSessionClick
            )
        }

        // 3. Three Warm-Pastel / Twilight Quick Action Tiles (Image 1 + Image 6 harmony)
        item(key = "today_quick_actions") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                QuickActionTile(
                    label = "Start Session",
                    subtitle = if (activeSession != null) "Active" else "Focus",
                    icon = Icons.Rounded.PlayArrow,
                    tileColor = g.lavenderTile,
                    accentColor = if (g.isDark) g.devotionalGold else g.primaryAccent,
                    onClick = onStartSessionClick,
                    testTag = "today_quick_start_session",
                    modifier = Modifier.weight(1f)
                )
                QuickActionTile(
                    label = "Blocklists",
                    subtitle = "${uiState.blocklists.size} lists",
                    icon = Icons.Rounded.Shield,
                    tileColor = g.roseTile,
                    accentColor = g.lotusRose,
                    onClick = onOpenBlocklists,
                    testTag = "today_quick_blocklists",
                    modifier = Modifier.weight(1f)
                )
                QuickActionTile(
                    label = "Study Mode",
                    subtitle = if (studyOn) "On · ${uiState.approvedYouTubeChannels.size}" else "YouTube",
                    icon = Icons.Rounded.PlayCircle,
                    tileColor = g.amberTile,
                    accentColor = if (studyOn) g.shieldActive else g.devotionalGold,
                    onClick = onOpenContentProtection,
                    testTag = "today_content_protection_card",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 4. Scriptures Selector + Glowing Lotus Pond Verse Card + Full-Passage Reader
        item(key = "today_daily_verse") {
            DailyVerseBannerCard(
                currentVerseFlow = currentVerseFlow,
                selectedScriptureFlow = selectedScriptureFlow,
                isFetchingVerseFlow = isFetchingVerseFlow,
                onNextVerse = onNextVerse,
                onSelectScripture = onSelectScripture
            )
        }

        // 5. Simple Daily Sadhana Checklist (auto-resets daily; zero streaks or counters)
        item(key = "today_daily_sadhana") {
            DailySadhanaChecklistCard(
                dailySadhanaFlow = dailySadhanaFlow,
                onToggleItem = onToggleSadhana,
                onAddItem = onAddSadhana,
                onRemoveItem = onRemoveSadhana
            )
        }

        // 6. Single-line "My Offering Today:" intention card
        item(key = "today_daily_offering") {
            DailyOfferingCard(
                dailyOfferingFlow = dailyOfferingFlow,
                onUpdateDailyOffering = onUpdateDailyOffering
            )
        }

        // 7. Collapsible Active Session Section
        item(key = "today_active_section") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CollapsibleSectionHeader(
                    title = "Active Session",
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
                                text = "Protect your attention during study, reading, or daily service without interrupting essential apps.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = g.textSecondary
                            )
                            Spacer(Modifier.height(10.dp))
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.CenterEnd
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
                                    text = "${activeSession.blockedAttemptsCount} distractions paused",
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

        // 8. Collapsible Scheduled Sessions Section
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
            Spacer(Modifier.height(10.dp))
        }
    }
}

/**
 * Signature Vrindavan Twilight Sri Krishna Hero Card backed by pre-bundled artwork
 * (`img_hero_krishna_twilight`) with calibrated horizontal & vertical scrims so text
 * maintains crisp contrast in both Dark and Light modes while the glowing artwork shines.
 */
@Composable
private fun KrishnaTwilightHeroCard(
    greeting: String,
    isSessionActive: Boolean,
    onStartSessionClick: () -> Unit
) {
    val g = FreedomGlass.colors
    val dateLabel = remember {
        SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(Date())
    }
    val shape = remember { RoundedCornerShape(28.dp) }
    val scrimHorizontal = remember(g.heroScrimStart, g.heroScrimMid, g.heroScrimEnd) {
        Brush.horizontalGradient(
            colorStops = arrayOf(
                0.0f to g.heroScrimStart,
                0.56f to g.heroScrimMid,
                1.0f to g.heroScrimEnd
            )
        )
    }
    val scrimVertical = remember(g.heroScrimStart) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to Color.Transparent,
                0.62f to g.heroScrimStart.copy(alpha = 0.28f),
                1.0f to g.heroScrimStart.copy(alpha = 0.88f)
            )
        )
    }
    val rimBorder = remember(g.devotionalGold, g.lotusRose) {
        BorderStroke(
            width = 1.dp,
            brush = Brush.linearGradient(
                colors = listOf(
                    DevotionalGoldDark.copy(alpha = 0.58f),
                    g.lotusRose.copy(alpha = 0.30f),
                    DevotionalGoldDark.copy(alpha = 0.22f)
                )
            )
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 258.dp)
            .clip(shape)
            .border(rimBorder, shape)
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_hero_krishna_twilight),
            contentDescription = "Sri Krishna playing flute beneath a Vrindavan Kadamba tree at twilight",
            contentScale = ContentScale.Crop,
            alignment = Alignment.CenterEnd,
            modifier = Modifier.matchParentSize()
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(scrimHorizontal)
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(scrimVertical)
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(g.heroScrimStart.copy(alpha = 0.65f))
                    .border(1.dp, DevotionalGoldDark.copy(alpha = 0.38f), RoundedCornerShape(50))
                    .padding(horizontal = 11.dp, vertical = 5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(if (isSessionActive) ShieldActiveDark else DevotionalGoldDark, CircleShape)
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = if (isSessionActive) "FOCUS ACTIVE · $dateLabel" else dateLabel.uppercase(),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    ),
                    color = DevotionalGoldDark,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(0.72f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = greeting,
                    style = MaterialTheme.typography.headlineLarge.copy(
                        fontFamily = LoraFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 30.sp,
                        lineHeight = 36.sp
                    ),
                    color = ForestDarkTextPrimary
                )
                Text(
                    text = if (isSessionActive) {
                        "Your attention is protected. Stay steady in the work offered to Sri Krishna."
                    } else {
                        "“A small, sincere effort in remembrance is never lost.”"
                    },
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = LoraFontFamily,
                        fontStyle = if (isSessionActive) FontStyle.Normal else FontStyle.Italic,
                        lineHeight = 21.sp
                    ),
                    color = ForestDarkTextSecondary
                )
            }

            Spacer(Modifier.height(6.dp))

            GlassPillButton(
                text = if (isSessionActive) "Configure Sessions" else "Start Focus Session",
                onClick = onStartSessionClick,
                containerColor = ForestDarkPrimary,
                contentColor = ForestDarkOnPrimary,
                testTag = "today_start_session_button"
            )
        }
    }
}

/**
 * Balanced OriginOS/ColorOS soft-tinted Quick Action tile (inspired by Image 1's 3-card row).
 */
@Composable
private fun QuickActionTile(
    label: String,
    subtitle: String,
    icon: ImageVector,
    tileColor: Color,
    accentColor: Color,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val g = FreedomGlass.colors
    val haptics = rememberFreedomHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val shape = remember { RoundedCornerShape(20.dp) }

    Surface(
        shape = shape,
        color = tileColor,
        tonalElevation = 0.dp,
        shadowElevation = if (g.isDark) 0.dp else 2.dp,
        modifier = modifier
            .heightIn(min = 96.dp)
            .colorOsPressScale(interactionSource, pressedScale = 0.965f)
            .clip(shape)
            .border(
                width = 1.dp,
                color = accentColor.copy(alpha = if (g.isDark) 0.36f else 0.24f),
                shape = shape
            )
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(),
                onClick = {
                    haptics.tap()
                    onClick()
                }
            )
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = if (g.isDark) 0.20f else 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = accentColor,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = g.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = g.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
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
            .heightIn(min = 44.dp)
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
 * Scriptures & Verse of the Day section:
 *  - Persistent horizontal Scripture Filter Pills bound directly to ViewModel `selectedScriptureFlow`
 *  - Glowing lotus pond (`img_scripture_lotus_pond`) verse frame with restrained scrim
 *  - Ellipsized citation badge + explicit Refresh button + prominent Read Full Passage CTA
 *  - Properly centered Full-Passage Reader dialog with lotus twilight banner
 */
@Composable
private fun DailyVerseBannerCard(
    currentVerseFlow: StateFlow<DevotionalVerse>,
    selectedScriptureFlow: StateFlow<ScriptureFilter>,
    isFetchingVerseFlow: StateFlow<Boolean>,
    onNextVerse: () -> Unit,
    onSelectScripture: (ScriptureFilter) -> Unit
) {
    val g = FreedomGlass.colors
    val context = LocalContext.current
    val haptics = rememberFreedomHaptics()
    val verse by currentVerseFlow.collectAsStateWithLifecycle()
    val selectedFilter by selectedScriptureFlow.collectAsStateWithLifecycle()
    val isFetching by isFetchingVerseFlow.collectAsStateWithLifecycle()
    var showFullVerse by remember { mutableStateOf(false) }

    val frameShape = remember { RoundedCornerShape(24.dp) }
    val lotusScrim = remember(g.heroScrimStart) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to g.heroScrimStart.copy(alpha = 0.88f),
                0.58f to g.heroScrimStart.copy(alpha = 0.78f),
                1.0f to g.heroScrimStart.copy(alpha = 0.90f)
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("today_daily_verse_card"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Section header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "SCRIPTURES",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.4.sp
                    ),
                    color = g.devotionalGold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Verse of the Day",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontFamily = LoraFontFamily,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = g.textPrimary
                )
            }
            Text(
                text = selectedFilter.fullLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = g.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("scripture_selector")
            )
        }

        // Direct horizontal Scripture Filter Pills (always visible & 100% synced to ViewModel)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ScriptureFilter.entries.forEach { filter ->
                val isSelected = filter == selectedFilter
                val pillBg by animateColorAsState(
                    targetValue = if (isSelected) g.primaryAccent else g.glassSurface,
                    animationSpec = tween(160),
                    label = "scripture_pill_bg"
                )
                val pillFg by animateColorAsState(
                    targetValue = if (isSelected) g.onPrimaryAccent else g.textSecondary,
                    animationSpec = tween(160),
                    label = "scripture_pill_fg"
                )
                val pillBorder = if (isSelected) g.primaryAccent else g.glassBorder
                Box(
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(50))
                        .background(pillBg)
                        .border(1.dp, pillBorder, RoundedCornerShape(50))
                        .clickable {
                            if (!isSelected) {
                                haptics.tap()
                                onSelectScripture(filter)
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                        .testTag("scripture_option_${filter.prefix}"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = filter.shortLabel,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = pillFg,
                        maxLines = 1
                    )
                }
            }
        }

        // Artwork-backed Glowing Lotus Verse Card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(frameShape)
                .border(
                    BorderStroke(
                        1.dp,
                        Brush.linearGradient(
                            colors = listOf(
                                DevotionalGoldDark.copy(alpha = 0.56f),
                                g.lotusRose.copy(alpha = 0.36f),
                                DevotionalGoldDark.copy(alpha = 0.22f)
                            )
                        )
                    ),
                    frameShape
                )
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_scripture_lotus_pond),
                contentDescription = "Glowing sacred lotus on tranquil Yamuna water",
                contentScale = ContentScale.Crop,
                alignment = Alignment.BottomEnd,
                modifier = Modifier.matchParentSize()
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(lotusScrim)
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Top citation badge (properly weighted so long citations never crowd Refresh) + Refresh button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clip(RoundedCornerShape(50))
                            .background(DevotionalGoldDark.copy(alpha = 0.18f))
                            .border(1.dp, DevotionalGoldDark.copy(alpha = 0.40f), RoundedCornerShape(50))
                            .padding(horizontal = 11.dp, vertical = 6.dp)
                    ) {
                        PeacockFeatherEmblem(size = 15.dp, contentDesc = null)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = verse.citation,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.3.sp
                            ),
                            color = DevotionalGoldDark,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(Modifier.width(10.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .heightIn(min = 40.dp)
                            .clip(RoundedCornerShape(50))
                            .background(ForestDarkTextPrimary.copy(alpha = 0.12f))
                            .border(1.dp, DevotionalGoldDark.copy(alpha = 0.35f), RoundedCornerShape(50))
                            .clickable(enabled = !isFetching) {
                                haptics.tap()
                                onNextVerse()
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("today_next_verse_button")
                    ) {
                        if (isFetching) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = DevotionalGoldDark
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh verse",
                                tint = DevotionalGoldDark,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (isFetching) "Loading" else "Refresh",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = ForestDarkTextPrimary
                        )
                    }
                }

                if (verse.sanskritIast.isNotBlank()) {
                    Text(
                        text = verse.sanskritIast,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = LoraFontFamily,
                            fontStyle = FontStyle.Italic,
                            fontSize = 14.sp,
                            lineHeight = 21.sp
                        ),
                        color = DevotionalGoldDark,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    SacredTilakDivider()
                }

                Text(
                    text = verse.englishTranslation,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = LoraFontFamily,
                        fontSize = 15.sp,
                        lineHeight = 23.sp
                    ),
                    color = ForestDarkTextPrimary,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )

                // Explicit Read Full Passage CTA + Vedabase link
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(50))
                            .background(ForestDarkPrimary)
                            .clickable {
                                haptics.tap()
                                showFullVerse = true
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .testTag("today_read_full_verse_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                            contentDescription = null,
                            tint = ForestDarkOnPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = "Read Full Passage",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = ForestDarkOnPrimary
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .heightIn(min = 40.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(verse.vedabaseUrl))
                                    )
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("today_verse_citation_link")
                    ) {
                        Text(
                            text = if (verse.fromLiveVedabase) "vedabase.io" else "Vedabase",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = ForestDarkTextSecondary
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Open on Vedabase",
                            tint = DevotionalGoldDark,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
    }

    // Properly centered Full-Passage Reader Dialog with Lotus Twilight Header
    if (showFullVerse) {
        Dialog(
            onDismissRequest = { showFullVerse = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxSize()
                    .padding(horizontal = 14.dp, vertical = 22.dp),
                shape = RoundedCornerShape(28.dp),
                color = g.glassSurfaceElevated,
                border = BorderStroke(1.dp, g.devotionalGold.copy(alpha = 0.42f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                ) {
                    // Artwork-backed Dialog Header
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(148.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_scripture_lotus_pond),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize()
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            g.heroScrimStart.copy(alpha = 0.60f),
                                            g.heroScrimStart.copy(alpha = 0.90f)
                                        )
                                    )
                                )
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "DAILY SCRIPTURE",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.4.sp
                                ),
                                color = DevotionalGoldDark
                            )
                            TextButton(
                                onClick = { showFullVerse = false },
                                modifier = Modifier.testTag("full_verse_close_button")
                            ) {
                                Text(
                                    text = "Close",
                                    color = ForestDarkTextPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        // Centered citation + pillar header (explicit fillMaxWidth!)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = verse.citation,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontFamily = LoraFontFamily,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = ForestDarkTextPrimary,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = verse.pillar.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = DevotionalGoldDark,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 22.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text(
                            text = "Sanskrit",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            ),
                            color = g.devotionalGold
                        )
                        Text(
                            text = verse.sanskritIast.ifBlank { "Sanskrit text is not available for this verse." },
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontFamily = LoraFontFamily,
                                fontStyle = FontStyle.Italic,
                                lineHeight = 26.sp
                            ),
                            color = g.textPrimary
                        )

                        SacredTilakDivider()

                        Text(
                            text = "Translation",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            ),
                            color = g.devotionalGold
                        )
                        Text(
                            text = verse.englishTranslation,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontFamily = LoraFontFamily,
                                lineHeight = 27.sp
                            ),
                            color = g.textPrimary
                        )

                        Spacer(Modifier.height(6.dp))

                        GlassPillButton(
                            text = "Open on Vedabase.io",
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(verse.vedabaseUrl))
                                    )
                                }
                            },
                            testTag = "full_verse_open_vedabase_button"
                        )
                    }
                }
            }
        }
    }
}

/**
 * Clean, lightweight Daily Sadhana checklist card (inspired by Image 1).
 * Automatically resets checkmarks every new calendar day; intentionally excludes
 * streaks, scores, bead counters, and audio players.
 */
@Composable
private fun DailySadhanaChecklistCard(
    dailySadhanaFlow: StateFlow<List<DailySadhanaItem>>,
    onToggleItem: (String) -> Unit,
    onAddItem: (String) -> Unit,
    onRemoveItem: (String) -> Unit
) {
    val g = FreedomGlass.colors
    val haptics = rememberFreedomHaptics()
    val items by dailySadhanaFlow.collectAsStateWithLifecycle()
    val completedCount = remember(items) { items.count { it.completed } }
    var showAddDialog by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }

    GlassCard(
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
        modifier = Modifier.testTag("today_daily_sadhana_card")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "DAILY SĀDHANA",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp
                    ),
                    color = g.devotionalGold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Today's Checklist",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = LoraFontFamily,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = g.textPrimary
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (completedCount == items.size && items.isNotEmpty()) {
                                g.shieldActive.copy(alpha = 0.16f)
                            } else {
                                g.primarySoft
                            }
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "$completedCount / ${items.size}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = if (completedCount == items.size && items.isNotEmpty()) {
                            g.shieldActive
                        } else {
                            g.primaryAccent
                        }
                    )
                }

                IconButton(
                    onClick = { showAddDialog = true },
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("sadhana_add_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Add daily sadhana item",
                        tint = g.devotionalGold
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        items.forEachIndexed { idx, item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable {
                        haptics.tick()
                        onToggleItem(item.id)
                    }
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .testTag("sadhana_item_${item.id}"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (item.completed) {
                        Icons.Rounded.CheckCircle
                    } else {
                        Icons.Rounded.RadioButtonUnchecked
                    },
                    contentDescription = if (item.completed) "Completed" else "Not completed",
                    tint = if (item.completed) g.shieldActive else g.textMuted,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = if (item.completed) FontWeight.Normal else FontWeight.Medium,
                        textDecoration = if (item.completed) TextDecoration.LineThrough else TextDecoration.None
                    ),
                    color = if (item.completed) g.textMuted else g.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (items.size > 1) {
                    IconButton(
                        onClick = { onRemoveItem(item.id) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Remove ${item.title}",
                            tint = g.textMuted.copy(alpha = 0.7f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            if (idx < items.lastIndex) {
                GlassDivider(modifier = Modifier.padding(vertical = 2.dp))
            }
        }
    }

    if (showAddDialog) {
        AlertDialog(
            onDismissRequest = {
                showAddDialog = false
                newTitle = ""
            },
            containerColor = g.glassSurfaceElevated,
            title = {
                Text(
                    text = "Add Daily Sādhana Item",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = LoraFontFamily,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = g.textPrimary
                )
            },
            text = {
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it.take(48) },
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = "e.g., Mangala Arati, Gita Reading",
                            color = g.textMuted
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = g.devotionalGold,
                        unfocusedBorderColor = g.glassBorder,
                        focusedTextColor = g.textPrimary,
                        unfocusedTextColor = g.textPrimary,
                        cursorColor = g.devotionalGold
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sadhana_new_item_input")
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (newTitle.isNotBlank()) {
                            onAddItem(newTitle)
                        }
                        showAddDialog = false
                        newTitle = ""
                    },
                    modifier = Modifier.testTag("sadhana_confirm_add_button")
                ) {
                    Text("Add", color = g.primaryAccent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showAddDialog = false
                        newTitle = ""
                    }
                ) {
                    Text("Cancel", color = g.textSecondary)
                }
            }
        )
    }
}

/**
 * Isolated composable collecting the single-line "My Offering Today:" text so typing
 * never recomposes the rest of TodayScreen.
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
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        modifier = Modifier.testTag("today_daily_offering_card")
    ) {
        Text(
            text = "My Offering Today:",
            style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = LoraFontFamily,
                fontWeight = FontWeight.SemiBold
            ),
            color = g.devotionalGold
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = offering,
            onValueChange = onUpdateDailyOffering,
            singleLine = true,
            placeholder = {
                Text(
                    text = "Offer today's focus & duties to Sri Krishna…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = g.textMuted
                )
            },
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = g.textPrimary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = g.devotionalGold,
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
