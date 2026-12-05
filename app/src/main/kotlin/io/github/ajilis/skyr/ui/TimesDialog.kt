package io.github.ajilis.skyr.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.ajilis.skyr.R
import java.text.DateFormat
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Date

private enum class Pick { DAY, START, END }

/**
 * The day a meeting was held and the hours it began and ended, set by hand: for a file whose date was wrong or
 * missing, or a note written without a recording. Moving the start keeps the length; an end before the start is
 * the next day. [onSave] gets the start and end in milliseconds.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimesDialog(startMs: Long, endMs: Long, onDismiss: () -> Unit, onSave: (start: Long, end: Long) -> Unit) {
    val zone = ZoneId.systemDefault()
    val first = remember { LocalDateTime.ofInstant(Instant.ofEpochMilli(startMs), zone).truncatedTo(ChronoUnit.MINUTES) }
    val firstEnd = remember { LocalDateTime.ofInstant(Instant.ofEpochMilli(maxOf(endMs, startMs)), zone).truncatedTo(ChronoUnit.MINUTES) }
    var day by remember { mutableStateOf(first.toLocalDate()) }
    var start by remember { mutableStateOf(first.toLocalTime()) }
    var end by remember { mutableStateOf(firstEnd.toLocalTime()) }
    var changed by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<Pick?>(null) }

    val begins = day.atTime(start)
    // an end earlier than the start is on the next day
    val ends = day.atTime(end).let { if (it.isBefore(begins)) it.plusDays(1) else it }
    fun ms(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
    fun moveStart(to: LocalTime) {
        val length = Duration.between(begins, ends)
        start = to
        end = day.atTime(to).plus(length).toLocalTime()
        changed = true
    }

    val ok = stringResource(R.string.ok)
    val cancel = stringResource(R.string.cancel)
    when (val pick = picking) {
        null -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.times_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val time = DateFormat.getTimeInstance(DateFormat.SHORT)
                    TimeRow(stringResource(R.string.times_day), DateFormat.getDateInstance(DateFormat.LONG).format(Date(ms(begins)))) { picking = Pick.DAY }
                    TimeRow(stringResource(R.string.pdf_start), time.format(Date(ms(begins)))) { picking = Pick.START }
                    TimeRow(stringResource(R.string.pdf_end), time.format(Date(ms(ends)))) { picking = Pick.END }
                    if (ends.toLocalDate() != begins.toLocalDate()) {
                        Text(stringResource(R.string.times_next_day), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = { TextButton(enabled = changed, onClick = { onSave(ms(begins), ms(ends)) }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = onDismiss) { Text(cancel) } },
        )
        Pick.DAY -> {
            // the date picker counts days in UTC
            val state = rememberDatePickerState(initialSelectedDateMillis = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
            DatePickerDialog(
                onDismissRequest = { picking = null },
                confirmButton = {
                    TextButton(onClick = {
                        state.selectedDateMillis?.let { day = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate(); changed = true }
                        picking = null
                    }) { Text(ok) }
                },
                dismissButton = { TextButton(onClick = { picking = null }) { Text(cancel) } },
            ) { DatePicker(state) }
        }
        Pick.START, Pick.END -> key(pick) {
            val shown = if (pick == Pick.START) start else end
            val is24 = android.text.format.DateFormat.is24HourFormat(LocalContext.current)
            val state = rememberTimePickerState(initialHour = shown.hour, initialMinute = shown.minute, is24Hour = is24)
            AlertDialog(
                onDismissRequest = { picking = null },
                title = { Text(stringResource(if (pick == Pick.START) R.string.pdf_start else R.string.pdf_end)) },
                text = { TimePicker(state) },
                confirmButton = {
                    TextButton(onClick = {
                        val chosen = LocalTime.of(state.hour, state.minute)
                        if (pick == Pick.START) moveStart(chosen) else { end = chosen; changed = true }
                        picking = null
                    }) { Text(ok) }
                },
                dismissButton = { TextButton(onClick = { picking = null }) { Text(cancel) } },
            )
        }
    }
}

@Composable
private fun TimeRow(label: String, value: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        trailingContent = { Text(value, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyLarge) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClickLabel = label, onClick = onClick),
    )
}
