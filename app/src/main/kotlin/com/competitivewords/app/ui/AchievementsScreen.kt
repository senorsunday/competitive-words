package com.competitivewords.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.core.engine.AchievementCategory
import com.competitivewords.core.engine.AchievementId
import com.competitivewords.core.engine.AchievementProgress
import com.competitivewords.core.engine.BadgeTier
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.engine.ItemUnlockProgress

private enum class AchievementFilter {
    ALL,
    IN_PROGRESS,
    UNLOCKED,
    MILESTONES,
    WORDCRAFT,
    MASTERY,
    EXPLORER
}

internal data class BadgeTierVisuals(
    val accent: Color,
    val container: Color,
    val onContainer: Color
)

@Composable
internal fun badgeTierVisuals(tier: BadgeTier): BadgeTierVisuals = when (tier) {
    BadgeTier.BRONZE -> BadgeTierVisuals(
        accent = Color(0xFFB45309),
        container = Color(0xFFFDE68A).copy(alpha = 0.45f),
        onContainer = Color(0xFF78350F)
    )
    BadgeTier.SILVER -> BadgeTierVisuals(
        accent = Color(0xFF64748B),
        container = Color(0xFFE2E8F0).copy(alpha = 0.7f),
        onContainer = Color(0xFF334155)
    )
    BadgeTier.GOLD -> BadgeTierVisuals(
        accent = Color(0xFFD97706),
        container = Color(0xFFFEF08A).copy(alpha = 0.65f),
        onContainer = Color(0xFF713F12)
    )
    BadgeTier.PLATINUM -> BadgeTierVisuals(
        accent = Color(0xFF0284C7),
        container = Color(0xFFBAE6FD).copy(alpha = 0.55f),
        onContainer = Color(0xFF0C4A6E)
    )
}

internal fun achievementIcon(id: AchievementId): ImageVector = when (id) {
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
    val iconTint = when {
        unlocked -> visuals.accent
        inProgress -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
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
                color = if (progress.isUnlocked) visuals.accent else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = tr(R.string.ach_progress_percent, progress.progressPercent),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (progress.isUnlocked) visuals.accent else if (progress.isInProgress) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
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
                    TierPill(tier = badge.tier, unlocked = true)
                }
            }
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
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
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
    var selectedFilter by remember { mutableStateOf(AchievementFilter.ALL) }

    val unlockedCount = remember(allAchievements) { allAchievements.count { it.isUnlocked } }
    val inProgressCount = remember(allAchievements) { allAchievements.count { it.isInProgress } }
    val totalCount = allAchievements.size
    val overallFraction = if (totalCount == 0) 0f else unlockedCount.toFloat() / totalCount.toFloat()
    val overallPercent = (overallFraction * 100f).toInt().coerceIn(0, 100)

    val filteredItems = remember(allAchievements, selectedFilter) {
        val subset = when (selectedFilter) {
            AchievementFilter.ALL -> allAchievements
            AchievementFilter.IN_PROGRESS -> allAchievements.filter { it.isInProgress }
            AchievementFilter.UNLOCKED -> allAchievements.filter { it.isUnlocked }
            AchievementFilter.MILESTONES -> allAchievements.filter { it.category == AchievementCategory.MILESTONES }
            AchievementFilter.WORDCRAFT -> allAchievements.filter { it.category == AchievementCategory.WORDCRAFT }
            AchievementFilter.MASTERY -> allAchievements.filter { it.category == AchievementCategory.MASTERY }
            AchievementFilter.EXPLORER -> allAchievements.filter { it.category == AchievementCategory.EXPLORER }
        }
        subset.sortedWith(
            compareByDescending<AchievementProgress> { it.isUnlocked }
                .thenByDescending { it.isInProgress }
                .thenByDescending { it.progressFraction }
        )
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
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr(R.string.action_back))
                    }
                },
                actions = {
                    if (onOpenPlayGamesAchievements != null) {
                        IconButton(onClick = onOpenPlayGamesAchievements) {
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
            // Overall Progress Hero Card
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

                        // Tier Breakdown Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BadgeTier.values().forEach { tier ->
                                val tierTotal = allAchievements.count { it.tier == tier }
                                val tierEarned = allAchievements.count { it.tier == tier && it.isUnlocked }
                                val visuals = badgeTierVisuals(tier)
                                Surface(
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(visuals.accent)
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = "$tierEarned/$tierTotal",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = AppLocalization.badgeTierLabel(res, tier),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Filter Chips Row
            item {
                val filterChips = listOf(
                    AchievementFilter.ALL to "${tr(R.string.ach_filter_all)} ($totalCount)",
                    AchievementFilter.IN_PROGRESS to "${tr(R.string.ach_filter_in_progress)} ($inProgressCount)",
                    AchievementFilter.UNLOCKED to "${tr(R.string.ach_filter_unlocked)} ($unlockedCount)",
                    AchievementFilter.MILESTONES to AppLocalization.achievementCategoryLabel(res, AchievementCategory.MILESTONES),
                    AchievementFilter.WORDCRAFT to AppLocalization.achievementCategoryLabel(res, AchievementCategory.WORDCRAFT),
                    AchievementFilter.MASTERY to AppLocalization.achievementCategoryLabel(res, AchievementCategory.MASTERY),
                    AchievementFilter.EXPLORER to AppLocalization.achievementCategoryLabel(res, AchievementCategory.EXPLORER)
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(filterChips) { (filter, label) ->
                        FilterChip(
                            selected = selectedFilter == filter,
                            onClick = { selectedFilter = filter },
                            label = { Text(label) }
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
            } else {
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
        modifier = Modifier.fillMaxWidth()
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
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = AppLocalization.achievementTitle(res, progress.id),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(6.dp))
                        TierPill(tier = progress.tier, unlocked = progress.isUnlocked)
                    }
                    Text(
                        text = AppLocalization.achievementDesc(res, progress.id),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = AppLocalization.achievementCategoryLabel(res, progress.category),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = when {
                                progress.isUnlocked -> tr(R.string.ach_status_unlocked)
                                progress.isInProgress -> tr(R.string.ach_status_in_progress)
                                else -> tr(R.string.ach_status_locked)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = when {
                                progress.isUnlocked -> visuals.accent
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
