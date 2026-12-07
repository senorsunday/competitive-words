package com.competitivewords.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.core.engine.PlayerAnalyticsEngine

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsAnalyticsScreen(
    uiState: AppUiState,
    onOpenPlayGamesLeaderboards: (() -> Unit)? = null,
    onBack: () -> Unit
) {
    val report = uiState.analytics
    val gbStats = uiState.growingBoardStats
    val res = LocalAppResources.current
    var showEloDisclaimerDialog by remember { mutableStateOf(false) }

    if (showEloDisclaimerDialog) {
        AlertDialog(
            onDismissRequest = { showEloDisclaimerDialog = false },
            icon = { Icon(Icons.Default.Info, contentDescription = null) },
            title = { Text(tr(R.string.stats_elo_disclaimer_title), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    tr(R.string.stats_elo_disclaimer_body),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { showEloDisclaimerDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) { Text(tr(R.string.action_close)) }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        tr(R.string.stats_screen_title),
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
                    if (onOpenPlayGamesLeaderboards != null) {
                        IconButton(onClick = onOpenPlayGamesLeaderboards) {
                            Icon(
                                AppIcons.Leaderboard,
                                contentDescription = tr(R.string.pgs_leaderboards_btn)
                            )
                        }
                    }
                }
            )
        }
    ) { pad ->
        if (report.totalMatches == 0 && !gbStats.hasAnyRecord) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            AppIcons.TrendingUp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            tr(R.string.stats_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (gbStats.hasAnyRecord) {
                item {
                    ElevatedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("stats_growing_board_card")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = tr(R.string.stats_gb_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.semantics { heading() }
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AnalyticsStatPill(
                                    label = tr(R.string.stats_gb_best_size),
                                    value = if (gbStats.bestBoardSize > 0) "${gbStats.bestBoardSize}×${gbStats.bestBoardSize}" else "—",
                                    subtitle = if (gbStats.bestStageReached > 0) tr(R.string.stats_gb_best_stage, gbStats.bestStageReached) else "—",
                                    modifier = Modifier.weight(1f)
                                )
                                AnalyticsStatPill(
                                    label = tr(R.string.stats_gb_games_played),
                                    value = gbStats.gamesPlayed.toString(),
                                    subtitle = if (gbStats.bestHardDecayBoardSize > 0) {
                                        tr(R.string.stats_gb_best_decay, gbStats.bestHardDecayBoardSize)
                                    } else {
                                        "—"
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (gbStats.bestSoloScore > 0 || gbStats.bestCoopScore > 0 || gbStats.bestCompetitiveScore > 0) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (gbStats.bestSoloScore > 0) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                text = tr(R.string.stats_gb_best_solo, gbStats.bestSoloScore),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                    if (gbStats.bestCoopScore > 0) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                text = tr(R.string.stats_gb_best_coop, gbStats.bestCoopScore),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                    if (gbStats.bestCompetitiveScore > 0) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.tertiaryContainer,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                text = tr(R.string.stats_gb_best_comp, gbStats.bestCompetitiveScore),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (report.totalMatches > 0) {
            // Elo Hero Card
            item {
                ElevatedCard(
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        tr(R.string.stats_elo_title),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                    )
                                    IconButton(
                                        onClick = { showEloDisclaimerDialog = true },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Info,
                                            contentDescription = tr(R.string.stats_elo_disclaimer_title),
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        report.currentElo.toString(),
                                        style = MaterialTheme.typography.headlineMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    if (report.eloDeltaLastMatch != 0) {
                                        val sign = if (report.eloDeltaLastMatch > 0) "+" else ""
                                        Text(
                                            "$sign${report.eloDeltaLastMatch}",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (report.eloDeltaLastMatch > 0) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.primary,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(
                                    tr(R.string.stats_elo_peak, report.peakElo),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }

                        if (report.eloHistory.size >= 2) {
                            Text(
                                tr(R.string.stats_elo_trend),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                            )
                            TrendSparklineChart(
                                points = report.eloHistory,
                                lineColor = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.fillMaxWidth().height(90.dp)
                            )
                        }

                        Text(
                            tr(R.string.stats_elo_disclaimer_short),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
                        )
                    }
                }
            }

            // Key Competitive Metrics Grid
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AnalyticsStatPill(
                        label = tr(R.string.stats_win_rate),
                        value = "${report.winRatePercent}%",
                        subtitle = tr(R.string.stats_record_wdl, report.wins, report.draws, report.losses),
                        modifier = Modifier.weight(1f)
                    )
                    AnalyticsStatPill(
                        label = tr(R.string.stats_best_streak),
                        value = report.bestWinStreak.toString(),
                        subtitle = "${tr(R.string.home_stat_avg_score)}: ${report.averageScore}",
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AnalyticsStatPill(
                        label = tr(R.string.stats_best_score),
                        value = tr(R.string.unit_pts, report.bestMatchScore),
                        subtitle = "${tr(R.string.home_stat_games)}: ${report.totalMatches}",
                        modifier = Modifier.weight(1f)
                    )
                    AnalyticsStatPill(
                        label = tr(R.string.home_stat_best_word),
                        value = if (report.highestWordScore > 0) report.highestWord else "—",
                        subtitle = if (report.highestWordScore > 0) tr(R.string.unit_pts, report.highestWordScore) else "—",
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Rated vs. Unrated & Hint-Free Win Streak Card
            item {
                ElevatedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("stats_rated_card")
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            tr(R.string.stats_rated_section_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = tr(R.string.stats_rated_count, report.ratedMatches),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                )
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = tr(R.string.stats_unrated_hints_count, report.unratedHintMatches),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                )
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = tr(R.string.stats_unrated_replays_count, report.unratedReplayMatches),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                )
                            }
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = tr(
                                    R.string.stats_hint_free_streak,
                                    report.currentHintFreeWinStreak,
                                    report.bestHintFreeWinStreak
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            // Wordcraft & Special Plays Card
            if (report.totalWordsPlayed > 0 || report.totalBingos > 0 || report.totalReverseWords > 0 ||
                report.totalBidirectionalDoubles > 0 || report.totalPalindromeTriples > 0
            ) {
                item {
                    ElevatedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("stats_wordcraft_card")
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                tr(R.string.stats_wordcraft_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AnalyticsStatPill(
                                    label = tr(R.string.stats_avg_pts_turn),
                                    value = "%.1f".format(report.averagePointsPerTurn),
                                    subtitle = tr(R.string.stats_total_words, report.totalWordsPlayed),
                                    modifier = Modifier.weight(1f)
                                )
                                AnalyticsStatPill(
                                    label = tr(R.string.stats_total_bingos),
                                    value = report.totalBingos.toString(),
                                    subtitle = tr(R.string.stats_special_reverse, report.totalReverseWords),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (report.totalBidirectionalDoubles > 0 || report.totalPalindromeTriples > 0) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            text = tr(R.string.stats_special_bidir, report.totalBidirectionalDoubles),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                        )
                                    }
                                    Surface(
                                        color = MaterialTheme.colorScheme.tertiaryContainer,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            text = tr(R.string.stats_special_palindrome, report.totalPalindromeTriples),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Recent Match Score Sparkline
            if (report.recentScores.size >= 2) {
                item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                tr(R.string.stats_score_trend),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                            TrendSparklineChart(
                                points = report.recentScores,
                                lineColor = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.fillMaxWidth().height(90.dp)
                            )
                        }
                    }
                }
            }

            // By Board Topology Breakdown
            if (report.topologyBreakdown.isNotEmpty()) {
                item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                tr(R.string.stats_by_topology),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                            report.topologyBreakdown.forEach { bucket ->
                                BreakdownBarRow(
                                    title = bucket.label,
                                    detail = "${bucket.played}  •  ${bucket.winRatePercent}%  •  avg ${bucket.averageScore}",
                                    fraction = bucket.winRatePercent / 100f
                                )
                            }
                        }
                    }
                }
            }

            // By Computer Difficulty Level
            if (report.aiTierBreakdown.isNotEmpty()) {
                item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                tr(R.string.stats_by_ai_tier),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                            report.aiTierBreakdown.forEach { tierStat ->
                                BreakdownBarRow(
                                    title = AppLocalization.aiLevelLabel(res, tierStat.tier),
                                    detail = "${tierStat.wins}/${tierStat.played} (${tierStat.winRatePercent}%)",
                                    fraction = tierStat.winRatePercent / 100f
                                )
                            }
                        }
                    }
                }
            }

            // Head-to-Head Rivalries
            if (report.headToHead.isNotEmpty()) {
                item {
                    Text(
                        tr(R.string.stats_head_to_head),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp).semantics { heading() }
                    )
                }
                items(report.headToHead, key = { it.peerId }) { h2h ->
                    HeadToHeadCard(record = h2h)
                }
            }
            }
        }
    }
}

