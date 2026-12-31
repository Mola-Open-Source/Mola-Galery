package id.mola.galery.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.mola.galery.data.ScheduledReminder
import id.mola.galery.data.ScheduledReminderAction
import id.mola.galery.data.ScheduledReminderDraft
import id.mola.galery.data.displayMolaName
import id.mola.galery.model.MediaItem
import id.mola.galery.ui.glass.LiquidSwitch
import id.mola.galery.ui.glass.MolaGlass
import id.mola.galery.ui.glass.liquidGlass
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
    val standardOffsets = listOf(
        7L * 24L * 60L to "7 days before",
        3L * 24L * 60L to "3 days before",
        24L * 60L to "1 day before",
        0L to "On the day"
    )
    var selectedOffsets by remember(item.uriString, existing?.id) {
        mutableStateOf(
            existing?.offsetsMinutes
                ?.filter { offset -> standardOffsets.any { it.first == offset } }
                ?.toSet()
                ?: setOf(24L * 60L, 0L)
        )
    }
    val existingCustom = remember(existing?.id) {
        existing?.offsetsMinutes?.firstOrNull { offset ->
            standardOffsets.none { it.first == offset }
        }
    }
    var customEnabled by remember(item.uriString, existing?.id) {
        mutableStateOf(existingCustom != null)
    }
    var customAmount by remember(item.uriString, existing?.id) {
        mutableIntStateOf(
            when {
                existingCustom == null -> 2
                existingCustom % (24L * 60L) == 0L ->
                    (existingCustom / (24L * 60L)).toInt()
                existingCustom % 60L == 0L -> (existingCustom / 60L).toInt()
                else -> existingCustom.toInt()
            }.coerceIn(1, 999)
        )
    }
    var customUnit by remember(item.uriString, existing?.id) {
        mutableIntStateOf(
            when {
                existingCustom == null -> 2
                existingCustom % (24L * 60L) == 0L -> 2
                existingCustom % 60L == 0L -> 1
                else -> 0
            }
        )
    }
    var repeatYearly by remember(item.uriString, existing?.id) {
        mutableStateOf(existing?.repeatYearly ?: false)
    }
    var action by remember(item.uriString, existing?.id) {
        mutableStateOf(existing?.action ?: ScheduledReminderAction.NOTIFICATION)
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
                                onMinus = { minute = (minute + 55) % 60 },
                                onPlus = { minute = (minute + 5) % 60 }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    ScheduledEditorLabel("Remind me")
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ScheduledChoiceChip(
                                label = "7 days",
                                selected = 7L * 24L * 60L in selectedOffsets,
                                modifier = Modifier.weight(1f)
                            ) {
                                val offset = 7L * 24L * 60L
                                selectedOffsets = if (offset in selectedOffsets) {
                                    selectedOffsets - offset
                                } else {
                                    selectedOffsets + offset
                                }
                            }
                            ScheduledChoiceChip(
                                label = "3 days",
                                selected = 3L * 24L * 60L in selectedOffsets,
                                modifier = Modifier.weight(1f)
                            ) {
                                val offset = 3L * 24L * 60L
                                selectedOffsets = if (offset in selectedOffsets) {
                                    selectedOffsets - offset
                                } else {
                                    selectedOffsets + offset
                                }
                            }
                            ScheduledChoiceChip(
                                label = "1 day",
                                selected = 24L * 60L in selectedOffsets,
                                modifier = Modifier.weight(1f)
                            ) {
                                val offset = 24L * 60L
                                selectedOffsets = if (offset in selectedOffsets) {
                                    selectedOffsets - offset
                                } else {
                                    selectedOffsets + offset
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ScheduledChoiceChip(
                                label = "On the day",
                                selected = 0L in selectedOffsets,
                                modifier = Modifier.weight(1f)
                            ) {
                                selectedOffsets = if (0L in selectedOffsets) {
                                    selectedOffsets - 0L
                                } else {
                                    selectedOffsets + 0L
                                }
                            }
                            ScheduledChoiceChip(
                                label = "Custom",
                                selected = customEnabled,
                                modifier = Modifier.weight(1f)
                            ) {
                                customEnabled = !customEnabled
                            }
                        }
                        if (customEnabled) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                ScheduledStepper(
                                    label = "Amount",
                                    value = customAmount.toString(),
                                    modifier = Modifier.weight(1.02f),
                                    onMinus = {
                                        customAmount = (customAmount - 1).coerceAtLeast(1)
                                    },
                                    onPlus = {
                                        customAmount = (customAmount + 1).coerceAtMost(999)
                                    }
                                )
                                Column(modifier = Modifier.weight(1.98f)) {
                                    Text(
                                        text = "Unit",
                                        color = AppTheme.secondary,
                                        fontSize = 11.sp,
                                        lineHeight = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth().padding(bottom = 5.dp)
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 44.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(AppTheme.card2.copy(alpha = 0.72f))
                                            .border(
                                                MolaGlass.borderWidth,
                                                AppTheme.overlay.copy(alpha = 0.16f),
                                                RoundedCornerShape(14.dp)
                                            )
                                            .padding(2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        listOf("Minutes", "Hours", "Days")
                                            .forEachIndexed { index, label ->
                                                ScheduledSegment(
                                                    label = label,
                                                    selected = customUnit == index,
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    customUnit = index
                                                }
                                            }
                                    }
                                }
                            }
                        }
                    }
                    if (selectedOffsets.any {
                            selectedCalendar().timeInMillis - it * 60_000L <=
                                System.currentTimeMillis()
                        }
                    ) {
                        Text(
                            text = "Past reminder times will be skipped.",
                            color = AppTheme.secondary,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            modifier = Modifier.padding(top = 7.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    ScheduledEditorLabel("Reminder action")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(50))
                            .background(AppTheme.card2.copy(alpha = 0.72f))
                            .border(
                                MolaGlass.borderWidth,
                                AppTheme.overlay.copy(alpha = 0.16f),
                                RoundedCornerShape(50)
                            )
                            .padding(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ScheduledSegment(
                            label = "Notification only",
                            selected = action == ScheduledReminderAction.NOTIFICATION,
                            modifier = Modifier.weight(1f)
                        ) {
                            action = ScheduledReminderAction.NOTIFICATION
                        }
                        ScheduledSegment(
                            label = "Notification + ring",
                            selected = action == ScheduledReminderAction.RING,
                            modifier = Modifier.weight(1f)
                        ) {
                            action = ScheduledReminderAction.RING
                        }
                    }
                    Text(
                        text = if (action == ScheduledReminderAction.RING) {
                            "Rings up to 2 minutes. Do Not Disturb still applies."
                        } else {
                            "Normal notification with message and thumbnail."
                        },
                        color = AppTheme.secondary,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(top = 7.dp)
                    )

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
                    modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 16.dp)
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
                                    .width(92.dp)
                                    .heightIn(min = 52.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(Color(0xFFFF6B61).copy(alpha = 0.16f))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) { onDelete() }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Delete",
                                    color = Color(0xFFFF6B61),
                                    fontSize = 14.5.sp,
                                    lineHeight = 18.sp,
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
                                val customOffset = if (customEnabled) {
                                    customAmount.toLong() * when (customUnit) {
                                        0 -> 1L
                                        1 -> 60L
                                        else -> 24L * 60L
                                    }
                                } else {
                                    null
                                }
                                val offsets = (selectedOffsets + listOfNotNull(customOffset))
                                    .distinct()
                                    .sortedDescending()
                                error = when {
                                    eventMillis <= now + 30_000L ->
                                        "Choose a date and time in the future."
                                    offsets.isEmpty() ->
                                        "Choose at least one reminder time."
                                    offsets.any { it > 365L * 24L * 60L } ->
                                        "Custom reminder can be at most 365 days before."
                                    offsets.none { eventMillis - it * 60_000L > now } ->
                                        "Every chosen reminder is already in the past. Choose On the day or a shorter custom reminder."
                                    else -> null
                                }
                                if (error == null) {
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
    BackHandler(enabled = backEnabled) { onBack() }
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
                            lineHeight = 19.sp
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = 28.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(schedules, key = { it.id }) { schedule ->
                        val item = itemsByUri[schedule.uriString] ?: schedule.mediaItem()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(AppTheme.card)
                                .border(
                                    MolaGlass.borderWidth,
                                    AppTheme.overlay.copy(alpha = 0.14f),
                                    RoundedCornerShape(20.dp)
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { onOpen(schedule) }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(68.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(AppTheme.card2)
                            ) {
                                ThumbImage(
                                    item = item,
                                    sizePx = 256,
                                    contentDescription = schedule.message,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                if (schedule.action == ScheduledReminderAction.RING) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(5.dp)
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.55f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        SpeakerIcon(Color.White, false, Modifier.size(12.dp))
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = schedule.message,
                                    color = AppTheme.text,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = scheduledDateLabel(schedule.eventMillis),
                                    color = AppTheme.secondary,
                                    fontSize = 13.sp,
                                    maxLines = 1
                                )
                                Text(
                                    text = scheduledRemainingLabel(schedule) +
                                        if (schedule.repeatYearly) " · Yearly" else "",
                                    color = AppTheme.secondary,
                                    fontSize = 12.5.sp,
                                    maxLines = 1
                                )
                                Text(
                                    text = if (schedule.action == ScheduledReminderAction.RING) {
                                        "Notification + ring"
                                    } else {
                                        "Notification only"
                                    },
                                    color = AppTheme.secondary,
                                    fontSize = 12.5.sp,
                                    maxLines = 1
                                )
                            }
                            Column(
                                horizontalAlignment = Alignment.End,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ScheduledSmallButton("Edit") { onEdit(schedule) }
                                ScheduledSmallButton("Done") { onDone(schedule) }
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFFFF6B61).copy(alpha = 0.14f))
                                        .clickable(
                                            interactionSource = remember {
                                                MutableInteractionSource()
                                            },
                                            indication = null
                                        ) { onDelete(schedule) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    TrashIcon(Color(0xFFFF6B61), Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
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
private fun ScheduledEditorLabel(text: String) {
    Text(
        text = text,
        color = AppTheme.secondary,
        fontSize = 12.5.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(bottom = 6.dp)
    )
}

@Composable
private fun ScheduledStepper(
    label: String,
    value: String,
    modifier: Modifier,
    onMinus: () -> Unit,
    onPlus: () -> Unit
) {
    val largeFont = LocalDensity.current.fontScale > 1.15f
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            color = AppTheme.secondary,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth().padding(bottom = 5.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(AppTheme.card2.copy(alpha = 0.72f))
                .border(
                    MolaGlass.borderWidth,
                    AppTheme.overlay.copy(alpha = 0.16f),
                    RoundedCornerShape(14.dp)
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ScheduledStepButton("−", largeFont, onMinus)
            Text(
                text = value,
                color = AppTheme.text,
                fontSize = if (largeFont) 13.sp else 14.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.weight(1f).padding(horizontal = 1.dp)
            )
            ScheduledStepButton("+", largeFont, onPlus)
        }
    }
}

@Composable
private fun ScheduledStepButton(label: String, compact: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .width(if (compact) 24.dp else 28.dp)
            .heightIn(min = 44.dp)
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
private fun ScheduledChoiceChip(
    label: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .heightIn(min = 38.dp)
            .alpha(if (selected) 1f else 0.88f)
            .clip(RoundedCornerShape(50))
            .background(
                if (selected) Color(0xFF409CFF)
                else AppTheme.card2.copy(alpha = 0.72f)
            )
            .border(
                MolaGlass.borderWidth,
                if (selected) Color(0xFF409CFF)
                else AppTheme.overlay.copy(alpha = 0.18f),
                RoundedCornerShape(50)
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else AppTheme.text,
            fontSize = 13.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 2
        )
    }
}

@Composable
private fun ScheduledSegment(
    label: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(50))
            .background(if (selected) Color(0xFF409CFF) else Color.Transparent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() }
            .padding(horizontal = 6.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else AppTheme.text,
            fontSize = 12.5.sp,
            lineHeight = 15.sp,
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
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(50))
            .background(
                if (primary) Color(0xFF409CFF)
                else AppTheme.card2.copy(alpha = 0.72f)
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (primary) Color.White else AppTheme.text,
            fontSize = 15.sp,
            lineHeight = 18.sp,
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
