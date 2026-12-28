package dev.ondt.zulix.ui.statistics

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.statistics.Breakdown
import dev.ondt.zulix.core.statistics.DailyCounts
import dev.ondt.zulix.core.statistics.Points
import dev.ondt.zulix.core.statistics.Statistics
import dev.ondt.zulix.ui.BuiltInParts
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppFilterChip
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.ChipText
import dev.ondt.zulix.ui.components.ChoiceGroup
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.chipIconSize
import dev.ondt.zulix.ui.rememberPartsOfPlace
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.use24HourTime
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate

/** The last days that every chart on the page shows. */
private enum class Period(@param:StringRes val label: Int, val days: Int) {
    WEEK(R.string.statistics_week, 7),
    MONTH(R.string.statistics_month, 30),
    YEAR(R.string.statistics_year, 365),
    ALL(R.string.statistics_all_time, Int.MAX_VALUE),
}

private enum class Grouping(@param:StringRes val label: Int) {
    DAILY(R.string.statistics_daily),
    WEEKLY(R.string.statistics_weekly),
    CUMULATIVE(R.string.statistics_cumulative),
}

private enum class Active(@param:StringRes val label: Int) {
    DAILY(R.string.statistics_active_daily),
    FIFTEEN_DAYS(R.string.statistics_active_fifteen_days),
    TOTAL(R.string.statistics_active_total),
}