@Composable
private fun AnalyticsStatPill(
    label: String,
    value: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    ElevatedCard(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun BreakdownBarRow(
    title: String,
    detail: String,
    fraction: Float
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LinearProgressIndicator(
            progress = { fraction.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp))
        )
    }
}

@Composable
private fun HeadToHeadCard(record: PlayerAnalyticsEngine.HeadToHeadRecord) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    record.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    tr(R.string.stats_record_wdl, record.wins, record.draws, record.losses),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    "${record.winRatePercent}%",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun TrendSparklineChart(
    points: List<Int>,
    lineColor: Color,
    modifier: Modifier = Modifier
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier = modifier) {
        if (points.size < 2) return@Canvas
        val minVal = points.minOrNull() ?: 0
        val maxVal = points.maxOrNull() ?: 1
        val span = (maxVal - minVal).coerceAtLeast(10).toFloat()
        val padX = 12f
        val padY = 12f
        val w = (size.width - padX * 2f).coerceAtLeast(1f)
        val h = (size.height - padY * 2f).coerceAtLeast(1f)

        // Subtle horizontal reference lines
        drawLine(gridColor.copy(alpha = 0.45f), Offset(padX, padY), Offset(size.width - padX, padY), 1f)
        drawLine(gridColor.copy(alpha = 0.45f), Offset(padX, size.height - padY), Offset(size.width - padX, size.height - padY), 1f)

        val path = Path()
        val coords = points.mapIndexed { idx, v ->
            val x = padX + (idx.toFloat() / (points.size - 1).toFloat()) * w
            val normY = (v - minVal).toFloat() / span
            val y = size.height - padY - normY * h
            Offset(x, y)
        }
        coords.forEachIndexed { idx, pt ->
            if (idx == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
        }
        drawPath(path, color = lineColor, style = Stroke(width = 5f, cap = StrokeCap.Round))
        coords.forEach { pt ->
            drawCircle(color = lineColor, radius = 6f, center = pt)
        }
    }
}
