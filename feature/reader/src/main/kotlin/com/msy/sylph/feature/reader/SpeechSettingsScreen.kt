package com.msy.sylph.feature.reader

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.playback.PronunciationEntry
import com.msy.sylph.playback.SleepTimer
import com.msy.sylph.playback.TimerEvent
import com.msy.sylph.playback.SpeechSettings
import com.msy.sylph.playback.SpeechSettingsStore
import com.msy.sylph.playback.MediaButton
import com.msy.sylph.playback.MediaProgress
import com.msy.sylph.playback.SkipStep
import com.msy.sylph.playback.TimerSound
import com.msy.sylph.playback.TimerSounds
import com.msy.sylph.tts.android.TtsEngines
import com.msy.sylph.tts.android.TtsPreview
import com.msy.sylph.tts.api.TtsVoice
import java.util.Locale

private const val SAMPLE = "This is how your books will sound. Han Li looked up at the distant mountains."

/**
 * Text-to-speech settings: engine, language, voice, rate and pitch (with a test), pause on
 * notification, the sleep-timer warning sound and the pronunciation dictionary. Full-page
 * content without a top bar; also shown in the reader as a bottom sheet.
 */
@Composable
fun SpeechSettingsScreen(store: SpeechSettingsStore, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val s by store.settings.collectAsStateWithLifecycle()
    val engines = remember { TtsEngines.installed(context) }
    val defaultEngine = remember { TtsEngines.defaultPackage(context) }
    val voices by produceState<Result<List<TtsVoice>>?>(null, s.enginePackage) {
        value = null
        value = TtsEngines.voices(context, s.enginePackage)
    }
    val preview = remember(s.enginePackage) { TtsPreview(context, s.enginePackage) }
    DisposableEffect(preview) { onDispose { preview.release() } }

    var picking by remember { mutableStateOf<String?>(null) } // "engine" | "language" | "voice" | "leftButton" | "rightButton"
    var editing by remember { mutableStateOf<Pair<Int, PronunciationEntry>?>(null) }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var customTimer by remember { mutableStateOf(false) }
    /** "start" or "end" of the night while picking it. */
    var nightTime by remember { mutableStateOf<String?>(null) }
    var nightLength by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 12.dp) {
            SpeechTabs.forEachIndexed { i, title ->
                Tab(
                    selected = tab == i,
                    onClick = { tab = i },
                    text = { Text(title) },
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp)) {
            when (tab) {
                0 -> {
                    Section("Voice")
                    val engineLabel = s.enginePackage?.let { p -> engines.firstOrNull { it.packageName == p }?.label ?: p }
                        ?: ("System default" + (engines.firstOrNull { it.packageName == defaultEngine }?.let { " (${it.label})" } ?: ""))
                    Choice("Engine", engineLabel) { picking = "engine" }
                    val voiceList = voices?.getOrNull().orEmpty()
                    Choice("Language", s.language?.let { languageName(it) } ?: "Engine default") { picking = "language" }
                    Choice(
                        "Voice",
                        when {
                            voices == null -> "Loading voices…"
                            voices?.isFailure == true -> voices?.exceptionOrNull()?.message ?: "Voices unavailable"
                            s.voiceId == null -> "Default"
                            else -> voiceList.firstOrNull { it.id == s.voiceId }?.let(::voiceLabel) ?: s.voiceId!!
                        },
                    ) { if (voices?.isSuccess == true) picking = "voice" }

                    Text(
                        "Changing the voice restarts the paragraph being read. Voices that need internet can lag behind the highlight.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                1 -> {
                    Section("Speed and pitch")
                    SliderRow("Rate", s.rate, SpeechSettings.Rates, "%.2fx") { v -> store.update { it.copy(rate = v) } }
                    SliderRow("Pitch", s.pitch, SpeechSettings.Pitches, "%.2f") { v -> store.update { it.copy(pitch = v) } }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                        FilledTonalButton(onClick = { preview.speak(SAMPLE, s.voiceId, s.language, s.rate, s.pitch) }) {
                            Icon(SylphIcons.Play, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Test")
                        }
                        OutlinedButton(onClick = { store.update { it.copy(rate = 1f, pitch = 1f) } }) { Text("Reset") }
                    }

                }
                2 -> {
                    Section("Sleep timer")
                    Text(
                        "Used every time speech starts. The media notification's buttons can change the time left (see Controls).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val choices = listOf(SleepTimer.OFF) + SleepTimer.Presets + SleepTimer.END_OF_CHAPTER
                    choices.forEach { seconds ->
                        RadioRow(SleepTimer.label(seconds), s.sleepTimerSeconds == seconds) {
                            store.update { it.copy(sleepTimerSeconds = seconds) }
                        }
                    }
                    val isCustom = s.sleepTimerSeconds !in choices
                    RadioRow(if (isCustom) "Custom: ${SleepTimer.label(s.sleepTimerSeconds)}" else "Custom…", isCustom) { customTimer = true }

                    Section("Night timer")
                    SwitchRow(
                        "Sleep timer at night",
                        "With no timer chosen, speech between ${timeOfDay(context, s.bedtimeStart)} and " +
                            "${timeOfDay(context, s.bedtimeEnd)} stops after ${SleepTimer.short(s.bedtimeSeconds)}",
                        s.bedtime,
                    ) { v -> store.update { it.copy(bedtime = v) } }
                    if (s.bedtime) {
                        Choice("From", timeOfDay(context, s.bedtimeStart)) { nightTime = "start" }
                        Choice("Until", timeOfDay(context, s.bedtimeEnd)) { nightTime = "end" }
                        Choice("Stops after", SleepTimer.label(s.bedtimeSeconds)) { nightLength = true }
                    }

                    Section("Start again from the full time on")
                    TimerEvent.entries.forEach { event ->
                        CheckRow(event.label, event.summary, event in s.timerResetOn) { on ->
                            store.update { it.copy(timerResetOn = if (on) it.timerResetOn + event else it.timerResetOn - event) }
                        }
                    }
                    if (TimerEvent.RESUME !in s.timerResetOn) {
                        Text(
                            "A pause keeps the time left; resuming counts down from there.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Section("Warning")
                    SwitchRow("Warning sound", "Play a sound 10 seconds before the timer pauses", s.timerWarning) { v ->
                        store.update { it.copy(timerWarning = v) }
                    }
                    TimerSoundChooser(s, store, enabled = s.timerWarning)
                    SwitchRow("Fade out", "Lower the volume over the last 15 seconds", s.timerFadeOut) { v ->
                        store.update { it.copy(timerFadeOut = v) }
                    }
                }
                3 -> {
                    Section("Previous and next")
                    Text(
                        "The buttons of the media notification, the lock screen, headsets and cars. The app's own buttons always skip a sentence.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SkipStep.entries.forEach { step ->
                        RadioRow(step.label, step.summary, s.skipStep == step) { store.update { it.copy(skipStep = step) } }
                    }

                    Section("Extra buttons")
                    Text(
                        "Shown beside previous and next. Some phones show them only when the notification is expanded.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Choice("Left", s.leftButton.label) { picking = "leftButton" }
                    Choice("Right", s.rightButton.label) { picking = "rightButton" }

                    Section("Progress bar")
                    MediaProgress.entries.forEach { p ->
                        RadioRow(p.label, p.summary, s.mediaProgress == p) { store.update { it.copy(mediaProgress = p) } }
                    }
                    Text(
                        "Dragging the bar changes the time left on the sleep timer, or goes to that part of the chapter.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                4 -> {
                    Section("Pronunciation")
                    Text(
                        "Words the voice should say differently, e.g. names. Applied before speaking; the text on the page is unchanged.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    s.dictionary.forEachIndexed { i, e ->
                        Row(Modifier.fillMaxWidth().clickable { editing = i to e }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${e.from}  →  ${e.to}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    listOfNotNull(if (e.wholeWord) "whole word" else "anywhere", if (e.ignoreCase) "any case" else "exact case").joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { preview.speak(e.to, s.voiceId, s.language, s.rate, s.pitch) }) {
                                Icon(SylphIcons.Play, contentDescription = "Say ${e.to}")
                            }
                            IconButton(onClick = { store.update { it.copy(dictionary = it.dictionary.filterIndexed { j, _ -> j != i }) } }) {
                                Icon(SylphIcons.Delete, contentDescription = "Delete")
                            }
                        }
                    }
                    TextButton(onClick = { editing = -1 to PronunciationEntry("", "") }) {
                        Icon(SylphIcons.Add, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Add word")
                    }
                }
                else -> {
                    Section("Pause and resume")
                    SwitchRow(
                        "Resume from the start of the paragraph",
                        "After a pause, say the whole paragraph again. Off: continue from the sentence where it paused.",
                        s.resumeFromParagraph,
                    ) { v -> store.update { it.copy(resumeFromParagraph = v) } }
                    Section("Interruptions")
                    SwitchRow(
                        "Pause on notification",
                        "Pause while a notification sound plays, instead of only lowering the volume",
                        s.pauseOnNotification,
                    ) { v -> store.update { it.copy(pauseOnNotification = v) } }
                    Section("Screen off")
                    val unrestricted = rememberUnrestricted()
                    Choice(
                        "Battery optimisation",
                        if (unrestricted) {
                            "Off for Sylph: speech keeps playing with the screen off"
                        } else {
                            "On: your phone may stop speech in the background. Tap to turn it off for Sylph"
                        },
                    ) {
                        if (unrestricted) BackgroundListening.openOptimisationList(context) else BackgroundListening.requestUnrestricted(context)
                    }
                    if (BackgroundListening.hasBackgroundActivitySwitch) {
                        Choice("Allow background activity", "Open App info › Battery usage and turn it on") {
                            BackgroundListening.openAppInfo(context)
                        }
                    }
                }
            }
            Spacer(Modifier.padding(bottom = 24.dp))
        }
    }

    if (customTimer) {
        DurationDialog(initialSeconds = s.sleepTimerSeconds, onDismiss = { customTimer = false }) { seconds ->
            store.update { it.copy(sleepTimerSeconds = seconds) }
            customTimer = false
        }
    }
    if (nightLength) {
        DurationDialog(initialSeconds = s.bedtimeSeconds, title = "Night timer", onDismiss = { nightLength = false }) { seconds ->
            store.update { it.copy(bedtimeSeconds = seconds) }
            nightLength = false
        }
    }
    nightTime?.let { which ->
        TimeOfDayDialog(
            title = if (which == "start") "Night starts at" else "Night ends at",
            minutes = if (which == "start") s.bedtimeStart else s.bedtimeEnd,
            onDismiss = { nightTime = null },
        ) { m ->
            store.update { if (which == "start") it.copy(bedtimeStart = m) else it.copy(bedtimeEnd = m) }
            nightTime = null
        }
    }

    when (picking) {
        "leftButton", "rightButton" -> {
            val left = picking == "leftButton"
            PickerDialog(
                title = if (left) "Left button" else "Right button",
                options = MediaButton.entries.map { it.name to it.label },
                selected = (if (left) s.leftButton else s.rightButton).name,
                onDismiss = { picking = null },
            ) { name ->
                val button = MediaButton.entries.firstOrNull { it.name == name } ?: MediaButton.NONE
                store.update { if (left) it.copy(leftButton = button) else it.copy(rightButton = button) }
                picking = null
            }
        }
        "engine" -> PickerDialog(
            title = "Engine",
            options = listOf<Pair<String?, String>>(null to "System default") + engines.map { it.packageName to it.label },
            selected = s.enginePackage,
            onDismiss = { picking = null },
        ) { pkg ->
            store.update { it.copy(enginePackage = pkg, voiceId = null) }
            picking = null
        }
        "language" -> {
            val languages = voices?.getOrNull().orEmpty().map { it.locale }.distinct().sortedBy { languageName(it) }
            PickerDialog(
                title = "Language",
                options = listOf<Pair<String?, String>>(null to "Engine default") + languages.map { it to languageName(it) },
                selected = s.language,
                onDismiss = { picking = null },
            ) { tag ->
                store.update { it.copy(language = tag, voiceId = null) }
                picking = null
            }
        }
        "voice" -> {
            val list = voices?.getOrNull().orEmpty().filter { s.language == null || it.locale == s.language }
            PickerDialog(
                title = "Voice",
                options = listOf<Pair<String?, String>>(null to "Default") + list.map { it.id to voiceLabel(it) },
                selected = s.voiceId,
                onDismiss = { picking = null },
            ) { id ->
                store.update { st ->
                    val voice = list.firstOrNull { it.id == id }
                    st.copy(voiceId = id, language = voice?.locale ?: st.language)
                }
                id?.let { v -> preview.speak(SAMPLE, v, null, s.rate, s.pitch) }
                picking = null
            }
        }
    }

    editing?.let { (index, entry) ->
        DictionaryDialog(
            entry = entry,
            onDismiss = { editing = null },
            onTest = { e -> preview.speak(e.to.ifBlank { e.from }, s.voiceId, s.language, s.rate, s.pitch) },
        ) { e ->
            store.update { st ->
                st.copy(dictionary = if (index < 0) st.dictionary + e else st.dictionary.mapIndexed { j, old -> if (j == index) e else old })
            }
            editing = null
        }
    }
}

@Composable
private fun TimerSoundChooser(s: SpeechSettings, store: SpeechSettingsStore, enabled: Boolean) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) {
            result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        }
        if (uri != null) store.update { it.copy(timerSound = TimerSound.CUSTOM, timerSoundUri = uri.toString()) }
    }
    TimerSound.entries.forEach { sound ->
        Row(
            Modifier.fillMaxWidth().clickable(enabled = enabled) {
                if (sound == TimerSound.CUSTOM) {
                    picker.launch(
                        Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION or RingtoneManager.TYPE_ALARM)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Sleep timer warning")
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, s.timerSoundUri?.let(Uri::parse)),
                    )
                } else {
                    store.update { it.copy(timerSound = sound) }
                    TimerSounds.play(context, sound, s.timerSoundUri)
                }
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = s.timerSound == sound, onClick = null, enabled = enabled, modifier = Modifier.padding(12.dp))
            val label = if (sound == TimerSound.CUSTOM && s.timerSoundUri != null) {
                TimerSounds.title(context, s.timerSoundUri)?.let { "Custom: $it" } ?: sound.label
            } else {
                sound.label
            }
            Text(label, modifier = Modifier.weight(1f))
            if (s.timerSound == sound && sound != TimerSound.NONE) {
                TextButton(onClick = { TimerSounds.play(context, sound, s.timerSoundUri) }, enabled = enabled) { Text("Play") }
            }
        }
    }
}