/** How much the organization uses Zulip: the web app's /stats. */
@Composable
fun StatisticsScreen(onBack: () -> Unit, viewModel: StatisticsViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    Scaffold(topBar = { PageTopBar(stringResource(R.string.statistics), onBack) }) { padding ->
        val bars = padding.behindGestureBar()
        val content = viewModel.statistics ?: return@Scaffold
        Box(Modifier.padding(bars).fillMaxSize()) {
            ServerContentView(content, Modifier.fillMaxSize(), stringResource(R.string.statistics_failed)) { statistics ->
                if (statistics.isEmpty) {
                    EmptyState(
                        R.drawable.ic_symbol_bar_chart,
                        stringResource(R.string.statistics_not_ready),
                        text = stringResource(R.string.statistics_not_ready_text),
                    )
                } else {
                    val scroll = rememberScrollState()
                    InParts {
                        // In here, as it would lose its place without its content.
                        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = padding.bottomBehind(bars) + 4.dp)) {
                            // Not a padding, which the period bar would leave free above it.
                            Spacer(Modifier.height(4.dp))
                            StatisticsContent(statistics, realm) { scroll.value }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Built with the screen if it's there as that opens, or else in the next frames. Both are the same place in the composition,
 * so what's saved in it is found again after a rotation.
 */
@Composable
private fun InParts(content: @Composable () -> Unit) {
    val place = LocalPlace.current
    val isOpening = remember { place?.isShown == false }
    val parts = if (isOpening) rememberPartsOfPlace() else remember { BuiltInParts() }
    if (!isOpening) LaunchedEffect(parts) { parts.buildAndShow() }
    BuiltInParts(parts, content)
}

@Composable
private fun ColumnScope.StatisticsContent(statistics: Statistics, realm: RealmState?, scrolled: () -> Int) {
    val days =
        with(statistics) { listOfNotNull(byClient?.days, byRecipient?.days, users?.total?.days, sent?.humans?.days).maxOrNull() ?: 0 }
    val periods = Period.entries.filter { it == Period.ALL || it.days <= days }
    var chosen by rememberSaveable { mutableStateOf(Period.MONTH) }
    // As in the web app.
    val period = chosen.takeIf { it in periods } ?: Period.ALL
    if (!statistics.hasDailyCounts) GroupNote(stringResource(R.string.statistics_partly_ready), Modifier.padding(top = 8.dp))
    Summary(statistics, realm)
    PeriodBar(periods, period, { chosen = it }, scrolled)

    ChartCard(R.string.statistics_active_users, statistics.users) { users ->
        var shown by rememberSaveable { mutableStateOf(Active.TOTAL) }
        CardChoice(Active.entries.map { it to stringResource(it.label) }, shown) { shown = it }
        val counts = when (shown) {
            Active.DAILY -> users.daily
            Active.FIFTEEN_DAYS -> users.fifteenDays
            Active.TOTAL -> users.total
        }
        TimeChart(
            stringResource(R.string.statistics_active_users) + ", " + stringResource(shown.label),
            listOf(Series(R.string.statistics_users, ZulixTheme.colors.chartEveryone, counts)),
            period,
            Grouping.DAILY,
            isLevel = true,
        )
    }
    ChartCard(R.string.statistics_sent, statistics.sent) { sent ->
        val colors = ZulixTheme.colors
        TimeCard(
            R.string.statistics_sent,
            listOf(
                Series(R.string.statistics_humans, colors.chartEveryone, sent.humans),
                Series(R.string.statistics_bots, colors.chartBots, sent.bots),
                Series(R.string.statistics_me, colors.chartYou, sent.you),
            ),
            period,
            sent.isLastDayPartial,
        )
    }
    ChartCard(R.string.statistics_read, statistics.read) { read ->
        val colors = ZulixTheme.colors
        TimeCard(
            R.string.statistics_read,
            listOf(
                Series(R.string.statistics_everyone, colors.chartEveryone, read.everyone),
                Series(R.string.statistics_me, colors.chartYou, read.you),
            ),
            period,
            read.isLastDayPartial,
        )
    }
    ChartCard(R.string.statistics_by_recipient, statistics.byRecipient) { Shares(it, period) }
    ChartCard(R.string.statistics_by_client, statistics.byClient) { Shares(it, period) }

    statistics.updatedAt?.let {
        val updated = Instant.ofEpochSecond(it)
        val date = Times.shortDate(Times.day(updated))
        GroupNote(stringResource(R.string.statistics_updated, date, Times.time(updated, use24HourTime(realm?.settings))))
    }
}

/** The numbers above the charts, which are always of now. */
@Composable
private fun Summary(statistics: Statistics, realm: RealmState?) {
    val guests = remember(realm?.users) { realm?.users?.values?.count { it.isGuest && it.isActive && !it.isBot } }
    val users = statistics.users?.takeIf { statistics.hasDailyCounts }
    val sent = statistics.sent
    val context = LocalContext.current
    val unknown = stringResource(R.string.statistics_unknown)
    fun count(count: Long?) = count?.let(::fullCount) ?: unknown
    Card {
        SummaryRow(
            R.string.statistics_users to count(users?.total?.last),
            R.string.statistics_users_active to count(users?.fifteenDays?.last),
        )
        SummaryRow(
            R.string.statistics_messages to count(sent?.run { humans.sum + bots.sum }),
            R.string.statistics_messages_month to count(sent?.run { humans.sumOf(Period.MONTH.days) + bots.sumOf(Period.MONTH.days) }),
        )
        SummaryRow(
            R.string.statistics_guests to count(guests?.toLong()),
            R.string.statistics_storage to (statistics.uploadSpace?.let { Formatter.formatShortFileSize(context, it) } ?: unknown),
        )
    }
}

@Composable
private fun SummaryRow(vararg figures: Pair<Int, String>) = Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    for ((label, value) in figures) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            Quiet(stringResource(label))
        }
    }
}

/** Which days the charts below show. It stays at the top while they scroll. */
@Composable
private fun PeriodBar(periods: List<Period>, period: Period, onChoose: (Period) -> Unit, scrolled: () -> Int) {
    if (periods.size < 2) return
    var top by remember { mutableFloatStateOf(Float.MAX_VALUE) }
    Box(
        Modifier.zIndex(1f)
            .onPlaced { top = it.positionInParent().y }
            .graphicsLayer { translationY = (scrolled() - top).coerceAtLeast(0f) }
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = GroupMargin).padding(bottom = 8.dp),
    ) { Choice(periods.map { it to stringResource(it.label) }, period, GroupMargin * 2, R.drawable.ic_symbol_calendar_month, onChoose) }
}

/** Connected buttons, or with large text a menu, so that the charts below don't get far away. */
@Composable
private fun <T> Choice(choices: List<Pair<T, String>>, chosen: T, margins: Dp, icon: Int, onChoose: (T) -> Unit) = ChoiceGroup(
    choices,
    chosen,
    onChoose,
    ifTooWide = {
        var isOpen by remember { mutableStateOf(false) }
        Box {
            AppFilterChip(choices.first { it.first == chosen }.second, isOn = false, onClick = { isOpen = true }, opensMore = true)
            AppMenu(
                isOpen,
                { isOpen = false },
                choices.map { (choice, label) ->
                    val shown = if (choice == chosen) R.drawable.ic_symbol_check else icon
                    MenuAction(label, shown) { onChoose(choice) }
                },
            )
        }
    },
    sheetMargins = margins,
)

@Composable
private fun <T> CardChoice(choices: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) = Box(Modifier.withoutTouchRoom(4.dp)) {
    Choice(choices, chosen, (GroupMargin + CardPadding) * 2, R.drawable.ic_symbol_bar_chart, onChoose)
}

/** For something whose touch area is taller by [room] above and below than it looks, so that it's spaced as it looks. */
private fun Modifier.withoutTouchRoom(room: Dp) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val above = room.roundToPx()
    layout(placeable.width, (placeable.height - 2 * above).coerceAtLeast(0)) { placeable.place(0, -above) }
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) = Group {
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(CardPadding),
        Arrangement.spacedBy(16.dp),
        content = content,
    )
}

