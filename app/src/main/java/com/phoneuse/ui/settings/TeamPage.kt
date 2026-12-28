package com.phoneuse.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import com.phoneuse.voice.JarvisBubble
import com.phoneuse.app.AuthMode
import com.phoneuse.app.ModelProviders
import com.phoneuse.app.SettingsStore
import com.phoneuse.i18n.tr
import com.phoneuse.keys.KeyProviders
import com.phoneuse.team.RoleConfig
import com.phoneuse.team.RunTrace
import com.phoneuse.team.TeamConfig
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu
import kotlinx.coroutines.launch

/**
 * Agent team settings: provider/model per role (planner, executor, reviewer), the review toggle,
 * the per-step timeout, and the local run trace. A blank provider means the app's main selection;
 * a provider with no saved key falls back to it at run time (see ModelBackend.roleBackend).
 */
@Composable
internal fun TeamPage(settings: SettingsStore, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val saved by settings.teamConfig.collectAsState(TeamConfig())
    var draft by remember(saved) { mutableStateOf(saved) }
    var savedNote by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun update(v: TeamConfig) {
        draft = v
        savedNote = false
    }

    SettingsPage(tr("Agent team", "에이전트 팀"), onBack, modifier) {
        Section(tr("Agent team", "에이전트 팀"))
        Group {
            SwitchRow(
                PuIcons.Spark, tr("Use the agent team", "에이전트 팀 사용"),
                tr("A planner plans, the executor acts, a reviewer checks. Memory is always local.", "계획·실행·검토 역할로 나눠 일해요. 기억은 항상 폰 안에만 있어요."),
                draft.enabled, first = true, anchor = "team.enabled",
            ) { update(draft.copy(enabled = it)) }
            SwitchRow(
                PuIcons.Check, tr("Review device tasks", "기기 작업 검토"),
                tr("A quick rule check first; the reviewer model only runs when the rules cannot decide.", "규칙 검사를 먼저 하고, 판단이 어려울 때만 검토 모델을 써요."),
                draft.reviewDeviceTasks, anchor = "team.review",
            ) { update(draft.copy(reviewDeviceTasks = it)) }
        }

        Section(tr("Jarvis voice", "자비스 음성"))
        Group {
            SwitchRow(
                PuIcons.Spark, tr("Jarvis voice assistant", "자비스 음성 비서"),
                tr("Tap the orb, speak Arabic, hear the reply. Off by default.", "구를 눌러 아랍어로 말하면 음성으로 답해요. 기본은 꺼짐이에요."),
                draft.jarvisVoice, first = true, anchor = "team.jarvis",
            ) { update(draft.copy(jarvisVoice = it, jarvisWake = draft.jarvisWake && it)) }
            SwitchRow(
                PuIcons.Check, tr("Wake word (يا جارفيس)", "호출어 (يا جارفيس)"),
                tr("Listens for the wake phrase only while the chat screen is open. Never always-on in the background.", "채팅 화면이 열려 있을 때만 호출어를 들어요. 백그라운드에서는 듣지 않아요."),
                draft.jarvisWake, anchor = "team.jarvis.wake",
            ) { update(draft.copy(jarvisWake = it && draft.jarvisVoice)) }
            val context = LocalContext.current
            SwitchRow(
                PuIcons.Spark, tr("Floating bubble", "فقاعة عائمة"),
                tr("A draggable Jarvis bubble over other apps. Needs the draw-over-apps permission.", "فقاعة جارفيس عائمة فوق التطبيقات، تحتاج إذن الرسم فوق التطبيقات."),
                draft.jarvisBubble, anchor = "team.jarvis.bubble",
            ) { on ->
                update(draft.copy(jarvisBubble = on && draft.jarvisVoice))
                if (on && !JarvisBubble.canDraw(context)) {
                    runCatching { context.startActivity(JarvisBubble.grantIntent(context)) }
                }
            }
        }

        RoleSection(tr("Planner", "계획자"), draft.planner, anchor = "team.planner") { update(draft.copy(planner = it)) }
        RoleSection(tr("Executor", "실행자"), draft.executor, anchor = "team.executor") { update(draft.copy(executor = it)) }
        RoleSection(tr("Reviewer", "검토자"), draft.reviewer, anchor = "team.reviewer") { update(draft.copy(reviewer = it)) }
        Note(tr("Blank model means the provider's default. A provider with no saved key falls back to the app's selection.", "모델을 비우면 제공자 기본값을 써요. 키가 없는 제공자는 앱 선택으로 돌아가요."))

        Section(tr("Step timeout", "단계 제한 시간"))
        Group {
            var picking by remember { mutableStateOf(false) }
            NavRow(
                PuIcons.Clock, tr("Step timeout", "단계 제한 시간"),
                "${draft.stepTimeoutSeconds} " + tr("seconds", "초"),
                onClick = { picking = true }, first = true, anchor = "team.timeout",
                sub = tr("One retry, then an explicit failure instead of hanging.", "한 번 다시 시도하고, 그래도 안 되면 멈춰서 알려줘요."),
            )
            if (picking) {
                ChoiceDialog(
                    tr("Step timeout", "단계 제한 시간"),
                    listOf(45, 60, 90, 120, 180, 300).map { it to "$it " + tr("seconds", "초") },
                    draft.stepTimeoutSeconds,
                    onDismiss = { picking = false },
                ) { update(draft.copy(stepTimeoutSeconds = it)) }
            }
        }

        Column(Modifier.padding(top = 18.dp)) {
            ChipButton(tr("Save team settings", "팀 설정 저장"), onClick = {
                scope.launch {
                    settings.setTeamConfig(draft)
                    savedNote = true
                }
            }, kind = ChipKind.PRIMARY)
            if (savedNote) Note(tr("Saved", "저장했어요"))
        }

        Section(tr("Run trace", "실행 기록"))
        Note(tr("Local log of planner, executor and reviewer steps. Never leaves the phone.", "계획·실행·검토 단계의 폰 안 기록이에요. 밖으로 나가지 않아요."))
        var trace by remember { mutableStateOf(RunTrace.tail()) }
        Group {
            if (trace.isEmpty()) {
                Note(tr("No runs traced yet.", "아직 기록이 없어요."))
            } else {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    for (entry in trace.asReversed()) {
                        Text(entry.display(), fontSize = 12.sp, lineHeight = 17.sp, color = pu.textSub)
                    }
                }
            }
        }
        Column(Modifier.padding(top = 12.dp)) {
            ChipButton(tr("Clear trace", "기록 지우기"), onClick = {
                RunTrace.clear()
                trace = emptyList()
            })
        }
    }
}

