package id.mola.galery.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.mola.galery.data.MolaCodeSession
import id.mola.galery.data.ScheduledReminder
import id.mola.galery.data.ScheduledReminderAction
import id.mola.galery.data.ScheduledReminderDefaults
import id.mola.galery.data.ScheduledReminderDraft
import id.mola.galery.data.ScheduledReminders
import id.mola.galery.data.displayMolaName
import id.mola.galery.model.MediaItem
import id.mola.galery.ui.glass.LocalGlassBackdrop
import id.mola.galery.ui.glass.LiquidSwitch
import id.mola.galery.ui.glass.glassSource
import id.mola.galery.ui.glass.MolaGlass
import id.mola.galery.ui.glass.liquidGlass
import id.mola.galery.ui.glass.rememberGlassBackdrop
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val scheduledMonthNames = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December"
)

@Composable
fun ScheduledReminderEditor(
    item: MediaItem,
    existing: ScheduledReminder?,
    protectedReason: String?,
    onDismiss: () -> Unit,
    onSave: (ScheduledReminderDraft) -> Unit,
    onDelete: () -> Unit
) {
    val initialCalendar = remember(item.uriString, existing?.id, existing?.eventMillis) {
        Calendar.getInstance().apply {
            if (existing != null) {
                timeInMillis = existing.eventMillis
            } else {
                add(Calendar.DAY_OF_YEAR, 1)
                set(Calendar.HOUR_OF_DAY, 9)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
        }
    }
    var message by remember(item.uriString, existing?.id) {
        mutableStateOf(existing?.message ?: displayMolaName(item.name))
    }
    var year by remember(item.uriString, existing?.id) {
        mutableIntStateOf(initialCalendar.get(Calendar.YEAR))
    }
    var month by remember(item.uriString, existing?.id) {
        mutableIntStateOf(initialCalendar.get(Calendar.MONTH))
    }
    var day by remember(item.uriString, existing?.id) {
        mutableIntStateOf(initialCalendar.get(Calendar.DAY_OF_MONTH))
    }
    var hour by remember(item.uriString, existing?.id) {
        mutableIntStateOf(initialCalendar.get(Calendar.HOUR_OF_DAY))
    }
    var minute by remember(item.uriString, existing?.id) {
        mutableIntStateOf(initialCalendar.get(Calendar.MINUTE))
    }
    var repeatYearly by remember(item.uriString, existing?.id) {
        mutableStateOf(existing?.repeatYearly ?: false)
    }
    var error by remember(item.uriString, existing?.id) {
        mutableStateOf<String?>(null)
    }

    fun selectedCalendar(): Calendar {
        val calendar = Calendar.getInstance()
        calendar.clear()
        calendar.set(Calendar.YEAR, year)
        calendar.set(Calendar.MONTH, month)
        val maxDay = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
        calendar.set(Calendar.DAY_OF_MONTH, day.coerceIn(1, maxDay))
        calendar.set(Calendar.HOUR_OF_DAY, hour)
        calendar.set(Calendar.MINUTE, minute)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        return calendar
    }

    fun moveDay(delta: Int) {
        val calendar = selectedCalendar()
        calendar.add(Calendar.DAY_OF_YEAR, delta)
        year = calendar.get(Calendar.YEAR)
        month = calendar.get(Calendar.MONTH)
        day = calendar.get(Calendar.DAY_OF_MONTH)
    }

    fun moveMonth(delta: Int) {
        val calendar = selectedCalendar()
        calendar.add(Calendar.MONTH, delta)
        year = calendar.get(Calendar.YEAR)
        month = calendar.get(Calendar.MONTH)
        day = calendar.get(Calendar.DAY_OF_MONTH)
    }

    val context = LocalContext.current
    BackHandler { onDismiss() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.48f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onDismiss() }
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 12.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        BoxWithConstraints(contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier
                    .widthIn(max = 540.dp)
                    .fillMaxWidth()
                    .heightIn(max = maxHeight * 0.92f)
                    .liquidGlass(
                        RoundedCornerShape(28.dp),
                        useLens = false,
                        tintAlpha = 0.58f,
                        blurDp = 18f
                    )
                    .border(
                        MolaGlass.borderWidth,
                        AppTheme.overlay.copy(alpha = 0.22f),
                        RoundedCornerShape(28.dp)
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
            ) {
                Row(
                    modifier = Modifier.padding(start = 18.dp, end = 14.dp, top = 16.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(AppTheme.card2)
                    ) {
                        ThumbImage(
                            item = item,
                            sizePx = 192,
                            contentDescription = displayMolaName(item.name),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (existing == null) "Schedule Reminder" else "Edit Schedule",
                            color = AppTheme.text,
                            fontSize = 19.sp,
                            lineHeight = 23.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2
                        )
                        Text(
                            text = displayMolaName(item.name),
                            color = AppTheme.secondary,
                            fontSize = 12.5.sp,
                            lineHeight = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(AppTheme.card2.copy(alpha = 0.72f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onDismiss() },
                        contentAlignment = Alignment.Center
                    ) {
                        CloseIcon(AppTheme.text, Modifier.size(15.dp))
                    }
                }

                if (protectedReason != null) {
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 18.dp)
                    ) {
                        Text(
                            text = protectedReason,
                            color = AppTheme.text,
                            fontSize = 14.5.sp,
                            lineHeight = 20.sp
                        )
                    }
                    Box(modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 16.dp)) {
                        ScheduledEditorButton("Close", true) { onDismiss() }
                    }
                    return@Column
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp)
                ) {
                    ScheduledEditorLabel("Message")
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(AppTheme.card2.copy(alpha = 0.72f))
                            .border(
                                MolaGlass.borderWidth,
                                AppTheme.overlay.copy(alpha = 0.18f),
                                RoundedCornerShape(15.dp)
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (message.isEmpty()) {
                            Text(
                                text = "What should Mola remind you about?",
                                color = AppTheme.secondary,
                                fontSize = 14.5.sp,
                                lineHeight = 18.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = message,
                            onValueChange = { message = it.take(160) },
                            singleLine = true,
                            maxLines = 1,
                            textStyle = TextStyle(
                                color = AppTheme.text,
                                fontSize = 14.5.sp,
                                lineHeight = 18.sp
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(AppTheme.card2.copy(alpha = 0.48f))
                            .border(
                                MolaGlass.borderWidth,
                                AppTheme.overlay.copy(alpha = 0.14f),
                                RoundedCornerShape(18.dp)
                            )
                            .padding(12.dp)
                    ) {
                        ScheduledEditorLabel("Date")
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ScheduledStepper(
                                label = "Day",
                                value = day.toString(),
                                modifier = Modifier.weight(0.78f),
                                onMinus = { moveDay(-1) },
                                onPlus = { moveDay(1) }
                            )
                            ScheduledStepper(
                                label = "Month",
                                value = scheduledMonthNames[month].take(3),
                                modifier = Modifier.weight(1.18f),
                                onMinus = { moveMonth(-1) },
                                onPlus = { moveMonth(1) }
                            )
                            ScheduledStepper(
                                label = "Year",
                                value = year.toString(),
                                modifier = Modifier.weight(1.04f),
                                onMinus = { year = (year - 1).coerceAtLeast(1970) },
                                onPlus = { year = (year + 1).coerceAtMost(2200) }
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        ScheduledEditorLabel("Time")
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ScheduledStepper(
                                label = "Hour",
                                value = hour.toString().padStart(2, '0'),
                                modifier = Modifier.weight(1f),
                                onMinus = { hour = (hour + 23) % 24 },
                                onPlus = { hour = (hour + 1) % 24 }
                            )
                            ScheduledStepper(
                                label = "Minute",
                                value = minute.toString().padStart(2, '0'),
                                modifier = Modifier.weight(1f),
                                onMinus = { minute = (minute + 59) % 60 },
                                onPlus = { minute = (minute + 1) % 60 }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(AppTheme.card2.copy(alpha = 0.48f))
                            .border(
                                MolaGlass.borderWidth,
                                AppTheme.overlay.copy(alpha = 0.14f),
                                RoundedCornerShape(16.dp)
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Repeat yearly",
                                color = AppTheme.text,
                                fontSize = 14.5.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Same date next year after Done.",
                                color = AppTheme.secondary,
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        LiquidSwitch(
                            checked = repeatYearly,
                            onCheckedChange = { repeatYearly = it }
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }

                Column(
                    modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 12.dp)
                ) {
                    val currentError = error
                    if (currentError != null) {
                        Text(
                            text = currentError,
                            color = Color(0xFFFF6B61),
                            fontSize = 12.5.sp,
                            lineHeight = 16.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 9.dp)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (existing != null) {
                            Box(
                                modifier = Modifier
                                    .width(80.dp)
                                    .heightIn(min = 40.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(Color(0xFFFF6B61).copy(alpha = 0.16f))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) { onDelete() }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Delete",
                                    color = Color(0xFFFF6B61),
                                    fontSize = 13.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1
                                )
                            }
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            ScheduledEditorButton(
                                label = if (existing == null) "Save Schedule" else "Save Changes",
                                primary = true
                            ) {
                                val eventMillis = selectedCalendar().timeInMillis
                                val now = System.currentTimeMillis()
                                val defaults = if (existing == null) {
                                    ScheduledReminders.loadDefaults(context)
                                } else {
                                    null
                                }
                                val offsets = ScheduledReminders.fixedOffsetsMinutes()
                                val action = existing?.action
                                    ?: defaults?.action
                                    ?: ScheduledReminderAction.NOTIFICATION
                                error = when {
                                    eventMillis <= now + 30_000L ->
                                        "Choose a date and time in the future."
                                    android.os.Build.VERSION.SDK_INT >= 33 &&
                                        androidx.core.content.ContextCompat.checkSelfPermission(
                                            context,
                                            android.Manifest.permission.POST_NOTIFICATIONS
                                        ) != android.content.pm.PackageManager.PERMISSION_GRANTED ->
                                        "Allow notifications, then save again."
                                    else -> null
                                }
                                if (error == null || error == "Allow notifications, then save again.") {
                                    onSave(
                                        ScheduledReminderDraft(
                                            message = message,
                                            eventMillis = eventMillis,
                                            offsetsMinutes = offsets,
                                            repeatYearly = repeatYearly,
                                            action = action
                                        )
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


@Composable
fun ReminderConfigurationSettings() {
    val context = LocalContext.current
    var defaults by remember { mutableStateOf(ScheduledReminders.loadDefaults(context)) }

    fun update(updated: ScheduledReminderDefaults) {
        defaults = updated
        ScheduledReminders.saveDefaults(context, updated)
    }

    Text(
        text = "Reminder Configuration",
        color = AppTheme.secondary,
        fontSize = 13.sp,
        lineHeight = 16.sp,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 7.dp)
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(AppTheme.card)
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 38.dp)
                .clip(RoundedCornerShape(50))
                .background(AppTheme.card2.copy(alpha = 0.72f))
                .border(
                    MolaGlass.borderWidth,
                    AppTheme.overlay.copy(alpha = 0.16f),
                    RoundedCornerShape(50)
                )
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ScheduledSegment(
                label = "Notification only",
                selected = defaults.action == ScheduledReminderAction.NOTIFICATION,
                modifier = Modifier.weight(1f),
                compact = true
            ) {
                update(defaults.copy(action = ScheduledReminderAction.NOTIFICATION))
            }
            ScheduledSegment(
                label = "Notification + ring",
                selected = defaults.action == ScheduledReminderAction.RING,
                modifier = Modifier.weight(1f),
                compact = true
            ) {
                update(defaults.copy(action = ScheduledReminderAction.RING))
            }
        }
    }
    Text(
        text = "Mola reminds you 7, 3, and 1 day before, and at the set time.",
        color = AppTheme.secondary,
        fontSize = 12.5.sp,
        lineHeight = 16.sp,
        modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 4.dp)
    )
}

@Composable
fun ScheduledReminderList(
    schedules: List<ScheduledReminder>,
    itemsByUri: Map<String, MediaItem>,
    onBack: () -> Unit,
    onOpen: (ScheduledReminder) -> Unit,
    onEdit: (ScheduledReminder) -> Unit,
    onDone: (ScheduledReminder) -> Unit,
    onDelete: (ScheduledReminder) -> Unit,
    backEnabled: Boolean = true
) {
    var menuSchedule by remember { mutableStateOf<ScheduledReminder?>(null) }
    var lastMenuSchedule by remember { mutableStateOf<ScheduledReminder?>(null) }
    var menuAnchor by remember { mutableStateOf<IntRect?>(null) }
    if (menuSchedule != null) lastMenuSchedule = menuSchedule
    BackHandler(enabled = backEnabled) {
        if (menuSchedule != null) menuSchedule = null else onBack()
    }
    val initialAutoLockGeneration = remember {
        MolaCodeSession.autoLockGeneration.value
    }
    LaunchedEffect(Unit) {
        MolaCodeSession.autoLockGeneration.collect { generation ->
            if (generation > initialAutoLockGeneration) menuSchedule = null
        }
    }
    val backdrop = rememberGlassBackdrop()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {}
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .glassSource(backdrop)
        ) {
            Spacer(modifier = Modifier.height(60.dp))
            if (schedules.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CalendarIcon(AppTheme.secondary, Modifier.size(42.dp))
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "No scheduled reminders",
                            color = AppTheme.text,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Press and hold a photo or video, then choose Schedule Reminder.",
                            color = AppTheme.secondary,
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 2.dp,
                        end = 2.dp,
                        top = 2.dp,
                        bottom = 28.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(schedules, key = { it.id }) { schedule ->
                        val item = itemsByUri[schedule.uriString] ?: schedule.mediaItem()
                        var itemPosition by remember(schedule.id) {
                            mutableStateOf(Offset.Zero)
                        }
                        var menuButtonAnchor by remember(schedule.id) {
                            mutableStateOf<IntRect?>(null)
                        }
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .background(AppTheme.card2)
                                .onGloballyPositioned { coordinates ->
                                    itemPosition = coordinates.positionInRoot()
                                }
                                .pointerInput(schedule.id) {
                                    detectTapGestures(
                                        onTap = { onOpen(schedule) },
                                        onLongPress = { offset ->
                                            val x = (itemPosition.x + offset.x).toInt()
                                            val y = (itemPosition.y + offset.y).toInt()
                                            menuAnchor = IntRect(x, y, x + 1, y + 1)
                                            menuSchedule = schedule
                                        }
                                    )
                                }
                        ) {
                            ThumbImage(
                                item = item,
                                sizePx = 384,
                                contentDescription = schedule.message,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(4.dp)
                                    .size(28.dp)
                                    .onGloballyPositioned { coordinates ->
                                        val position = coordinates.positionInRoot()
                                        menuButtonAnchor = IntRect(
                                            position.x.toInt(),
                                            position.y.toInt(),
                                            position.x.toInt() + coordinates.size.width,
                                            position.y.toInt() + coordinates.size.height
                                        )
                                    }
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.45f))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        menuAnchor = menuButtonAnchor
                                        menuSchedule = schedule
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "•••",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .fillMaxWidth()
                                    .background(Color.Black.copy(alpha = 0.45f))
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CalendarIcon(Color.White, Modifier.size(12.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = SimpleDateFormat("d MMM · HH.mm", Locale.US)
                                        .format(Date(schedule.eventMillis)),
                                    color = Color.White,
                                    fontSize = 10.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (schedule.action == ScheduledReminderAction.RING) {
                                    SpeakerIcon(Color.White, false, Modifier.size(12.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .liquidGlass(CircleShape, tintAlpha = 0.14f, pressEffect = true)
                            .border(
                                MolaGlass.borderWidth,
                                AppTheme.overlay.copy(alpha = 0.20f),
                                CircleShape
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onBack() },
                        contentAlignment = Alignment.Center
                    ) {
                        BackIcon(AppTheme.text, Modifier.size(23.dp))
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Scheduled",
                            color = AppTheme.text,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${schedules.size} reminder${if (schedules.size == 1) "" else "s"} in Pinned",
                            color = AppTheme.secondary,
                            fontSize = 13.sp
                        )
                    }
                    CalendarIcon(AppTheme.secondary, Modifier.size(25.dp))
                }
                Spacer(modifier = Modifier.weight(1f))
            }
            StackedGlassPopup(
                visible = menuSchedule != null,
                anchor = menuAnchor,
                widthDp = 176,
                estimatedHeightDp = 150,
                horizontalInsetDp = 0,
                verticalInsetDp = 6,
                onDismiss = { menuSchedule = null },
                placeAtAnchor = true
            ) {
                val selected = lastMenuSchedule
                if (selected != null) {
                    Column(
                        modifier = Modifier
                            .width(176.dp)
                            .liquidGlass(RoundedCornerShape(24.dp), useLens = false)
                            .border(
                                MolaGlass.borderWidth,
                                AppTheme.overlay.copy(alpha = 0.22f),
                                RoundedCornerShape(24.dp)
                            )
                            .padding(8.dp)
                    ) {
                        ScheduledMenuRow("Edit", icon = {
                            PencilIcon(AppTheme.text, Modifier.size(18.dp))
                        }) {
                            menuSchedule = null
                            onEdit(selected)
                        }
                        ContextMenuDivider()
                        ScheduledMenuRow("Done", icon = {
                            CheckIcon(AppTheme.text, Modifier.size(18.dp))
                        }) {
                            menuSchedule = null
                            onDone(selected)
                        }
                        ContextMenuDivider()
                        ScheduledMenuRow("Delete", danger = true, icon = {
                            TrashIcon(Color(0xFFFF6B61), Modifier.size(18.dp))
                        }) {
                            menuSchedule = null
                            onDelete(selected)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScheduledMenuRow(
    label: String,
    danger: Boolean = false,
    icon: @Composable () -> Unit,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = if (danger) Color(0xFFFF6B61) else AppTheme.text,
            fontSize = 15.sp,
            modifier = Modifier.weight(1f)
        )
        icon()
    }
}

fun scheduledDateLabel(millis: Long): String =
    SimpleDateFormat("EEE, d MMM yyyy · HH.mm", Locale.US).format(Date(millis))

fun scheduledRemainingLabel(schedule: ScheduledReminder): String {
    val now = System.currentTimeMillis()
    val trigger = schedule.nextTriggerMillis(now) ?: schedule.eventMillis
    val remaining = trigger - now
    if (remaining <= 0L) return "Reminder due"
    val minutes = remaining / 60_000L
    return when {
        minutes < 60L -> "Next reminder in ${minutes.coerceAtLeast(1L)} min"
        minutes < 24L * 60L -> {
            val hours = minutes / 60L
            "Next reminder in $hours hour${if (hours == 1L) "" else "s"}"
        }
        else -> {
            val days = minutes / (24L * 60L)
            "Next reminder in $days day${if (days == 1L) "" else "s"}"
        }
    }
}

@Composable
private fun ScheduledEditorLabel(text: String, compact: Boolean = false) {
    Text(
        text = text,
        color = AppTheme.secondary,
        fontSize = if (compact) 12.sp else 12.5.sp,
        lineHeight = if (compact) 15.sp else 16.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(bottom = if (compact) 5.dp else 6.dp)
    )
}

@Composable
private fun ScheduledStepper(
    label: String,
    value: String,
    modifier: Modifier,
    compact: Boolean = false,
    onMinus: () -> Unit,
    onPlus: () -> Unit
) {
    val largeFont = LocalDensity.current.fontScale > 1.15f
    val controlHeight = if (compact) 38.dp else 44.dp
    val cornerRadius = if (compact) 50.dp else 14.dp
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (label.isNotEmpty()) Text(
            text = label,
            color = AppTheme.secondary,
            fontSize = if (compact) 10.5.sp else 11.sp,
            lineHeight = if (compact) 13.sp else 14.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth().padding(bottom = if (compact) 4.dp else 5.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = controlHeight)
                .clip(RoundedCornerShape(cornerRadius))
                .background(AppTheme.card2.copy(alpha = 0.72f))
                .border(
                    MolaGlass.borderWidth,
                    AppTheme.overlay.copy(alpha = 0.16f),
                    RoundedCornerShape(cornerRadius)
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ScheduledStepButton("−", largeFont || compact, controlHeight, onMinus)
            Text(
                text = value,
                color = AppTheme.text,
                fontSize = if (largeFont || compact) 13.sp else 14.sp,
                lineHeight = if (compact) 16.sp else 17.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.weight(1f).padding(horizontal = 1.dp)
            )
            ScheduledStepButton("+", largeFont || compact, controlHeight, onPlus)
        }
    }
}

@Composable
private fun ScheduledStepButton(
    label: String,
    compact: Boolean,
    controlHeight: Dp = 44.dp,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .width(if (compact) 24.dp else 28.dp)
            .heightIn(min = controlHeight)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = AppTheme.text,
            fontSize = 17.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun ScheduledSegment(
    label: String,
    selected: Boolean,
    modifier: Modifier,
    compact: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .heightIn(min = if (compact) 30.dp else 40.dp)
            .clip(RoundedCornerShape(50))
            .background(if (selected) Color(0xFF409CFF) else Color.Transparent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() }
            .padding(
                horizontal = if (compact) 4.dp else 6.dp,
                vertical = if (compact) 3.dp else 7.dp
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else AppTheme.text,
            fontSize = if (compact) 12.sp else 12.5.sp,
            lineHeight = if (compact) 14.sp else 15.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 2
        )
    }
}

@Composable
private fun ScheduledEditorButton(
    label: String,
    primary: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(50))
            .background(
                if (primary) Color(0xFF409CFF)
                else AppTheme.card2.copy(alpha = 0.72f)
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() }
            .padding(horizontal = 14.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (primary) Color.White else AppTheme.text,
            fontSize = 13.5.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1
        )
    }
}

@Composable
private fun ScheduledSmallButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(AppTheme.card2)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() }
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = AppTheme.text,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
