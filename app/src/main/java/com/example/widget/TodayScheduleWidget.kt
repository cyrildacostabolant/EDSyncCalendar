package com.example.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Build
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import com.example.EdAlerteApplication
import com.example.MainActivity
import com.example.R
import com.example.data.SyncResult
import com.example.data.local.AppDatabase
import com.example.data.local.LessonSnapshotEntity
import com.example.data.local.SecurePreferences
import com.example.domain.TimetableDiffEngine
import com.example.notifications.NotificationHelper
import com.example.ui.components.TimeFormatters
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberDarkContainer
import com.example.ui.theme.AmberOnContainer
import com.example.ui.theme.CobaltContainer
import com.example.ui.theme.CobaltDarkContainer
import com.example.ui.theme.CobaltDarkPrimary
import com.example.ui.theme.CobaltOnContainer
import com.example.ui.theme.CobaltPrimary
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CoralContainer
import com.example.ui.theme.CoralDarkContainer
import com.example.ui.theme.CoralOnContainer
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldDarkContainer
import com.example.ui.theme.EmeraldOnContainer
import com.example.ui.theme.EmeraldRadar
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.MidnightBg
import com.example.ui.theme.MidnightInk
import com.example.ui.theme.MidnightInkSecondary
import com.example.ui.theme.MidnightOutline
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.MidnightSurfaceVariant
import com.example.ui.theme.PaperCream
import com.example.ui.theme.PaperOutline
import com.example.ui.theme.PaperSurfaceVariant
import com.example.ui.theme.PaperWhite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private data class TodayWidgetSnapshot(
    val isLoggedIn: Boolean,
    val eleveFirstName: String,
    val eleveClass: String,
    val todayDate: LocalDate,
    val nowTime: String,
    val regularLessons: List<LessonSnapshotEntity>,
    val holidayLabel: String?,
    val monitoringEnabled: Boolean,
    val lastCheckAt: Long
)

class TodayScheduleWidget : GlanceAppWidget() {

    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = loadTodaySnapshot(context)

        provideContent {
            val prefs = currentState<Preferences>()
            val isRefreshing = prefs[KEY_REFRESHING] ?: false

            GlanceTheme {
                TodayScheduleWidgetContent(
                    snapshot = snapshot,
                    isRefreshing = isRefreshing
                )
            }
        }
    }

    override fun onCompositionError(
        context: Context,
        glanceId: GlanceId,
        appWidgetId: Int,
        throwable: Throwable
    ) {
        val fallback = RemoteViews(context.packageName, android.R.layout.simple_list_item_1).apply {
            setTextViewText(
                android.R.id.text1,
                "EdAlerte : touchez pour ouvrir l'emploi du temps du jour"
            )
        }
        AppWidgetManager.getInstance(context).updateAppWidget(appWidgetId, fallback)
    }

    private suspend fun loadTodaySnapshot(context: Context): TodayWidgetSnapshot =
        withContext(Dispatchers.IO) {
            val app = context.applicationContext as? EdAlerteApplication
            val prefs = SecurePreferences(context.applicationContext)
            val session = prefs.getSession()
            val settings = prefs.getMonitoringSettings()
            val today = LocalDate.now()
            val todayIso = today.format(DateTimeFormatter.ISO_LOCAL_DATE)
            val nowTime = LocalTime.now().format(TIME_HH_MM)

            val selectedEleve = session.selectedEleve
            val allTodayLessons = if (session.isLoggedIn && selectedEleve != null) {
                val dao = app?.let { AppDatabase.getInstance(it).timetableDao() }
                    ?: AppDatabase.getInstance(context.applicationContext).timetableDao()
                dao.getLessonsForDate(selectedEleve.id, todayIso)
            } else {
                emptyList()
            }

            val regular = allTodayLessons.filterNot { TimetableDiffEngine.isIgnoredNonCourse(it) }
            val holiday = allTodayLessons.firstOrNull { TimetableDiffEngine.isIgnoredNonCourse(it) }?.subject

            TodayWidgetSnapshot(
                isLoggedIn = session.isLoggedIn,
                eleveFirstName = selectedEleve?.prenom?.ifBlank { selectedEleve.fullName }.orEmpty(),
                eleveClass = selectedEleve?.classeLibelle.orEmpty(),
                todayDate = today,
                nowTime = nowTime,
                regularLessons = regular,
                holidayLabel = holiday,
                monitoringEnabled = settings.enabled,
                lastCheckAt = settings.lastCheckAt
            )
        }

    companion object {
        val KEY_REFRESHING = booleanPreferencesKey("widget_refreshing")
        val KEY_REVISION = longPreferencesKey("widget_revision")
        private val TIME_HH_MM = DateTimeFormatter.ofPattern("HH:mm", Locale.FRENCH)
    }
}

class RefreshTodayWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val widget = TodayScheduleWidget()
        updateAppWidgetState(context, glanceId) { prefs ->
            prefs[TodayScheduleWidget.KEY_REFRESHING] = true
        }
        widget.update(context, glanceId)

        try {
            val app = context.applicationContext as? EdAlerteApplication
            if (app != null) {
                val result = app.container.repository.syncTimetable(isBackground = false)
                if (result is SyncResult.Success && result.changesDetected.isNotEmpty()) {
                    val eleveName = app.container.repository.getSession().selectedEleve?.prenom.orEmpty()
                    NotificationHelper.notifyScheduleChanges(
                        context = context.applicationContext,
                        eleveName = eleveName,
                        changes = result.changesDetected
                    )
                }
            }
        } finally {
            updateAppWidgetState(context, glanceId) { prefs ->
                prefs[TodayScheduleWidget.KEY_REFRESHING] = false
                prefs[TodayScheduleWidget.KEY_REVISION] = System.currentTimeMillis()
            }
            widget.updateAll(context.applicationContext)
        }
    }
}

private object WidgetColors {
    val widgetBg = ColorProvider(day = PaperCream, night = MidnightBg)
    val cardBg = ColorProvider(day = PaperWhite, night = MidnightSurface)
    val pastCardBg = ColorProvider(day = PaperSurfaceVariant, night = MidnightSurfaceVariant)
    val cardBorder = ColorProvider(day = PaperOutline, night = MidnightOutline)
    val inkPrimary = ColorProvider(day = InkPrimary, night = MidnightInk)
    val inkSecondary = ColorProvider(day = InkSecondary, night = MidnightInkSecondary)
    val primary = ColorProvider(day = CobaltPrimary, night = CobaltDarkPrimary)
    val primaryContainer = ColorProvider(day = CobaltContainer, night = CobaltDarkContainer)
    val onPrimaryContainer = ColorProvider(day = CobaltOnContainer, night = Color(0xFFDBEAFE))
    val cancelled = ColorProvider(day = CoralAlert, night = Color(0xFFF87171))
    val cancelledContainer = ColorProvider(day = CoralContainer, night = CoralDarkContainer)
    val onCancelledContainer = ColorProvider(day = CoralOnContainer, night = Color(0xFFFECACA))
    val modified = ColorProvider(day = AmberAccent, night = Color(0xFFFBBF24))
    val modifiedContainer = ColorProvider(day = AmberContainer, night = AmberDarkContainer)
    val onModifiedContainer = ColorProvider(day = AmberOnContainer, night = Color(0xFFFDE68A))
    val ongoing = ColorProvider(day = EmeraldRadar, night = Color(0xFF34D399))
    val ongoingContainer = ColorProvider(day = EmeraldContainer, night = EmeraldDarkContainer)
    val onOngoingContainer = ColorProvider(day = EmeraldOnContainer, night = Color(0xFFA7F3D0))
}

private fun GlanceModifier.widgetOuterCornerRadius(): GlanceModifier {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        cornerRadius(android.R.dimen.system_app_widget_background_radius)
    } else {
        cornerRadius(20.dp)
    }
}

