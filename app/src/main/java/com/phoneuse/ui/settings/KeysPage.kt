package com.phoneuse.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.app.KeyConnectionTest
import com.phoneuse.app.SettingsStore
import com.phoneuse.i18n.tr
import com.phoneuse.keys.ActiveKey
import com.phoneuse.keys.ApiKeyEntry
import com.phoneuse.keys.KeyProviders
import com.phoneuse.keys.ProviderSpec
import com.phoneuse.keys.VaultJson
import com.phoneuse.keys.VaultState
import com.phoneuse.keys.newEntryId
import com.phoneuse.ui.theme.BodyText
import com.phoneuse.ui.theme.PuDialog
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * "API keys" (v4): several labelled keys per provider, encrypted on the phone, shown masked.
 * Rotation tries the next key on rate-limit/quota/auth failure, then the fallback provider.
 * Export leaves keys out unless Mohammed explicitly asks for them after the warning.
 */
@Composable
internal fun KeysPage(settings: SettingsStore, http: OkHttpClient, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var reload by remember { mutableIntStateOf(0) }
    val vault by produceState<VaultState?>(null, reload) {
        value = runCatching { settings.keyVaultMerged() }.getOrDefault(value)
    }
    val activeNow by ActiveKey.label.collectAsState()
    var editing by remember { mutableStateOf<Pair<ProviderSpec, ApiKeyEntry?>?>(null) }
    var testNotes by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var testing by remember { mutableStateOf<Set<String>>(emptySet()) }
    var note by remember { mutableStateOf<String?>(null) }
    var exportWithKeysAsk by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var pickingFallback by remember { mutableStateOf(false) }

    fun save(next: VaultState) {
        scope.launch {
            settings.saveKeyVault(next)
            reload++
        }
    }

    fun copyToClipboard(text: String, label: String) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    SettingsPage(tr("API keys", "API 키"), onBack, modifier) {
        Note(
            tr(
                "Keys stay encrypted on this phone and are only shown masked. Add several keys per provider: when one hits its limit, the next one takes over automatically.",
                "키는 이 폰에 암호화되어 저장되고 가려져서만 보여요. 제공자마다 키를 여러 개 넣어 두면 한도에 걸릴 때 다음 키로 자동 전환돼요.",
            ),
        )
        if (activeNow != null) {
            Note(tr("Active now:", "지금 사용 중:") + " " + activeNow)
        }
        if (note != null) Note(note!!)

        val state = vault
        if (state == null) {
            Note(tr("Loading…", "불러오는 중…"))
            return@SettingsPage
        }

        Section(tr("Rotation and fallback", "전환과 대체"))
        Group {
            SwitchRow(
                PuIcons.SwapVertical, tr("Rotate keys automatically", "키 자동 전환"),
                tr("On rate limit, quota or a refused key, try the next key, then the fallback provider.", "속도 제한·할당량·키 거부가 오면 다음 키, 그다음 대체 제공자를 써요."),
                state.rotationOn, first = true, anchor = "keys.rotation",
            ) { save(state.copy(rotationOn = it)) }
            val fallbackSpec = KeyProviders.byId(state.fallbackProviderId)
            NavRow(
                PuIcons.Plug, tr("Fallback provider", "대체 제공자"),
                fallbackSpec?.name ?: tr("None", "없음"),
                onClick = { pickingFallback = true }, anchor = "keys.fallback",
                sub = tr("Used when every key of the main provider fails.", "기본 제공자의 키가 모두 실패하면 써요."),
            )
            if (fallbackSpec != null) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    FieldLabel(tr("Fallback model (optional)", "대체 모델 (선택)"))
                    var modelDraft by remember(state.fallbackProviderId, state.fallbackModel) {
                        mutableStateOf(state.fallbackModel)
                    }
                    FieldBox(
                        modelDraft, { modelDraft = it },
                        placeholder = fallbackSpec.defaultModel.ifBlank { tr("Provider default", "제공자 기본값") },
                        label = tr("Fallback model (optional)", "대체 모델 (선택)"),
                    )
                    Row(
                        Modifier.padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (preset in fallbackSpec.modelPresets.take(3)) {
                            ChipButton(preset, onClick = { modelDraft = preset })
                        }
                        ChipButton(tr("Save", "저장"), onClick = {
                            save(state.copy(fallbackModel = modelDraft.trim()))
                        }, kind = ChipKind.PRIMARY)
                    }
                }
            }
        }
        if (pickingFallback) {
            ChoiceDialog(
                tr("Fallback provider", "대체 제공자"),
                listOf("" to tr("None", "없음")) + KeyProviders.ALL.map {
                    it.id to it.name + if (it.freeTier) " · " + tr("Free tier", "무료 등급") else ""
                },
                state.fallbackProviderId,
                onDismiss = { pickingFallback = false },
            ) { save(state.copy(fallbackProviderId = it, fallbackModel = "")) }
        }

        for (spec in KeyProviders.ALL) {
            val entries = state.entriesFor(spec.id)
            Section(spec.name + if (spec.freeTier) " · " + tr("Free tier", "무료 등급") else "")
            Group {
                if (entries.isEmpty()) {
                    Note(
                        tr("No keys yet.", "아직 키가 없어요.") +
                            if (spec.keyPage.isNotEmpty()) " " + tr("Get one at", "키 발급:") + " " + spec.keyPage else "",
                    )
                }
                for (entry in entries) {
                    val isActive = state.activeEntry(spec.id)?.id == entry.id
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                entry.label.ifBlank { spec.name },
                                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = pu.text,
                                modifier = Modifier.weight(1f),
                            )
                            if (isActive) Tag(tr("Active", "사용 중"), pu.success, pu.successSoft)
                            if (entry.cooling(System.currentTimeMillis())) {
                                Tag(tr("Resting", "쉬는 중"), pu.danger, pu.dangerSoft, Modifier.padding(start = 6.dp))
                            }
                        }
                        Text(
                            entry.masked +
                                (if (entry.model.isNotBlank()) " · " + entry.model else "") +
                                (if (entry.baseUrl.isNotBlank()) " · " + entry.baseUrl else ""),
                            fontSize = 12.5.sp, color = pu.textSub,
                        )
                        testNotes[entry.id]?.let { Text(it, fontSize = 12.5.sp, color = pu.textSub) }
                        Row(
                            Modifier.padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ChipButton(
                                if (entry.id in testing) tr("Testing…", "테스트 중…") else tr("Test connection", "연결 테스트"),
                                onClick = {
                                    testing = testing + entry.id
                                    scope.launch {
                                        val result = KeyConnectionTest.test(spec, entry, http)
                                        testNotes = testNotes + (entry.id to result.message)
                                        testing = testing - entry.id
                                    }
                                },
                                enabled = entry.id !in testing,
                            )
                            if (!isActive) {
                                ChipButton(tr("Use first", "먼저 사용"), onClick = {
                                    save(state.setActive(spec.id, entry.id))
                                })
                            }
                            ChipButton(tr("Edit", "수정"), onClick = { editing = spec to entry })
                            ChipButton(tr("Delete", "삭제"), onClick = {
                                save(state.remove(entry.id))
                            }, kind = ChipKind.DANGER)
                        }
                    }
                }
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    ChipButton(tr("Add a key", "키 추가"), onClick = { editing = spec to null }, kind = ChipKind.PRIMARY)
                }
            }
        }

        Section(tr("Export and import", "내보내기와 가져오기"))
        Group {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Note(
                    tr(
                        "Export copies your key settings without the keys themselves. Import reads a file like that back.",
                        "내보내기는 키 자체를 빼고 설정만 복사해요. 가져오기는 그런 파일을 다시 읽어요.",
                    ),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChipButton(tr("Export without keys", "키 없이 내보내기"), onClick = {
                        copyToClipboard(VaultJson.exportJson(state, withKeys = false), "phone-agent-keys")
                        note = tr("Copied without keys. Paste it wherever you keep backups.", "키 없이 복사했어요. 백업하는 곳에 붙여넣으세요.")
                    })
                    ChipButton(tr("Import", "가져오기"), onClick = { importing = true })
                }
                Row(Modifier.padding(top = 8.dp)) {
                    ChipButton(tr("Export with keys…", "키 포함 내보내기…"), onClick = { exportWithKeysAsk = true }, kind = ChipKind.DANGER)
                }
            }
        }
    }

    editing?.let { (spec, existing) ->
        KeyEditorDialog(
            spec = spec,
            existing = existing,
            onDismiss = { editing = null },
            onSave = { entry ->
                val state = vault ?: VaultState()
                scope.launch {
                    settings.saveKeyVault(state.upsert(entry))
                    editing = null
                    reload++
                }
            },
        )
    }

    if (exportWithKeysAsk) {
        PuDialog(
            tr("Export with keys?", "키를 포함해 내보낼까요?"),
            onDismiss = { exportWithKeysAsk = false },
            confirm = tr("Copy with keys", "키 포함 복사"),
            onConfirm = {
                vault?.let { copyToClipboard(VaultJson.exportJson(it, withKeys = true), "phone-agent-keys") }
                note = tr("Copied with keys. Anyone who gets this text can use your keys — keep it private.", "키를 포함해 복사했어요. 이 텍스트를 가진 사람은 누구나 키를 쓸 수 있어요. 비공개로 보관하세요.")
                exportWithKeysAsk = false
            },
            danger = true,
        ) {
            BodyText(
                tr(
                    "This copies your actual API keys as plain text. Anyone who gets the text can spend your quota. Only do this for a backup you control.",
                    "실제 API 키가 평문으로 복사돼요. 텍스트를 가진 사람은 누구나 할당량을 쓸 수 있어요. 직접 관리하는 백업에만 쓰세요.",
                ),
            )
        }
    }

    if (importing) {
        var text by remember { mutableStateOf("") }
        PuDialog(
            tr("Import key settings", "키 설정 가져오기"),
            onDismiss = { importing = false },
            confirm = tr("Import", "가져오기"),
            onConfirm = {
                val state = vault ?: VaultState()
                val merged = VaultJson.importInto(state, text)
                if (merged == null) {
                    note = tr("That text is not a key-settings export.", "그 텍스트는 키 설정 내보내기가 아니에요.")
                } else {
                    save(merged)
                    note = tr("Imported.", "가져왔어요.")
                }
                importing = false
            },
            confirmEnabled = text.isNotBlank(),
        ) {
            FieldBox(
                text, { text = it },
                placeholder = tr("Paste the exported text", "내보낸 텍스트 붙여넣기"),
                label = tr("Import key settings", "키 설정 가져오기"),
                singleLine = false, minHeight = 120.dp,
            )
        }
    }
}

