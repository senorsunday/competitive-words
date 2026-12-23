package com.competitivewords.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.LocalAccessibilitySettings
import com.competitivewords.core.engine.AchievementCategory
import com.competitivewords.core.engine.AchievementDifficulty
import com.competitivewords.core.engine.AchievementId
import com.competitivewords.core.engine.AchievementProgress
import com.competitivewords.core.engine.BadgeTier
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.engine.ItemUnlockProgress

private enum class AchievementStatusFilter {
    ALL,
    IN_PROGRESS,
    UNLOCKED,
    LOCKED
}

internal data class BadgeTierVisuals(
    val accent: Color,
    val container: Color,
    val onContainer: Color
)

@Composable
internal fun badgeTierVisuals(tier: BadgeTier): BadgeTierVisuals {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return if (isDark) {
        when (tier) {
            BadgeTier.BRONZE -> BadgeTierVisuals(
                accent = Color(0xFFFDBA74),
                container = Color(0xFF451A03),
                onContainer = Color(0xFFFEF3C7)
            )
            BadgeTier.SILVER -> BadgeTierVisuals(
                accent = Color(0xFFCBD5E1),
                container = Color(0xFF1E293B),
                onContainer = Color(0xFFF1F5F9)
            )
            BadgeTier.GOLD -> BadgeTierVisuals(
                accent = Color(0xFFFDE047),
                container = Color(0xFF422006),
                onContainer = Color(0xFFFEF9C3)
            )
            BadgeTier.PLATINUM -> BadgeTierVisuals(
                accent = Color(0xFF7DD3FC),
                container = Color(0xFF082F49),
                onContainer = Color(0xFFE0F2FE)
            )
        }
    } else {
        when (tier) {
            BadgeTier.BRONZE -> BadgeTierVisuals(
                accent = Color(0xFF9A3F06),
                container = Color(0xFFFDE68A),
                onContainer = Color(0xFF5C2607)
            )
            BadgeTier.SILVER -> BadgeTierVisuals(
                accent = Color(0xFF475569),
                container = Color(0xFFE2E8F0),
                onContainer = Color(0xFF1E293B)
            )
            BadgeTier.GOLD -> BadgeTierVisuals(
                accent = Color(0xFF9A5504),
                container = Color(0xFFFEF08A),
                onContainer = Color(0xFF522D09)
            )
            BadgeTier.PLATINUM -> BadgeTierVisuals(
                accent = Color(0xFF0369A1),
                container = Color(0xFFBAE6FD),
                onContainer = Color(0xFF082F49)
            )
        }
    }
}

internal data class DifficultyVisuals(
    val accent: Color,
    val container: Color,
    val onContainer: Color
)

@Composable
internal fun difficultyVisuals(difficulty: AchievementDifficulty): DifficultyVisuals {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return if (isDark) {
        when (difficulty) {
            AchievementDifficulty.EASY -> DifficultyVisuals(
                accent = Color(0xFF86EFAC),
                container = Color(0xFF052E16),
                onContainer = Color(0xFFDCFCE7)
            )
            AchievementDifficulty.MEDIUM -> DifficultyVisuals(
                accent = Color(0xFF93C5FD),
                container = Color(0xFF172554),
                onContainer = Color(0xFFDBEAFE)
            )
            AchievementDifficulty.HARD -> DifficultyVisuals(
                accent = Color(0xFFFDBA74),
                container = Color(0xFF431407),
                onContainer = Color(0xFFFFEDD5)
            )
            AchievementDifficulty.EXPERT -> DifficultyVisuals(
                accent = Color(0xFFD8B4FE),
                container = Color(0xFF3B0764),
                onContainer = Color(0xFFF3E8FF)
            )
        }
    } else {
        when (difficulty) {
            AchievementDifficulty.EASY -> DifficultyVisuals(
                accent = Color(0xFF15803D),
                container = Color(0xFFDCFCE7),
                onContainer = Color(0xFF14532D)
            )
            AchievementDifficulty.MEDIUM -> DifficultyVisuals(
                accent = Color(0xFF1D4ED8),
                container = Color(0xFFDBEAFE),
                onContainer = Color(0xFF1E3A8A)
            )
            AchievementDifficulty.HARD -> DifficultyVisuals(
                accent = Color(0xFFC2410C),
                container = Color(0xFFFFEDD5),
                onContainer = Color(0xFF7C2D12)
            )
            AchievementDifficulty.EXPERT -> DifficultyVisuals(
                accent = Color(0xFF7E22CE),
                container = Color(0xFFF3E8FF),
                onContainer = Color(0xFF581C87)
            )
        }
    }
}

