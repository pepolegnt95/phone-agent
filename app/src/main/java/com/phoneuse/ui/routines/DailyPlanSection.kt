package com.phoneuse.ui.routines

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.i18n.tr
import com.phoneuse.plan.DailyPlanStore
import com.phoneuse.plan.PlanEntry
import com.phoneuse.plan.planForDay
import com.phoneuse.routine.Conditions
import com.phoneuse.routine.Routine
import com.phoneuse.routine.RoutineAction
import com.phoneuse.routine.RoutineSystem
import com.phoneuse.routine.Trigger
import com.phoneuse.ui.theme.PuButton
import com.phoneuse.ui.theme.PuSwitch
import com.phoneuse.ui.theme.floating
import com.phoneuse.ui.theme.pu
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/**
 * "What are we doing today": the user's own entries for today (name, optional time, optional
 * description — nothing preset), plus an add/edit form. An entry marked auto-run is synced to a
 * one-shot time routine, so at its time the agent starts the task; posting/sending/deleting still
 * goes through the confirm card (the routine's sendWithoutConfirm is never set here).
 */
@Composable
fun DailyPlanSection(system: RoutineSystem) {
    val c = pu
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { DailyPlanStore(File(context.filesDir, DailyPlanStore.FILE_NAME)) }
    val all by store.entries.collectAsState()
    val today = remember { LocalDate.now() }
    val entries = planForDay(all, today)

    var editing by remember { mutableStateOf<PlanEntry?>(null) }
    var name by remember { mutableStateOf("") }
    var time by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var autoRun by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }

    fun resetForm() {
        editing = null
        name = ""
        time = ""
        description = ""
        autoRun = false
        formError = null
    }

    fun save() {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) {
            formError = tr("Give the task a name first.", "Give the task a name first.")
            return
        }
        val normalizedTime = if (time.isBlank()) null else PlanEntry.normalizeTime(time)
        if (time.isNotBlank() && normalizedTime == null) {
            formError = tr("Time looks like 17:00 (24h).", "Time looks like 17:00 (24h).")
            return
        }
        if (autoRun && normalizedTime == null) {
            formError = tr("An auto-run task needs a time.", "An auto-run task needs a time.")
            return
        }
        val entry = (editing ?: PlanEntry(date = today.toString())).copy(
            name = cleanName,
            time = normalizedTime,
            description = description.trim(),
            autoRun = autoRun,
        )
        scope.launch {
            val stored = withContext(Dispatchers.IO) { store.save(entry) }
            syncRoutine(system, stored)
            resetForm()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            tr("Today's plan", "Today's plan"),
            Modifier.padding(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 2.dp),
            fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = c.textSub,
        )
        if (entries.isEmpty()) {
            Text(
                tr("Nothing planned yet. Add your first task below.", "Nothing planned yet. Add your first task below."),
                Modifier.padding(horizontal = 8.dp),
                fontSize = 15.sp, lineHeight = 22.sp, color = c.textSub,
            )
        }
        for (entry in entries) {
            Row(
                Modifier.fillMaxWidth().floating(RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
                    .background(c.surface).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    if (entry.done) "☑" else "☐",
                    fontSize = 20.sp, color = c.text,
                    modifier = Modifier.clickable {
                        scope.launch {
                            val stored = withContext(Dispatchers.IO) { store.save(entry.copy(done = !entry.done)) }
                            syncRoutine(system, stored)
                        }
                    },
                )
                Column(Modifier.weight(1f).clickable {
                    editing = entry
                    name = entry.name
                    time = entry.time ?: ""
                    description = entry.description
                    autoRun = entry.autoRun
                    formError = null
                }) {
                    Text(
                        listOfNotNull(entry.time, entry.name).joinToString("  "),
                        fontSize = 16.sp, lineHeight = 22.sp, color = c.text,
                        textDecoration = if (entry.done) TextDecoration.LineThrough else null,
                    )
                    val sub = listOfNotNull(
                        entry.description.takeIf { it.isNotBlank() },
                        if (entry.autoRun) tr("Runs automatically at its time; asks before posting/sending.", "Runs automatically at its time; asks before posting/sending.") else null,
                    ).joinToString("\n")
                    if (sub.isNotEmpty()) {
                        Text(sub, fontSize = 13.sp, lineHeight = 18.sp, color = c.textSub)
                    }
                }
                Text(
                    tr("Delete", "Delete"),
                    fontSize = 14.sp, color = c.textSub,
                    modifier = Modifier.clickable {
                        scope.launch {
                            withContext(Dispatchers.IO) { store.delete(entry.id) }
                            syncRoutine(system, entry.copy(autoRun = false, done = true))
                            if (editing?.id == entry.id) resetForm()
                        }
                    },
                )
            }
        }

        Column(
            Modifier.fillMaxWidth().floating(RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
                .background(c.surface).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = name, onValueChange = { name = it }, singleLine = true,
                label = { Text(tr("Task name", "Task name")) },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = time, onValueChange = { time = it }, singleLine = true,
                    label = { Text(tr("Time (17:00)", "Time (17:00)")) },
                    modifier = Modifier.weight(1f),
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    PuSwitch(autoRun, { autoRun = it }, tr("Auto-run", "Auto-run"))
                    Text(tr("Auto-run", "Auto-run"), fontSize = 12.sp, color = c.textSub)
                }
            }
            OutlinedTextField(
                value = description, onValueChange = { description = it },
                label = { Text(tr("Description (optional)", "Description (optional)")) },
                modifier = Modifier.fillMaxWidth(),
            )
            formError?.let { Text(it, fontSize = 13.sp, color = c.textSub) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PuButton(
                    if (editing == null) tr("Add to today", "Add to today") else tr("Save changes", "Save changes"),
                    onClick = { save() }, height = 44.dp, fontSize = 14,
                )
                if (editing != null) {
                    Text(
                        tr("Cancel", "Cancel"),
                        fontSize = 15.sp, color = c.textSub,
                        modifier = Modifier.clickable { resetForm() }.padding(vertical = 12.dp),
                    )
                }
            }
        }
    }
}

/**
 * Keeps the entry's one-shot time routine in step: created/updated when the entry auto-runs today
 * and is not done, removed otherwise. sendWithoutConfirm is never set, so the confirm card still
 * guards posting/sending/deleting when the task fires.
 */
private suspend fun syncRoutine(system: RoutineSystem, entry: PlanEntry) {
    val marker = entry.routineMarker
    val existing = system.store.all().firstOrNull { it.sentence == marker }
    val localTime = entry.localTime
    val shouldRun = entry.autoRun && !entry.done && localTime != null &&
        entry.date == LocalDate.now().toString()
    system.edit {
        if (!shouldRun) {
            existing?.let { delete(it.id) }
        } else {
            save(
                Routine(
                    id = existing?.id ?: 0,
                    title = entry.name.take(Routine.MAX_TITLE),
                    trigger = Trigger.Time(localTime!!.hour, localTime.minute, setOf(LocalDate.parse(entry.date).dayOfWeek)),
                    conditions = Conditions(cooldownMin = Conditions.ONCE_A_DAY),
                    action = RoutineAction.Ask(entry.promptText().take(Routine.MAX_PROMPT), needsDevice = true),
                    enabled = true,
                    sendWithoutConfirm = false,
                    sentence = marker,
                    conversationId = existing?.conversationId,
                ),
            )
        }
    }
}