@Composable
private fun KeyEditorDialog(
    spec: ProviderSpec,
    existing: ApiKeyEntry?,
    onDismiss: () -> Unit,
    onSave: (ApiKeyEntry) -> Unit,
) {
    var label by remember { mutableStateOf(existing?.label.orEmpty()) }
    var key by remember { mutableStateOf(existing?.key.orEmpty()) }
    var baseUrl by remember { mutableStateOf(existing?.baseUrl.orEmpty()) }
    var model by remember { mutableStateOf(existing?.model.orEmpty()) }
    PuDialog(
        if (existing == null) tr("Add a key", "키 추가") + " · " + spec.name else tr("Edit key", "키 수정") + " · " + spec.name,
        onDismiss = onDismiss,
        confirm = tr("Save", "저장"),
        onConfirm = {
            onSave(
                ApiKeyEntry(
                    id = existing?.id ?: newEntryId(),
                    providerId = spec.id,
                    label = label.trim().ifBlank { spec.name },
                    key = key.trim(),
                    baseUrl = baseUrl.trim(),
                    model = model.trim(),
                    cooldownUntilMs = existing?.cooldownUntilMs ?: 0L,
                ),
            )
        },
        confirmEnabled = key.isNotBlank() || spec.id == KeyProviders.CUSTOM.id,
    ) {
        FieldLabel(tr("Label", "이름"))
        FieldBox(
            label, { label = it },
            placeholder = tr("e.g. Main key, Backup 1", "예: 기본 키, 백업 1"),
            label = tr("Label", "이름"),
        )
        FieldLabel(tr("API key", "API 키"))
        FieldBox(
            key, { key = it },
            placeholder = spec.keyHint,
            label = tr("API key", "API 키"),
            secret = true,
        )
        if (spec.id == KeyProviders.CUSTOM.id) {
            FieldLabel(tr("Server address (base URL)", "서버 주소 (기본 URL)"))
            FieldBox(
                baseUrl, { baseUrl = it },
                placeholder = "https://…/v1/",
                label = tr("Server address (base URL)", "서버 주소 (기본 URL)"),
            )
        }
        FieldLabel(tr("Model for this key (optional)", "이 키의 모델 (선택)"))
        FieldBox(
            model, { model = it },
            placeholder = spec.defaultModel.ifBlank { tr("Same as the app", "앱과 같게") },
            label = tr("Model for this key (optional)", "이 키의 모델 (선택)"),
        )
        if (spec.modelPresets.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (preset in spec.modelPresets.take(3)) {
                    ChipButton(preset, onClick = { model = preset })
                }
            }
        }
        Note(
            tr(
                "Stored encrypted on this phone only. Never share a key in chat or screenshots.",
                "이 폰에만 암호화되어 저장돼요. 채팅이나 스크린샷으로 키를 공유하지 마세요.",
            ),
        )
    }
}