/** With [content] about [data], if the server has any. */
@Composable
private fun <T : Any> ChartCard(@StringRes title: Int, data: T?, content: @Composable ColumnScope.(T) -> Unit) {
    GroupHeading(stringResource(title))
    Card { if (data == null) Quiet(stringResource(R.string.statistics_no_data)) else content(data) }
}

/** One thing that's counted: its name, its color, which it has in all charts, and its numbers. */
private class Series(@param:StringRes val name: Int, val color: Color, val counts: DailyCounts)

/** Messages over time, by day or week or all of them so far, of those [series] that are chosen. At first it's only the first. */
@Composable
private fun TimeCard(@StringRes title: Int, series: List<Series>, period: Period, isLastPartial: Boolean) {
    var chosen by rememberSaveable { mutableStateOf<Grouping?>(null) }
    // As in the web app, whose charts begin with weeks once there are twelve of them.
    val isLong = minOf(period.days, series.first().counts.days) >= 12 * DailyCounts.WEEK
    val grouping = chosen ?: if (isLong) Grouping.WEEKLY else Grouping.DAILY
    var shown by rememberSaveable { mutableIntStateOf(1) } // a bit for each of them
    CardChoice(Grouping.entries.map { it to stringResource(it.label) }, grouping) { chosen = it }
    TimeChart(
        stringResource(title) + ", " + stringResource(grouping.label),
        series,
        period,
        grouping,
        isLevel = grouping == Grouping.CUMULATIVE,
        isLastPartial = isLastPartial,
        isShown = { shown and (1 shl it) != 0 },
    )
    FlowRow(Modifier.withoutTouchRoom(8.dp), Arrangement.spacedBy(8.dp)) {
        series.forEachIndexed { index, one ->
            SeriesChip(stringResource(one.name), one.color, shown and (1 shl index) != 0) { shown = shown xor (1 shl index) }
        }
    }
}

/** A filter chip that's also the chart's legend: the line's color in place of the check, and no violet, on which it would clash. */
@Composable
private fun SeriesChip(name: String, color: Color, isOn: Boolean, onClick: () -> Unit) = FilterChip(
    isOn,
    onClick,
    label = { ChipText(AnnotatedString(name)) },
    shapes = FilterChipDefaults.shapes(),
    leadingIcon = {
        Box(Modifier.size(chipIconSize), Alignment.Center) {
            Dot(if (isOn) color else MaterialTheme.colorScheme.outline, 12.dp, isFilled = isOn)
        }
    },
    colors = FilterChipDefaults.filterChipColors(
        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        selectedContainerColor = ZulixTheme.colors.chartLegend,
        selectedLabelColor = MaterialTheme.colorScheme.onSurface,
    ),
)