@Composable
private fun RoleSection(title: String, role: RoleConfig, anchor: String, onChange: (RoleConfig) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val spec = KeyProviders.byName(role.provider)
    val providerLabel = AuthMode.entries.firstOrNull { it.name == role.provider }?.let { ModelProviders.label(it) }
        ?: spec?.name
        ?: tr("Same as the app", "앱과 같게")
    Section(title)
    Group {
        NavRow(
            PuIcons.Cube, tr("Provider", "제공자"), providerLabel,
            onClick = { picking = true }, first = true, anchor = anchor,
        )
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            FieldLabel(tr("Model (optional)", "모델 (선택)"))
            FieldBox(
                role.model, { onChange(role.copy(model = it)) },
                placeholder = tr("Same as the app", "앱과 같게"),
                label = tr("Model (optional)", "모델 (선택)"),
            )
        }
    }
    if (picking) {
        ChoiceDialog(
            tr("Provider", "제공자"),
            listOf("" to tr("Same as the app", "앱과 같게")) +
                AuthMode.entries.map { it.name to ModelProviders.label(it) } +
                KeyProviders.ALL.filter { it.authMode == null }.map {
                    it.id to it.name + if (it.freeTier) " · " + tr("Free tier", "무료 등급") else ""
                },
            role.provider,
            onDismiss = { picking = false },
        ) { onChange(role.copy(provider = it)) }
    }
}