@Composable
private fun DictionaryDialog(
    entry: PronunciationEntry,
    onDismiss: () -> Unit,
    onTest: (PronunciationEntry) -> Unit,
    onSave: (PronunciationEntry) -> Unit,
) {
    var from by remember { mutableStateOf(entry.from) }
    var to by remember { mutableStateOf(entry.to) }
    var whole by remember { mutableStateOf(entry.wholeWord) }
    var ignoreCase by remember { mutableStateOf(entry.ignoreCase) }
    val current = PronunciationEntry(from.trim(), to.trim(), whole, ignoreCase)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (entry.from.isEmpty()) "Add word" else "Edit word") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(from, { from = it }, label = { Text("Written as") }, singleLine = true)
                OutlinedTextField(to, { to = it }, label = { Text("Say as") }, singleLine = true)
                Row(Modifier.clickable { whole = !whole }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(whole, { whole = it })
                    Text("Whole word only")
                }
                Row(Modifier.clickable { ignoreCase = !ignoreCase }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(ignoreCase, { ignoreCase = it })
                    Text("Ignore upper / lower case")
                }
                TextButton(onClick = { onTest(current) }, enabled = to.isNotBlank()) { Text("Test") }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(current) }, enabled = current.from.isNotEmpty()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PickerDialog(
    title: String,
    options: List<Pair<String?, String>>,
    selected: String?,
    onDismiss: () -> Unit,
    onPick: (String?) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(options, key = { it.first ?: "\u0000default" }) { (value, label) ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(value) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = value == selected, onClick = null, modifier = Modifier.padding(12.dp))
                        Text(label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private val SpeechTabs = listOf("Voice", "Speed", "Timer", "Controls", "Words", "Behaviour")

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(12.dp))
        Text(label)
    }
}

@Composable
private fun RadioRow(label: String, summary: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun Choice(label: String, value: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CheckRow(label: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SwitchRow(label: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, format: String, onChange: (Float) -> Unit) {
    var local by remember(value) { mutableStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.width(56.dp))
        Slider(
            value = local,
            onValueChange = { local = (it * 20).toInt() / 20f },
            onValueChangeFinished = { onChange(local) },
            valueRange = range,
            modifier = Modifier.weight(1f),
        )
        Text(format.format(local), style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(56.dp).padding(start = 8.dp))
    }
}

private fun languageName(tag: String): String = Locale.forLanguageTag(tag).let { l ->
    l.getDisplayName(l).replaceFirstChar { it.titlecase(l) }.ifBlank { tag } + " ($tag)"
}

private fun voiceLabel(v: TtsVoice): String = buildString {
    append(v.id)
    append(" · ")
    append(
        when (v.quality) {
            TtsVoice.Quality.VERY_HIGH -> "very high quality"
            TtsVoice.Quality.HIGH -> "high quality"
            TtsVoice.Quality.NORMAL -> "normal"
            TtsVoice.Quality.LOW -> "low quality"
        },
    )
    if (v.requiresNetwork) append(" · needs internet")
}