@Composable
private fun Dot(color: Color, size: Dp, isFilled: Boolean = true) =
    Box(Modifier.size(size).then(if (isFilled) Modifier.background(color, CircleShape) else Modifier.border(2.dp, color, CircleShape)))

/**
 * A chart with a date and the numbers there above it: of the point that was chosen, or else of the whole period, which for
 * what [isLevel] rather than a number of its own for each day is the last one.
 */
@Composable
private fun TimeChart(
    title: String,
    series: List<Series>,
    period: Period,
    grouping: Grouping,
    isLevel: Boolean,
    isLastPartial: Boolean = false,
    isShown: (Int) -> Boolean = { true },
) {
    val points = remember(series.map { it.counts }, period, grouping) {
        series.map {
            when (grouping) {
                Grouping.DAILY -> it.counts.daily(period.days)
                Grouping.WEEKLY -> it.counts.weekly(period.days)
                Grouping.CUMULATIVE -> it.counts.cumulative(period.days)
            }
        }
    }
    // A week ends on Saturday.
    val isLastPointPartial =
        isLastPartial ||
            (grouping == Grouping.WEEKLY && series.first().counts.run { days > 0 && daily(1).day(0).dayOfWeek != DayOfWeek.SATURDAY })
    val visible = series.indices.filter(isShown)
    val colors = series.map { it.color }
    val lines = remember(points, visible, colors) { visible.map { ChartLine(colors[it], points[it]) } }
    val days = points.first()
    // Its day, which stays the same when there are new numbers.
    var selectedDay by rememberSaveable(period, grouping) { mutableStateOf<LocalDate?>(null) }
    val selected = { selectedDay?.let(days::indexOf) }
    val resources = LocalResources.current
    fun name(index: Int): String {
        val date = fullDate(days.day(index))
        val named = if (grouping == Grouping.WEEKLY) resources.getString(R.string.statistics_week_of, date) else date
        return if (isLastPointPartial && index == days.size - 1) resources.getString(R.string.statistics_so_far, named) else named
    }
    fun value(points: Points, index: Int?) = when {
        index != null -> points.values[index]
        isLevel -> points.values.last()
        else -> points.values.sum()
    }
    val at = selected()
    // The first week may begin before the numbers do.
    val firstDay = remember(points) { maxOf(days.day(0), series.first().counts.daily().day(0)) }
    val label = when {
        at != null -> name(at)
        isLevel || days.size == 1 -> name(days.size - 1)
        else -> stringResource(R.string.statistics_dates, fullDate(firstDay), fullDate(lastDay(days, grouping, series.first().counts)))
    }
    val values = visible.map { stringResource(series[it].name) + " " + fullCount(value(points[it], at)) }
    Column(Modifier.clearAndSetSemantics {}) {
        // The chart says it.
        Quiet(label)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            series.forEachIndexed { index, one ->
                // Always in the same place, whichever others show.
                Column(Modifier.weight(1f)) {
                    val isVisible = index in visible
                    Text(
                        if (isVisible) shortIfLong(value(points[index], at)) else "",
                        maxLines = 1,
                        style = MaterialTheme.typography.titleLarge,
                        // With large text it would be cut, which looks like another number.
                        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = MaterialTheme.typography.titleLarge.fontSize),
                    )
                    if (series.size > 1) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (isVisible) Dot(one.color, 8.dp)
                            val style = MaterialTheme.typography.bodyMedium
                            Text(
                                if (isVisible) stringResource(one.name) else "",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                style = style,
                                autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize),
                            )
                        }
                    }
                }
            }
        }
    }
    val description = remember(title, points, visible, isLastPointPartial, resources) {
        val highest = visible.mapNotNull { index ->
            val counts = points[index].values
            val top = counts.indices.maxByOrNull { counts[it] } ?: return@mapNotNull null
            resources.getString(
                R.string.statistics_chart_highest,
                resources.getString(series[index].name),
                fullCount(counts[top]),
                name(top),
            )
        }
        (listOf(title) + highest).joinToString(". ")
    }
    val isLong = days.day(0).year != days.day(days.size - 1).year
    LineChart(
        lines,
        days,
        { Times.recentDate(if (it == 0) firstDay else days.day(it), withYear = isLong) },
        selected,
        { index -> selectedDay = index?.let(days::day) },
        description,
        value = (listOf(label) + values).joinToString(", "),
        isLastPartial = isLastPointPartial && !isLevel,
        isSmooth = isLevel,
    )
}