internal fun achievementCategoryIcon(category: AchievementCategory): ImageVector = when (category) {
    AchievementCategory.FIRST_STEPS -> AppIcons.AutoAwesome
    AchievementCategory.GAME_MODES -> AppIcons.SportsEsports
    AchievementCategory.CHALLENGES -> AppIcons.EventAvailable
    AchievementCategory.MILESTONES -> AppIcons.EmojiEvents
    AchievementCategory.WORDCRAFT -> AppIcons.Spellcheck
    AchievementCategory.MASTERY -> AppIcons.Psychology
    AchievementCategory.EXPLORER -> AppIcons.Map
}

internal fun achievementIcon(id: AchievementId): ImageVector = when (id) {
    // First Steps
    AchievementId.FIRST_SPECIAL_MODE -> AppIcons.SportsEsports
    AchievementId.FIRST_DAILY_CHALLENGE -> AppIcons.EventAvailable
    AchievementId.FIRST_WORD_LOOKUP -> Icons.Default.Search
    AchievementId.FIRST_PUZZLE_EXPORT -> Icons.Default.Share
    AchievementId.FIRST_CUSTOM_RULESET -> AppIcons.Tune
    AchievementId.FIRST_THEME_CUSTOMIZED -> AppIcons.Palette
    AchievementId.FIRST_SHIFTY_PLAY -> AppIcons.SwapHoriz
    AchievementId.FIRST_GROWING_PLAY -> AppIcons.TrendingUp
    AchievementId.FIRST_FFA_PLAY -> AppIcons.Bolt
    // Game Modes
    AchievementId.TERRITORY_VICTOR -> AppIcons.Map
    AchievementId.TERRITORY_CLUSTER_12 -> AppIcons.Stars
    AchievementId.DRAFT_VICTOR -> AppIcons.Style
    AchievementId.BOMB_DEFUSER_3 -> AppIcons.Whatshot
    AchievementId.BOMB_VICTOR -> AppIcons.MilitaryTech
    AchievementId.COOP_TEAM_VICTORY -> Icons.Default.Favorite
    AchievementId.COOP_GENEROUS_GIFTER -> Icons.Default.Star
    AchievementId.KOTH_VICTOR -> AppIcons.WorkspacePremium
    AchievementId.STRATEGIC_ALL_ROUNDER -> AppIcons.EmojiEvents
    // Challenges
    AchievementId.GRIDLOCK_SOLVER -> AppIcons.SwapHoriz
    AchievementId.GRIDLOCK_THREE_STARS -> AppIcons.Stars
    AchievementId.BRIDGE_CONNECTOR -> AppIcons.AllInclusive
    AchievementId.BOARD_CLEAR_PERFECT -> AppIcons.AutoAwesome
    AchievementId.CLEAR_BAG_VICTORY -> AppIcons.EmojiEvents
    AchievementId.SPEED_BLITZ_150 -> AppIcons.Bolt
    AchievementId.SPEED_BLITZ_250 -> AppIcons.Whatshot
    AchievementId.DAILY_PUZZLE_THREE_STARS -> Icons.Default.Star
    // Existing
    AchievementId.FIRST_VICTORY -> AppIcons.EmojiEvents
    AchievementId.RISING_CHAMPION -> AppIcons.MilitaryTech
    AchievementId.VETERAN_PLAYER -> AppIcons.WorkspacePremium
    AchievementId.POINT_HARVESTER -> AppIcons.TrendingUp
    AchievementId.SCORE_TITAN -> AppIcons.Stars
    AchievementId.WORD_COLLECTOR -> AppIcons.Spellcheck
    AchievementId.LEXICON_LEGEND -> AppIcons.MenuBook
    AchievementId.BIG_WORD_40 -> AppIcons.Bolt
    AchievementId.MONSTER_WORD_80 -> AppIcons.Whatshot
    AchievementId.FIRST_BINGO -> AppIcons.AutoAwesome
    AchievementId.BINGO_MASTER -> Icons.Default.Star
    AchievementId.BEAT_HARD_AI -> AppIcons.SmartToy
    AchievementId.GRANDMASTER_SLAYER -> AppIcons.Psychology
    AchievementId.DAILY_CHALLENGES_7 -> AppIcons.EventAvailable
    AchievementId.SOLITAIRE_250 -> Icons.Default.Person
    AchievementId.WRAP_NAVIGATOR -> AppIcons.AllInclusive
    AchievementId.ARCHITECT -> AppIcons.Tune
    AchievementId.POLYGLOT -> AppIcons.Language
    AchievementId.FOUR_WAY_THINKER -> AppIcons.Map
    AchievementId.MIRROR_MASTER -> AppIcons.SwapHoriz
    AchievementId.PALINDROME_WIZARD -> AppIcons.AutoAwesome
    AchievementId.HINT_FREE_STREAK_5 -> AppIcons.WorkspacePremium
    AchievementId.ITEM_DROP_HUNTER -> Icons.Default.Star
    AchievementId.DOUBLE_LETTER_PLAY -> AppIcons.Spellcheck
    AchievementId.TILE_STACK_PLAY -> AppIcons.TrendingUp
    AchievementId.DOUBLE_CROSS_PLAY -> AppIcons.SwapHoriz
    AchievementId.SOLID_WORD_18 -> AppIcons.Bolt
    AchievementId.RARE_TILE_STRIKE -> AppIcons.Whatshot
    AchievementId.FIVE_LETTER_WORD -> AppIcons.MenuBook
    AchievementId.EDGE_EXPLORER -> AppIcons.Map
    AchievementId.GRID_2X2_BUILDER -> AppIcons.Tune
    AchievementId.CORNER_CONQUEROR -> AppIcons.MilitaryTech
    AchievementId.TARGET_CELESTIAL -> AppIcons.Stars
    AchievementId.TARGET_TREASURE -> AppIcons.EmojiEvents
    AchievementId.SIX_LETTER_WORD -> AppIcons.MenuBook
    AchievementId.TARGET_ZAP -> AppIcons.Bolt
    AchievementId.HOT_WORD_30 -> AppIcons.Whatshot
    AchievementId.PALINDROME_PLAY -> AppIcons.AutoAwesome
    AchievementId.TARGET_ECHO -> AppIcons.SwapHoriz
    AchievementId.OCTO_WORDSMITH -> AppIcons.WorkspacePremium
    AchievementId.GRID_3X3_MASTER -> AppIcons.Stars
}