@Composable
private fun TodayScheduleWidgetContent(
    snapshot: TodayWidgetSnapshot,
    isRefreshing: Boolean
) {
    val size = LocalSize.current
    val isCompactWidth = size.width < 200.dp
    val isWide = size.width >= 290.dp
    val isShortHeight = size.height < 130.dp
    val showFooter = size.height >= 175.dp && snapshot.isLoggedIn

    val horizontalPadding = if (isCompactWidth) 10.dp else 14.dp
    val verticalPadding = if (isShortHeight) 8.dp else 12.dp

    val cancelledCount = snapshot.regularLessons.count { it.isCancelled }
    val modifiedCount = snapshot.regularLessons.count { it.isModified && !it.isCancelled }

    val dateFormatter = if (isWide) FULL_DAY_FORMATTER else SHORT_DAY_FORMATTER
    val formattedDate = snapshot.todayDate.format(dateFormatter)
        .replace(".", "")
        .replaceFirstChar { it.titlecase(Locale.FRENCH) }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .widgetOuterCornerRadius()
            .background(WidgetColors.widgetBg)
            .padding(horizontal = horizontalPadding, vertical = verticalPadding)
    ) {
        // Header row
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = GlanceModifier
                    .defaultWeight()
                    .clickable(actionStartActivity<MainActivity>()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = GlanceModifier
                        .size(if (isCompactWidth) 26.dp else 30.dp)
                        .cornerRadius(9.dp)
                        .background(WidgetColors.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        provider = ImageProvider(R.drawable.ic_widget_calendar),
                        contentDescription = "EdAlerte",
                        colorFilter = ColorFilter.tint(WidgetColors.primary),
                        modifier = GlanceModifier.size(if (isCompactWidth) 15.dp else 17.dp)
                    )
                }

                Spacer(modifier = GlanceModifier.width(8.dp))

                Column(modifier = GlanceModifier.defaultWeight()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (isCompactWidth) "Aujourd'hui" else "Aujourd'hui • $formattedDate",
                            style = TextStyle(
                                color = WidgetColors.inkPrimary,
                                fontSize = if (isCompactWidth) 13.sp else 14.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1
                        )
                        if (isWide && snapshot.eleveClass.isNotBlank()) {
                            Spacer(modifier = GlanceModifier.width(6.dp))
                            Box(
                                modifier = GlanceModifier
                                    .cornerRadius(6.dp)
                                    .background(WidgetColors.primaryContainer)
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = snapshot.eleveClass,
                                    style = TextStyle(
                                        color = WidgetColors.onPrimaryContainer,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    if (!isShortHeight) {
                        val subtitle = when {
                            !snapshot.isLoggedIn -> "Compte non connecté"
                            isCompactWidth -> formattedDate
                            snapshot.eleveFirstName.isNotBlank() -> {
                                val countLabel = when (snapshot.regularLessons.size) {
                                    0 -> if (snapshot.holidayLabel != null) snapshot.holidayLabel else "Aucun cours"
                                    1 -> "1 cours"
                                    else -> "${snapshot.regularLessons.size} cours"
                                }
                                "${snapshot.eleveFirstName} • $countLabel"
                            }
                            else -> "${snapshot.regularLessons.size} cours"
                        }
                        Text(
                            text = subtitle,
                            style = TextStyle(
                                color = WidgetColors.inkSecondary,
                                fontSize = 11.sp
                            ),
                            maxLines = 1
                        )
                    }
                }
            }

            if (isWide && (cancelledCount > 0 || modifiedCount > 0)) {
                val badgeBg = if (cancelledCount > 0) WidgetColors.cancelledContainer else WidgetColors.modifiedContainer
                val badgeFg = if (cancelledCount > 0) WidgetColors.onCancelledContainer else WidgetColors.onModifiedContainer
                val badgeText = if (cancelledCount > 0) "$cancelledCount annulé" else "$modifiedCount modif"
                Box(
                    modifier = GlanceModifier
                        .cornerRadius(8.dp)
                        .background(badgeBg)
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = badgeText,
                        style = TextStyle(
                            color = badgeFg,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                }
                Spacer(modifier = GlanceModifier.width(6.dp))
            }

            // Refresh button
            Box(
                modifier = GlanceModifier
                    .size(32.dp)
                    .cornerRadius(16.dp)
                    .background(WidgetColors.cardBg)
                    .clickable(actionRunCallback<RefreshTodayWidgetAction>()),
                contentAlignment = Alignment.Center
            ) {
                if (isRefreshing) {
                    Text(
                        text = "…",
                        style = TextStyle(
                            color = WidgetColors.primary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                } else {
                    Image(
                        provider = ImageProvider(R.drawable.ic_widget_refresh),
                        contentDescription = "Actualiser l'emploi du temps",
                        colorFilter = ColorFilter.tint(WidgetColors.primary),
                        modifier = GlanceModifier.size(18.dp)
                    )
                }
            }
        }

        Spacer(modifier = GlanceModifier.height(if (isShortHeight) 6.dp else 10.dp))

        // Main body
        Box(
            modifier = GlanceModifier
                .fillMaxWidth()
                .defaultWeight()
        ) {
            when {
                !snapshot.isLoggedIn -> {
                    EmptyStateCard(
                        title = "Connexion requise",
                        subtitle = if (isCompactWidth) {
                            "Touchez pour ouvrir EdAlerte"
                        } else {
                            "Touchez pour connecter votre compte EcoleDirecte"
                        },
                        isCompact = isCompactWidth || isShortHeight
                    )
                }
                snapshot.regularLessons.isEmpty() -> {
                    val title = snapshot.holidayLabel ?: "Aucun cours aujourd'hui"
                    val subtitle = if (snapshot.holidayLabel != null) {
                        "Journée sans cours • Touchez pour voir les 14 prochains jours"
                    } else {
                        "Touchez pour consulter les prochains jours"
                    }
                    EmptyStateCard(
                        title = title,
                        subtitle = if (isCompactWidth) "Touchez pour ouvrir" else subtitle,
                        isCompact = isCompactWidth || isShortHeight
                    )
                }
                else -> {
                    LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                        items(
                            items = snapshot.regularLessons,
                            itemId = { it.snapshotKey.hashCode().toLong() }
                        ) { lesson ->
                            Column(modifier = GlanceModifier.fillMaxWidth()) {
                                WidgetLessonRow(
                                    lesson = lesson,
                                    nowTime = snapshot.nowTime,
                                    isCompactWidth = isCompactWidth,
                                    isWide = isWide,
                                    isShortHeight = isShortHeight
                                )
                                Spacer(modifier = GlanceModifier.height(if (isShortHeight) 4.dp else 6.dp))
                            }
                        }
                    }
                }
            }
        }

        if (showFooter) {
            Spacer(modifier = GlanceModifier.height(4.dp))
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .clickable(actionStartActivity<MainActivity>()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val statusDot = if (snapshot.monitoringEnabled) WidgetColors.ongoing else WidgetColors.inkSecondary
                Box(
                    modifier = GlanceModifier
                        .size(7.dp)
                        .cornerRadius(4.dp)
                        .background(statusDot)
                ) {}
                Spacer(modifier = GlanceModifier.width(6.dp))
                Text(
                    text = "Màj ${TimeFormatters.formatRelativeMillis(snapshot.lastCheckAt)}",
                    style = TextStyle(
                        color = WidgetColors.inkSecondary,
                        fontSize = 10.sp
                    ),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun EmptyStateCard(
    title: String,
    subtitle: String,
    isCompact: Boolean
) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(14.dp)
            .background(WidgetColors.cardBg)
            .clickable(actionStartActivity<MainActivity>())
            .padding(if (isCompact) 10.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = title,
            style = TextStyle(
                color = WidgetColors.inkPrimary,
                fontSize = if (isCompact) 12.sp else 14.sp,
                fontWeight = FontWeight.Bold
            ),
            maxLines = 1
        )
        Spacer(modifier = GlanceModifier.height(3.dp))
        Text(
            text = subtitle,
            style = TextStyle(
                color = WidgetColors.inkSecondary,
                fontSize = if (isCompact) 10.sp else 12.sp
            ),
            maxLines = 2
        )
    }
}

@Composable
private fun WidgetLessonRow(
    lesson: LessonSnapshotEntity,
    nowTime: String,
    isCompactWidth: Boolean,
    isWide: Boolean,
    isShortHeight: Boolean
) {
    val isOngoing = !lesson.isCancelled &&
        nowTime >= lesson.startTime &&
        nowTime < lesson.endTime
    val isPast = !lesson.isCancelled && !isOngoing && lesson.endTime <= nowTime

    val rowBg = when {
        lesson.isCancelled -> WidgetColors.cancelledContainer
        lesson.isModified -> WidgetColors.modifiedContainer
        isOngoing -> WidgetColors.ongoingContainer
        isPast -> WidgetColors.pastCardBg
        else -> WidgetColors.cardBg
    }
    val accentColor = when {
        lesson.isCancelled -> WidgetColors.cancelled
        lesson.isModified -> WidgetColors.modified
        isOngoing -> WidgetColors.ongoing
        isPast -> WidgetColors.cardBorder
        else -> WidgetColors.primary
    }

    val badgeLabel = when {
        lesson.isCancelled -> "ANNULÉ"
        lesson.isModified -> "MODIFIÉ"
        isOngoing -> "EN COURS"
        else -> null
    }
    val badgeBg = when {
        lesson.isCancelled -> WidgetColors.cancelled
        lesson.isModified -> WidgetColors.modified
        isOngoing -> WidgetColors.ongoing
        else -> WidgetColors.primary
    }

    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .cornerRadius(12.dp)
            .background(rowBg)
            .clickable(actionStartActivity<MainActivity>())
            .padding(
                horizontal = if (isCompactWidth) 8.dp else 10.dp,
                vertical = if (isShortHeight) 6.dp else 8.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Vertical status accent bar
        Box(
            modifier = GlanceModifier
                .width(4.dp)
                .height(if (isCompactWidth || isShortHeight) 28.dp else 34.dp)
                .cornerRadius(2.dp)
                .background(accentColor)
        ) {}

        Spacer(modifier = GlanceModifier.width(if (isCompactWidth) 7.dp else 9.dp))

        // Time column (tabular monospace)
        Column(
            modifier = GlanceModifier.width(if (isCompactWidth) 42.dp else 48.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = lesson.startTime,
                style = TextStyle(
                    color = if (isPast) WidgetColors.inkSecondary else WidgetColors.inkPrimary,
                    fontSize = if (isCompactWidth) 11.sp else 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                ),
                maxLines = 1
            )
            if (!isCompactWidth && !isShortHeight) {
                Text(
                    text = lesson.endTime,
                    style = TextStyle(
                        color = WidgetColors.inkSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    ),
                    maxLines = 1
                )
            }
        }

        Spacer(modifier = GlanceModifier.width(6.dp))

        // Subject + Room/Teacher details
        Column(modifier = GlanceModifier.defaultWeight()) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = lesson.subject,
                    style = TextStyle(
                        color = if (isPast) WidgetColors.inkSecondary else WidgetColors.inkPrimary,
                        fontSize = if (isCompactWidth) 12.sp else 13.sp,
                        fontWeight = FontWeight.Bold,
                        textDecoration = if (lesson.isCancelled) {
                            TextDecoration.LineThrough
                        } else {
                            TextDecoration.None
                        }
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.defaultWeight()
                )
                if (badgeLabel != null && !isCompactWidth) {
                    Spacer(modifier = GlanceModifier.width(6.dp))
                    Box(
                        modifier = GlanceModifier
                            .cornerRadius(5.dp)
                            .background(badgeBg)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = badgeLabel,
                            style = TextStyle(
                                color = ColorProvider(day = Color.White, night = Color.White),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1
                        )
                    }
                }
            }

            val metaLine = buildString {
                if (isCompactWidth && badgeLabel != null) {
                    append(badgeLabel)
                }
                if (lesson.room.isNotBlank()) {
                    if (isNotEmpty()) append(" • ")
                    append(if (isCompactWidth) lesson.room else "Salle ${lesson.room}")
                }
                if (isWide && lesson.teacher.isNotBlank()) {
                    if (isNotEmpty()) append(" • ")
                    append(lesson.teacher)
                }
            }

            if (metaLine.isNotBlank()) {
                Text(
                    text = metaLine,
                    style = TextStyle(
                        color = when {
                            lesson.isCancelled -> WidgetColors.onCancelledContainer
                            lesson.isModified -> WidgetColors.onModifiedContainer
                            isOngoing -> WidgetColors.onOngoingContainer
                            else -> WidgetColors.inkSecondary
                        },
                        fontSize = if (isCompactWidth) 10.sp else 11.sp
                    ),
                    maxLines = 1
                )
            }
        }
    }
}

private val SHORT_DAY_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE d MMM", Locale.FRENCH)

private val FULL_DAY_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE d MMMM", Locale.FRENCH)