/** The last day with a number, which in a week may not be its last. */
private fun lastDay(points: Points, grouping: Grouping, counts: DailyCounts): LocalDate =
    if (grouping == Grouping.WEEKLY) counts.daily(1).day(0) else points.day(points.size - 1)

/** Sent messages by what they were sent to or with, as bars: a pie, as in the web app, is harder to compare. */
@Composable
private fun Shares(breakdown: Breakdown, period: Period) {
    var isYours by rememberSaveable { mutableStateOf(false) }
    CardChoice(listOf(false to stringResource(R.string.statistics_everyone), true to stringResource(R.string.statistics_me)), isYours) {
        isYours = it
    }
    val parts = if (isYours) breakdown.you else breakdown.everyone
    val counts = remember(parts, period) { parts.map { it.last(period.days) } }
    val total = counts.sum()
    val highest = counts.maxOrNull() ?: 0
    val color = with(ZulixTheme.colors) { if (isYours) chartYou else chartEveryone }
    Text(
        pluralStringResource(R.plurals.statistics_total, total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), fullCount(total)),
        style = MaterialTheme.typography.titleLarge,
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        parts.forEachIndexed { index, part ->
            val count = counts[index]
            if (count == 0L) return@forEachIndexed
            Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        part.name ?: stringResource(R.string.statistics_other),
                        Modifier.weight(1f).alignByBaseline(),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(fullCount(count), Modifier.alignByBaseline(), style = MaterialTheme.typography.bodyMedium)
                    // As wide as "100%", so that the numbers before it end in one line.
                    val width = with(LocalDensity.current) { 38.sp.toDp() }
                    Quiet(share(count, total), Modifier.alignByBaseline().widthIn(min = width), TextAlign.End)
                }
                Bar(if (highest == 0L) 0f else count.toFloat() / highest, color)
            }
        }
    }
}

/** Rounded only where it ends, or at both ends if it's hardly longer than that. */
@Composable
private fun Bar(part: Float, color: Color) {
    val isLeftToRight = LocalLayoutDirection.current == LayoutDirection.Ltr
    Box(
        Modifier.fillMaxWidth().height(8.dp).drawBehind {
            if (part == 0f) return@drawBehind
            val width = (size.width * part).coerceAtLeast(2.dp.toPx())
            val left = if (isLeftToRight) 0f else size.width - width
            val radius = 4.dp.toPx().coerceAtMost(width)
            drawRoundRect(color, Offset(left, 0f), Size(width, size.height), CornerRadius(radius))
            // Square where it begins.
            val start = if (isLeftToRight) left else left + width - radius
            if (width > radius * 2) drawRect(color, Offset(start, 0f), Size(radius, size.height))
        },
    )
}

@Composable
private fun Quiet(text: String, modifier: Modifier = Modifier, align: TextAlign? = null) =
    Text(text, modifier, MaterialTheme.colorScheme.onSurfaceVariant, textAlign = align, style = MaterialTheme.typography.bodyMedium)

private fun fullDate(date: LocalDate) = Times.recentDate(date, withYear = true)

private fun fullCount(count: Long): String = NumberFormat.getIntegerInstance().format(count)

/** Three of them have to fit beside each other. */
private fun shortIfLong(count: Long) = if (count < 1_000_000) fullCount(count) else shortCount(count, digits = 3)

private fun share(count: Long, total: Long): String {
    val percent = NumberFormat.getPercentInstance()
    val share = if (total == 0L) 0.0 else count.toDouble() / total
    return when {
        share > 0 && share < 0.01 -> "<" + percent.format(0.01)
        share > 0.99 && share < 1 -> ">" + percent.format(0.99)
        else -> percent.format(share)
    }
}

private val CardPadding = 16.dp