@Composable
internal fun BadgeMedallion(
    progress: AchievementProgress,
    size: Dp = 54.dp,
    modifier: Modifier = Modifier
) {
    val visuals = badgeTierVisuals(progress.tier)
    val unlocked = progress.isUnlocked
    val inProgress = progress.isInProgress
    val bgColor = when {
        unlocked -> visuals.container
        inProgress -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
    }
    val borderColor = when {
        unlocked -> visuals.accent
        inProgress -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val highContrast = LocalAccessibilitySettings.current.highContrast
    val iconTint = when {
        unlocked -> visuals.accent
        inProgress -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (highContrast) 0.85f else 0.68f)
    }

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(bgColor)
                .border(width = if (unlocked) 2.5.dp else 1.5.dp, color = borderColor, shape = CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = achievementIcon(progress.id),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(size * 0.52f)
            )
        }
        if (unlocked) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(visuals.accent),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

@Composable
internal fun AchievementProgressBarRow(
    progress: AchievementProgress,
    modifier: Modifier = Modifier
) {
    val visuals = badgeTierVisuals(progress.tier)
    val barColor = when {
        progress.isUnlocked -> visuals.accent
        progress.isInProgress -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val trackColor = MaterialTheme.colorScheme.surfaceVariant

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        LinearProgressIndicator(
            progress = { progress.progressFraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = barColor,
            trackColor = trackColor
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = tr(R.string.ach_progress_fraction, progress.clampedCurrent, progress.targetValue),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (progress.isInProgress || progress.isUnlocked) FontWeight.SemiBold else FontWeight.Normal,
                color = if (progress.isUnlocked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = tr(R.string.ach_progress_percent, progress.progressPercent),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (progress.isUnlocked) MaterialTheme.colorScheme.onSurface else if (progress.isInProgress) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun NewlyUnlockedBadgesBanner(
    newlyUnlocked: List<AchievementProgress>,
    modifier: Modifier = Modifier
) {
    if (newlyUnlocked.isEmpty()) return
    val res = LocalAppResources.current
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = AppIcons.EmojiEvents,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = tr(R.string.ach_newly_unlocked_banner),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
            newlyUnlocked.forEach { badge ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    BadgeMedallion(progress = badge, size = 40.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = AppLocalization.achievementTitle(res, badge.id),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            text = AppLocalization.achievementDesc(res, badge.id),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                        )
                    }
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        DifficultyPill(difficulty = badge.difficulty)
                        TierPill(tier = badge.tier, unlocked = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun DifficultyPill(difficulty: AchievementDifficulty) {
    val res = LocalAppResources.current
    val visuals = difficultyVisuals(difficulty)
    Surface(
        color = visuals.container,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, visuals.accent.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(visuals.accent)
            )
            Text(
                text = AppLocalization.achievementDifficultyLabel(res, difficulty),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = visuals.onContainer,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TierPill(tier: BadgeTier, unlocked: Boolean) {
    val res = LocalAppResources.current
    val visuals = badgeTierVisuals(tier)
    Surface(
        color = if (unlocked) visuals.container else MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, if (unlocked) visuals.accent.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant)
    ) {
        Text(
            text = AppLocalization.badgeTierLabel(res, tier),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = if (unlocked) visuals.onContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            maxLines = 1
        )
    }
}

@Composable
private fun CategorySectionHeader(
    category: AchievementCategory,
    earnedCount: Int,
    totalCount: Int
) {
    val res = LocalAppResources.current
    val fraction = if (totalCount == 0) 0f else earnedCount.toFloat() / totalCount.toFloat()
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .testTag("ach_section_${category.name.lowercase()}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = achievementCategoryIcon(category),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Text(
                    text = AppLocalization.achievementCategoryLabel(res, category),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    color = if (earnedCount == totalCount && totalCount > 0) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "$earnedCount / $totalCount",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (earnedCount == totalCount && totalCount > 0) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AchievementsScreen(
    uiState: AppUiState,
    onOpenPlayGamesAchievements: (() -> Unit)? = null,
    onBack: () -> Unit
) {
    val res = LocalAppResources.current
    val allAchievements = uiState.achievements
    var selectedCategory by remember { mutableStateOf<AchievementCategory?>(null) }
    var selectedDifficulty by remember { mutableStateOf<AchievementDifficulty?>(null) }
    var selectedStatus by remember { mutableStateOf(AchievementStatusFilter.ALL) }

    val unlockedCount = remember(allAchievements) { allAchievements.count { it.isUnlocked } }
    val inProgressCount = remember(allAchievements) { allAchievements.count { it.isInProgress } }
    val lockedCount = remember(allAchievements) { allAchievements.count { !it.isUnlocked && !it.isInProgress } }
    val totalCount = allAchievements.size
    val overallFraction = if (totalCount == 0) 0f else unlockedCount.toFloat() / totalCount.toFloat()
    val overallPercent = (overallFraction * 100f).toInt().coerceIn(0, 100)

    val filteredItems = remember(allAchievements, selectedCategory, selectedDifficulty, selectedStatus) {
        allAchievements.filter { item ->
            val catOk = selectedCategory == null || item.category == selectedCategory
            val diffOk = selectedDifficulty == null || item.difficulty == selectedDifficulty
            val statusOk = when (selectedStatus) {
                AchievementStatusFilter.ALL -> true
                AchievementStatusFilter.IN_PROGRESS -> item.isInProgress
                AchievementStatusFilter.UNLOCKED -> item.isUnlocked
                AchievementStatusFilter.LOCKED -> !item.isUnlocked && !item.isInProgress
            }
            catOk && diffOk && statusOk
        }.sortedWith(
            compareBy<AchievementProgress> { it.difficulty.ordinal }
                .thenByDescending { it.isUnlocked }
                .thenByDescending { it.isInProgress }
                .thenByDescending { it.progressFraction }
        )
    }

    val groupedByCategory = remember(filteredItems) {
        AchievementCategory.values().mapNotNull { cat ->
            val items = filteredItems.filter { it.category == cat }
            if (items.isEmpty()) null else cat to items
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        tr(R.string.ach_screen_title),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("ach_back_btn")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr(R.string.action_back))
                    }
                },
                actions = {
                    if (onOpenPlayGamesAchievements != null) {
                        IconButton(onClick = onOpenPlayGamesAchievements, modifier = Modifier.testTag("ach_play_games_btn")) {
                            Icon(
                                AppIcons.SportsEsports,
                                contentDescription = tr(R.string.pgs_achievements_btn)
                            )
                        }
                    }
                }
            )
        }
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Overall Progress & Interactive Difficulty Breakdown Hero Card
            item {
                ElevatedCard(
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = AppIcons.EmojiEvents,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tr(R.string.ach_earned_summary, unlockedCount, totalCount),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.semantics { heading() }
                                )
                                Text(
                                    text = "${tr(R.string.ach_status_in_progress)}: $inProgressCount",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                )
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.primary,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(
                                    text = tr(R.string.ach_progress_percent, overallPercent),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }

                        LinearProgressIndicator(
                            progress = { overallFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                                .clip(RoundedCornerShape(5.dp)),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)
                        )

                        // Interactive Difficulty Breakdown Row
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = tr(R.string.ach_difficulty_breakdown_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AchievementDifficulty.values().forEach { diff ->
                                    val diffTotal = allAchievements.count { it.difficulty == diff }
                                    val diffEarned = allAchievements.count { it.difficulty == diff && it.isUnlocked }
                                    val visuals = difficultyVisuals(diff)
                                    val isSelected = selectedDifficulty == diff
                                    Surface(
                                        color = if (isSelected) visuals.container else MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(
                                            width = if (isSelected) 2.dp else 1.dp,
                                            color = if (isSelected) visuals.accent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 56.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .selectable(
                                                selected = isSelected,
                                                role = Role.Tab,
                                                onClick = { selectedDifficulty = if (isSelected) null else diff }
                                            )
                                            .testTag("ach_difficulty_filter_${diff.name.lowercase()}")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 7.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .clip(CircleShape)
                                                    .background(visuals.accent)
                                            )
                                            Spacer(Modifier.height(3.dp))
                                            Text(
                                                text = "$diffEarned/$diffTotal",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = if (isSelected) visuals.onContainer else MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = AppLocalization.achievementDifficultyLabel(res, diff),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = if (isSelected) visuals.onContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Category Filter Strip
            item {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    item {
                        FilterChip(
                            selected = selectedCategory == null,
                            onClick = { selectedCategory = null },
                            label = { Text("${tr(R.string.ach_filter_all)} ($totalCount)") },
                            modifier = Modifier.testTag("ach_cat_chip_all")
                        )
                    }
                    items(AchievementCategory.values()) { category ->
                        val catTotal = allAchievements.count { it.category == category }
                        val catEarned = allAchievements.count { it.category == category && it.isUnlocked }
                        FilterChip(
                            selected = selectedCategory == category,
                            onClick = {
                                selectedCategory = if (selectedCategory == category) null else category
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = achievementCategoryIcon(category),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text("${AppLocalization.achievementCategoryLabel(res, category)} ($catEarned/$catTotal)")
                            },
                            modifier = Modifier.testTag("ach_cat_chip_${category.name.lowercase()}")
                        )
                    }
                }
            }

            // Status Filter Chips
            item {
                val statusChips = listOf(
                    AchievementStatusFilter.ALL to tr(R.string.ach_filter_all),
                    AchievementStatusFilter.IN_PROGRESS to "${tr(R.string.ach_filter_in_progress)} ($inProgressCount)",
                    AchievementStatusFilter.UNLOCKED to "${tr(R.string.ach_filter_unlocked)} ($unlockedCount)",
                    AchievementStatusFilter.LOCKED to "${tr(R.string.ach_filter_locked)} ($lockedCount)"
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(statusChips) { (status, label) ->
                        FilterChip(
                            selected = selectedStatus == status,
                            onClick = { selectedStatus = status },
                            label = { Text(label) },
                            modifier = Modifier.testTag("ach_status_chip_${status.name.lowercase()}")
                        )
                    }
                }
            }

            if (filteredItems.isEmpty()) {
                item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = tr(R.string.ach_empty_filter),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp)
                        )
                    }
                }
            } else if (selectedCategory == null) {
                // Grouped by Category with clean section headers
                groupedByCategory.forEach { (category, itemsInCat) ->
                    val allInCat = allAchievements.filter { it.category == category }
                    val earnedInCat = allInCat.count { it.isUnlocked }
                    item(key = "header_${category.name}") {
                        CategorySectionHeader(
                            category = category,
                            earnedCount = earnedInCat,
                            totalCount = allInCat.size
                        )
                    }
                    items(itemsInCat, key = { it.id.name }) { item ->
                        AchievementBadgeCard(
                            progress = item,
                            itemUnlockProgress = uiState.itemModeProgress
                        )
                    }
                }
            } else {
                // Focused single-category view with header
                val cat = selectedCategory!!
                val allInCat = allAchievements.filter { it.category == cat }
                item(key = "header_single_${cat.name}") {
                    CategorySectionHeader(
                        category = cat,
                        earnedCount = allInCat.count { it.isUnlocked },
                        totalCount = allInCat.size
                    )
                }
                items(filteredItems, key = { it.id.name }) { item ->
                    AchievementBadgeCard(
                        progress = item,
                        itemUnlockProgress = uiState.itemModeProgress
                    )
                }
            }
        }
    }
}

@Composable
private fun AchievementBadgeCard(
    progress: AchievementProgress,
    itemUnlockProgress: ItemUnlockProgress = ItemUnlockProgress()
) {
    val res = LocalAppResources.current
    val visuals = badgeTierVisuals(progress.tier)
    val linkedItem = remember(progress.id) { ItemType.forAchievement(progress.id) }
    val itemRevealed = linkedItem != null && (progress.isUnlocked || itemUnlockProgress.isUnlocked(linkedItem))
    val cardBorder = when {
        progress.isUnlocked -> BorderStroke(1.5.dp, visuals.accent.copy(alpha = 0.65f))
        progress.isInProgress -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
        else -> null
    }
    OutlinedCard(
        border = cardBorder ?: CardDefaults.outlinedCardBorder(),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (progress.isUnlocked) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ach_card_${progress.id.name.lowercase()}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                BadgeMedallion(progress = progress, size = 54.dp)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = AppLocalization.achievementTitle(res, progress.id),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = AppLocalization.achievementDesc(res, progress.id),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        DifficultyPill(difficulty = progress.difficulty)
                        TierPill(tier = progress.tier, unlocked = progress.isUnlocked)
                        Text(
                            text = when {
                                progress.isUnlocked -> tr(R.string.ach_status_unlocked)
                                progress.isInProgress -> tr(R.string.ach_status_in_progress)
                                else -> tr(R.string.ach_status_locked)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = when {
                                progress.isUnlocked -> MaterialTheme.colorScheme.onSurface
                                progress.isInProgress -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    if (linkedItem != null) {
                        Surface(
                            color = if (itemRevealed) {
                                MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
                            },
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = if (itemRevealed) {
                                    tr(
                                        R.string.ach_unlocks_item,
                                        "${linkedItem.badgeGlyph} ${itemTypeDisplayName(linkedItem)}"
                                    )
                                } else {
                                    tr(R.string.ach_unlocks_mystery_item)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (itemRevealed) {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            // Always show progress bar + exact current/target & percentage (highlights partial progress!)
            AchievementProgressBarRow(progress = progress)
        }
    }
}
