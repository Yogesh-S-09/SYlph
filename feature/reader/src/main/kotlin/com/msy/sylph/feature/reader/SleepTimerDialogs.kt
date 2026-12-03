package com.msy.sylph.feature.reader

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.msy.sylph.playback.SleepTimer
import java.util.Calendar

/**
 * A length in hours, minutes and seconds: a custom sleep timer, or the night timer's.
 * Starts from [initialSeconds] (30 minutes when it is not a length).
 */
@Composable
internal fun DurationDialog(
    initialSeconds: Int,
    onDismiss: () -> Unit,
    title: String = "Custom sleep timer",
    confirmLabel: String = "Set",
    onConfirm: (seconds: Int) -> Unit,
) {
    val start = initialSeconds.takeIf { it in 1..SleepTimer.MAX_SECONDS } ?: DEFAULT_SECONDS
    var hours by remember { mutableIntStateOf(start / 3600) }
    var minutes by remember { mutableIntStateOf(start % 3600 / 60) }
    var seconds by remember { mutableIntStateOf(start % 60) }
    val total = hours * 3600 + minutes * 60 + seconds
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Short labels: three fields share a phone-width dialog.
                    NumberField(hours, "Hrs", max = 23, Modifier.weight(1f)) { hours = it }
                    NumberField(minutes, "Min", max = 59, Modifier.weight(1f)) { minutes = it }
                    NumberField(seconds, "Sec", max = 59, Modifier.weight(1f), last = true) { seconds = it }
                }
                Text(
                    if (total > 0) "Speech stops after ${SleepTimer.short(total)}" else "Enter a time",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(total) }, enabled = total > 0) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Up to two digits, at most [max]; empty means 0. */
@Composable
private fun NumberField(
    value: Int,
    label: String,
    max: Int,
    modifier: Modifier,
    last: Boolean = false,
    onChange: (Int) -> Unit,
) {
    var text by remember { mutableStateOf(if (value == 0) "" else value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { v ->
            val digits = v.filter(Char::isDigit).take(2)
            val n = digits.toIntOrNull() ?: 0
            if (n <= max) {
                text = digits
                onChange(n)
            }
        },
        label = { Text(label, maxLines = 1) },
        placeholder = { Text("0") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Number,
            imeAction = if (last) ImeAction.Done else ImeAction.Next,
        ),
        modifier = modifier,
    )
}

/** A time of day, as minutes after midnight. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeOfDayDialog(title: String, minutes: Int, onDismiss: () -> Unit, onConfirm: (minutes: Int) -> Unit) {
    val context = LocalContext.current
    val state = rememberTimePickerState(
        initialHour = minutes / 60,
        initialMinute = minutes % 60,
        is24Hour = DateFormat.is24HourFormat(context),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimePicker(state) },
        confirmButton = { TextButton(onClick = { onConfirm(state.hour * 60 + state.minute) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** [minutes] after midnight in the phone's time format ("22:00" or "10:00 PM"). */
internal fun timeOfDay(context: Context, minutes: Int): String {
    val calendar = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, minutes / 60)
        set(Calendar.MINUTE, minutes % 60)
    }
    return DateFormat.getTimeFormat(context).format(calendar.time)
}

private const val DEFAULT_SECONDS = 30 * 60
