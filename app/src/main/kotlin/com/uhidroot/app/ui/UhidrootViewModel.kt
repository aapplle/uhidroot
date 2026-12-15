package com.uhidroot.app.ui

import com.uhidroot.app.backend.CpuProbe

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.uhidroot.app.R
import com.uhidroot.app.domain.model.ExecutionFieldValue
import com.uhidroot.app.domain.model.KernelSnapshot
import com.uhidroot.app.domain.model.LogTone
import com.uhidroot.app.domain.model.ProfileEntry
import com.uhidroot.app.domain.model.ToolFields
import com.uhidroot.app.domain.model.ImportResult
import com.uhidroot.app.domain.model.ToolSettings
import com.uhidroot.app.domain.model.ParseImageResult
import com.uhidroot.app.domain.model.ShizukuStatus
import com.uhidroot.app.domain.model.UserProfileFile
import com.uhidroot.app.domain.repository.UhidrootRepository
import com.uhidroot.app.domain.usecase.FormatLogUseCase
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface UhidrootEffect {
    data class PickDocument(val request: DocumentRequest) : UhidrootEffect
    data class Share(val uri: String) : UhidrootEffect
    data class Toast(val resourceId: Int) : UhidrootEffect

    /** Toast with a runtime-built message (e.g. generated profile name). */
    data class ToastText(val text: String) : UhidrootEffect
    data class Clipboard(val text: String) : UhidrootEffect
    data class KeepScreenAwake(val enabled: Boolean) : UhidrootEffect
    data object OpenShizuku : UhidrootEffect
}

enum class DocumentRequest { ImportProfile, BootImage }

/** 界面只保留最近 2,000 行，避免长解析/长时间运行把列表复制成 O(N²)。 */
private const val MAX_LOG_LINES = 2_000

class UhidrootViewModel(
    private val repository: UhidrootRepository,
) : ViewModel() {
    private val effectChannel = Channel<UhidrootEffect>(Channel.BUFFERED)
    private val mutableState = MutableStateFlow(UhidrootUiState())
    private val logLineBuffer = ArrayDeque<UhidrootLogLine>()
    private var initialized = false
    private val running = AtomicBoolean(false)
    private val formatLog = FormatLogUseCase()
    private val refreshGeneration = AtomicLong(0)
    @Volatile private var cachedSettings: ToolSettings? = null
    @Volatile private var cachedPrimeCore: Int? = null
    @Volatile private var cachedCpuMax: Int = ToolFields.CPU_MAX

    val state = mutableState.asStateFlow()
    val effects = effectChannel.receiveAsFlow()

    fun initialize() {
        if (initialized) return
        initialized = true
        repository.setShizukuStatusListener { refreshAccessStatus() }
        viewModelScope.launch { refreshSnapshot() }
    }

    fun refreshAccessStatus() {
        if (initialized) viewModelScope.launch { refreshSnapshot() }
    }

    /* ---- 状态刷新 ---- */

    private data class RefreshData(
        val snapshot: KernelSnapshot,
        val profiles: List<ProfileEntry>,
        val activeName: String,
        val settings: ToolSettings,
        val hasProfile: Boolean,
        val activeMatches: Boolean,
        val builtinAvailable: Boolean,
        val builtinLabel: String,
        val selectedManagerPackage: String?,
        val primeCore: Int,
        val cpuMax: Int,
        val fields: List<ExecutionFieldValue>,
        val cpuOptions: List<Pair<Int, String>>,
    )

    private suspend fun refreshSnapshot() {
        val generation = refreshGeneration.incrementAndGet()
        /* 所有 store/文件/assets/sysfs 读取都在 IO 上完成，Main 只做一次状态提交。
         * 并发刷新时用 generation 丢弃后完成的旧快照，避免界面回退到旧选择/旧设置。 */
        val loaded: RefreshData = withContext(Dispatchers.IO) {
            val snapshot = runCatching { repository.snapshot() }.getOrNull() ?: return@withContext null
            val profiles = runCatching { repository.profiles() }.getOrDefault(emptyList())
            val activeName = runCatching { repository.activeProfileName() }.getOrDefault("")
            val settings = runCatching { repository.settings() }.getOrDefault(ToolSettings())
            val hasProfile = runCatching { repository.activeProfileText().isNotBlank() }.getOrDefault(false)
            val activeMatches = runCatching { repository.activeProfileMatchesKernel() }.getOrDefault(true)
            val builtinAvailable = runCatching { repository.builtinAvailable() }.getOrDefault(true)
            val builtinLabel = runCatching { repository.builtinLabel() }.getOrDefault("")
            val selectedManagerPackage = runCatching { repository.selectedManagerPackage() }.getOrNull()
            val primeCore = runCatching { repository.primeCore() }.getOrDefault(0)
            val onlineCpus = runCatching { CpuProbe.onlineCpus() }.getOrDefault(emptyList())
            val cpuMax = onlineCpus.maxOrNull() ?: ToolFields.CPU_MAX
            val fields = ToolFields.fields(settings, primeCore, cpuMax)
            val cpuOptions = onlineCpus.map { core ->
                core to runCatching { CpuProbe.label(core) }.getOrDefault("cpu" + core)
            }
            RefreshData(
                snapshot = snapshot,
                profiles = profiles,
                activeName = activeName,
                settings = settings,
                hasProfile = hasProfile,
                activeMatches = activeMatches,
                builtinAvailable = builtinAvailable,
                builtinLabel = builtinLabel,
                selectedManagerPackage = selectedManagerPackage,
                primeCore = primeCore,
                cpuMax = cpuMax,
                fields = fields,
                cpuOptions = cpuOptions,
            )
        } ?: return
        if (generation != refreshGeneration.get()) return
        cachedSettings = loaded.settings
        cachedPrimeCore = loaded.primeCore
        cachedCpuMax = loaded.cpuMax
        mutableState.update { state ->
            state.copy(
                deviceName = loaded.snapshot.deviceName,
                kernelRelease = loaded.snapshot.kernelRelease,
                socName = loaded.snapshot.socName,
                safeModeEnabled = loaded.snapshot.safeModeEnabled,
                softRebootEnabled = loaded.snapshot.softRebootEnabled,
                shizukuStatus = loaded.snapshot.shizukuStatus,
                executionRelease = loaded.snapshot.kernelRelease,
                executionHasProfile = loaded.hasProfile,
                builtinMatched = loaded.activeMatches,
                builtinAvailable = loaded.builtinAvailable,
                builtinLabel = loaded.builtinLabel,
                executionFields = loaded.fields,
                cpuCore = if (loaded.settings.cpu >= 0) loaded.settings.cpu else loaded.primeCore,
                cpuOptions = loaded.cpuOptions,
                executionEditing = if (state.executionEditing.isEmpty()) {
                    loaded.fields.associate { it.path to it.value.toString() }
                } else {
                    state.executionEditing
                },
                userProfiles = loaded.profiles.filterNot { it.builtin }.map { entry ->
                    UserProfileFile(
                        name = entry.name,
                        releases = entry.releases,
                        importedAt = entry.importedAt,
                        sizeBytes = entry.sizeBytes,
                        parseError = entry.problems.isNotEmpty(),
                    )
                },
                activeUserProfile = loaded.activeName.takeIf { it.isNotBlank() && it != BUILTIN_LABEL },
                selectedManagerPackage = loaded.selectedManagerPackage,
            )
        }
    }

    /* ---- 参数 ---- */

    fun onExecutionFieldChanged(path: String, value: String) {
        if (!path.startsWith(ToolFields.PREFIX)) return
        /* 只改草稿；参数在点击保存前不写存储。 */
        mutableState.update { it.copy(executionEditing = it.executionEditing + (path to value)) }
    }

    /** 显式保存：先整批校验 4 项，任何空值/越界都拒绝，不悄悄 clamp。 */
    fun onSaveGeneral() {
        val definitions = mutableState.value.executionFields
            .ifEmpty {
                ToolFields.fields(
                    cachedSettings ?: repository.settings(),
                    cachedPrimeCore ?: repository.primeCore(),
                    cachedCpuMax,
                )
            }
        val editing = mutableState.value.executionEditing
        val values = linkedMapOf<String, Long>()
        for (field in definitions) {
            val text = (editing[field.path] ?: field.value.toString()).trim()
            val value = text.toLongOrNull()
            if (value == null ||
                (field.minValue != null && value < field.minValue) ||
                (field.maxValue != null && value > field.maxValue)
            ) {
                send(UhidrootEffect.Toast(R.string.parameters_invalid))
                return
            }
            values[field.path] = value
        }
        val applied = repository.updateSettings(values)
        cachedSettings = applied
        val fields = ToolFields.fields(applied, cachedPrimeCore ?: repository.primeCore(), cachedCpuMax)
        mutableState.update {
            it.copy(
                executionFields = fields,
                executionEditing = fields.associate { field -> field.path to field.value.toString() },
            )
        }
        send(UhidrootEffect.Toast(R.string.parameters_saved))
    }

    /** 只把草稿换成默认值；点击保存前不写存储。 */
    fun onResetGeneral() {
        val fields = ToolFields.fields(ToolSettings(), cachedPrimeCore ?: repository.primeCore(), cachedCpuMax)
        mutableState.update {
            it.copy(
                executionFields = fields,
                executionEditing = fields.associate { field -> field.path to field.value.toString() },
            )
        }
        send(UhidrootEffect.Toast(R.string.defaults_restored))
    }

    /* ---- 开关 ---- */

    fun toggleSoftReboot(enabled: Boolean) {
        repository.setSoftRebootEnabled(enabled)
        mutableState.update { it.copy(softRebootEnabled = enabled) }
    }

    fun toggleSafeMode(enabled: Boolean) {
        repository.setSafeModeEnabled(enabled)
        mutableState.update { it.copy(safeModeEnabled = enabled) }
    }

    fun onOpenCpuPicker() {
        mutableState.update { it.copy(cpuPickerVisible = true) }
    }

    fun onCloseCpuPicker() {
        mutableState.update { it.copy(cpuPickerVisible = false) }
    }

    fun onCpuSelected(core: Int) {
        mutableState.update { it.copy(cpuPickerVisible = false) }
        onExecutionFieldChanged(com.uhidroot.app.domain.model.ToolFields.CPU, core.toString())
        onSaveGeneral()
    }

    fun onStatusClick() {
        when (mutableState.value.shizukuStatus) {
            ShizukuStatus.NOT_RUNNING -> send(UhidrootEffect.OpenShizuku)
            ShizukuStatus.PERMISSION_REQUIRED -> repository.requestShizukuPermission()
            ShizukuStatus.NOT_REQUIRED, ShizukuStatus.READY -> Unit
        }
    }

    /* ---- 管理器选择 ---- */

    fun onOpenManagerPicker() {
        mutableState.update { it.copy(managerPickerVisible = true) }
        viewModelScope.launch {
            val (candidates, selected) = withContext(Dispatchers.IO) {
                val installed = runCatching { repository.installedManagers() }.getOrDefault(emptyList())
                installed to repository.selectedManagerPackage()
            }
            mutableState.update {
                it.copy(
                    managerCandidates = candidates,
                    selectedManagerPackage = selected,
                )
            }
        }
    }

    fun onCloseManagerPicker() {
        mutableState.update { it.copy(managerPickerVisible = false) }
    }

    fun onManagerSelected(pkg: String?) {
        repository.setSelectedManagerPackage(pkg)
        mutableState.update { it.copy(selectedManagerPackage = pkg, managerPickerVisible = false) }
    }

    /* ---- 执行 ---- */

    fun onRun() = runExploit()

    fun onProfileInvalid() {
        send(
            UhidrootEffect.Toast(
                if (!mutableState.value.executionHasProfile) {
                    R.string.run_blocked_no_profile
                } else {
                    R.string.run_blocked_shizuku
                },
            ),
        )
    }

    private fun runExploit() {
        val snapshot = mutableState.value
        if (snapshot.shizukuStatus != ShizukuStatus.READY) {
            onStatusClick()
            return
        }
        if (!beginOperation()) return
        send(UhidrootEffect.KeepScreenAwake(true))
        appendLog("<b> 开始：临时 root → 加载 root 管理器")
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val code = repository.runExploit { line -> appendLog(line) }
                /* 4 = 提权与 su 均可用，但有可达性目标未达成（模块/软重启），不算失败 */
                /* 不带 <s>/<e> 前缀：交给 FormatLogUseCase 的 resultTone 判定，
                 * 成功=Success(绿)、有未达成项=Warning(黄)、失败=Error(红)。 */
                when (code) {
                    0 -> appendLog("result: exploit completed")
                    4 -> appendLog("<w> result: exploit completed with warnings (exit code=4)")
                    else -> appendLog("result: exploit failed (exit code=" + code + ")")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                appendLog("<e> " + (error.message ?: error.javaClass.simpleName))
            } finally {
                endOperation()
                send(UhidrootEffect.KeepScreenAwake(false))
            }
        }
    }

    /* ---- 配置档 ---- */

    fun onOpenLoadConfig() {
        mutableState.update {
            it.copy(screen = AppScreen.LoadConfig, userProfileDetail = null)
        }
        viewModelScope.launch(Dispatchers.IO) { refreshSnapshot() }
    }

    fun onCloseLoadConfig() {
        mutableState.update { it.copy(screen = AppScreen.Parameters, userProfileDetail = null) }
    }

    fun onOpenUserProfileDetail(name: String) {
        mutableState.update { it.copy(userProfileDetail = name) }
    }

    fun onCloseUserProfileDetail() {
        mutableState.update { it.copy(userProfileDetail = null) }
    }

    fun onLoadUserProfile(name: String) = selectProfile(name)

    fun onUnloadUserProfile() = selectProfile(null, R.string.user_profile_unloaded)

    fun onUseBuiltinAuto() = selectProfile(BUILTIN_LABEL, R.string.load_builtin_done)

    private fun selectProfile(name: String?, toast: Int = R.string.user_profile_loaded) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.selectProfile(name ?: BUILTIN_LABEL)
            refreshSnapshot()
            send(UhidrootEffect.Toast(toast))
        }
    }

    fun onImportProfile() = send(UhidrootEffect.PickDocument(DocumentRequest.ImportProfile))

    fun onDocumentResult(request: DocumentRequest, uri: String) {
        when (request) {
            DocumentRequest.BootImage -> parseBootImage(uri)
            DocumentRequest.ImportProfile -> importProfile(uri)
        }
    }

    private fun importProfile(uri: String) {
        if (!beginOperation(showLogSheet = false)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val name = android.net.Uri.parse(uri).lastPathSegment
                    ?.let(android.net.Uri::decode)
                    ?.ifBlank { "imported.json" }
                    ?: "imported.json"
                val text = repository.readDocument(uri)
                when (val result = repository.importProfile(name, text)) {
                    is ImportResult.Ok -> {
                        refreshSnapshot()
                        appendLog("<s> 已导入配置档：" + result.name)
                        showNotice(R.string.import_result_title, R.string.import_success)
                    }

                    is ImportResult.Failed -> {
                        appendLog("<e> 导入失败：" + result.reason)
                        showNotice(R.string.import_result_title, R.string.import_failed)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                appendLog("<e> 导入失败：" + (error.message ?: error.javaClass.simpleName))
                showNotice(R.string.import_result_title, R.string.import_failed)
            } finally {
                endOperation()
            }
        }
    }

    fun onUserProfileExport(name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repository.exportProfile(name) }
                .onSuccess { uri -> send(UhidrootEffect.Share(uri)) }
                .onFailure { send(UhidrootEffect.Toast(R.string.export_failed)) }
        }
    }

    /** 导出当前生效的配置档。 */
    fun onExportProfile() {
        viewModelScope.launch(Dispatchers.IO) {
            val name = repository.activeProfileName()
            runCatching { repository.exportProfile(name) }
                .onSuccess { uri -> send(UhidrootEffect.Share(uri)) }
                .onFailure { send(UhidrootEffect.Toast(R.string.export_failed)) }
        }
    }

    fun onUserProfileRename(name: String) {
        mutableState.update {
            it.copy(
                userProfileRenameTarget = name,
                dialog = DialogState.Input(
                    titleRes = R.string.user_profile_rename,
                    hintRes = R.string.user_profile_rename_hint,
                    value = name,
                    confirmLabelRes = R.string.user_profile_rename_confirm,
                ),
            )
        }
    }

    private fun renameUserProfile(name: String, newName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val renamed = runCatching { repository.renameProfile(name, newName) }.getOrNull()
            refreshSnapshot()
            mutableState.update { current ->
                current.copy(
                    userProfileDetail = if (current.userProfileDetail == name) renamed else current.userProfileDetail,
                )
            }
            send(
                UhidrootEffect.Toast(
                    if (renamed != null) R.string.user_profile_renamed else R.string.user_profile_rename_failed,
                ),
            )
        }
    }

    fun onUserProfileDelete(name: String) {
        mutableState.update { it.copy(userProfileDeleteTarget = name) }
    }

    fun onUserProfileDeleteConfirm() {
        val name = mutableState.value.userProfileDeleteTarget ?: return
        mutableState.update { it.copy(userProfileDeleteTarget = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val ok = runCatching { repository.deleteProfile(name) }.getOrDefault(false)
            refreshSnapshot()
            if (ok) {
                mutableState.update { current ->
                    current.copy(
                        userProfileDetail = current.userProfileDetail?.takeIf { it != name },
                    )
                }
            }
            send(
                UhidrootEffect.Toast(
                    if (ok) R.string.user_profile_deleted else R.string.user_profile_delete_failed,
                ),
            )
        }
    }

    fun onUserProfileDeleteDismiss() {
        mutableState.update { it.copy(userProfileDeleteTarget = null) }
    }

    /* ---- 镜像解析 ---- */

    fun onParseImage() = send(UhidrootEffect.PickDocument(DocumentRequest.BootImage))

    fun onParseOta() {
        mutableState.update {
            it.copy(
                userProfileRenameTarget = null,
                dialog = DialogState.Input(
                    titleRes = R.string.parse_url_title,
                    hintRes = R.string.parse_url_hint,
                    value = "",
                    confirmLabelRes = R.string.parse_start,
                ),
            )
        }
    }

    private fun parseBootImage(uri: String) =
        runParseOperation("解析镜像…") { log -> repository.parseBootImage(uri, log) }

    private fun parseUrl(value: String) {
        val url = value.trim()
        if (url.isEmpty() || !(url.startsWith("http://") || url.startsWith("https://"))) {
            appendLog("error: invalid OTA URL: " + url)
            appendLog("result: parse failed")
            showNotice(R.string.parse_result_title, R.string.parse_failed_url)
            return
        }
        runParseOperation("解析 OTA 链接：" + url) { log -> repository.parseOtaUrl(url, log) }
    }

    /** 本地镜像与 OTA 共用的解析外壳：互斥、日志抽屉、屏幕常亮、统一结果处理。 */
    private fun runParseOperation(
        title: String,
        block: suspend ((String) -> Unit) -> ParseImageResult,
    ) {
        if (!beginOperation()) return
        send(UhidrootEffect.KeepScreenAwake(true))
        appendLog("<b> " + title)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                handleParseResult(block { line -> appendLog(line) })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                appendLog("<e> " + (error.message ?: error.javaClass.simpleName))
                showNotice(R.string.parse_result_title, R.string.parse_failed)
            } finally {
                endOperation()
                send(UhidrootEffect.KeepScreenAwake(false))
            }
        }
    }

    private suspend fun handleParseResult(result: ParseImageResult) {
        if (result.ok) {
            refreshSnapshot()
            /* 未自动启用时不能宣称"已设为当前"：仓库层把 gate 结果放进 autoActivated */
            val head = if (result.autoActivated) "已生成并设为当前配置档：" else "已生成配置档（未自动启用）："
            send(
                UhidrootEffect.ToastText(head + (result.name ?: "") + "\n内核：" + (result.release ?: "")),
            )
        } else {
            result.problems.take(5).forEach { appendLog("<e> " + it) }
            showNotice(R.string.parse_result_title, R.string.parse_failed)
        }
    }

    /* ---- 页面导航 ---- */

    fun onOpenAdvanced() {
        mutableState.update {
            it.copy(screen = AppScreen.Advanced)
        }
    }

    fun onCloseAdvanced() {
        val (fields, editing) = resetDraft()
        mutableState.update {
            it.copy(
                screen = AppScreen.Main,
                executionFields = fields,
                executionEditing = editing,
            )
        }
    }

    fun onOpenParameters() {
        val (fields, editing) = resetDraft()
        mutableState.update {
            it.copy(
                screen = AppScreen.Parameters,
                executionFields = fields,
                executionEditing = editing,
            )
        }
        viewModelScope.launch(Dispatchers.IO) { refreshSnapshot() }
    }

    fun onCloseParameters() {
        val (fields, editing) = resetDraft()
        mutableState.update {
            it.copy(
                screen = AppScreen.Advanced,
                executionFields = fields,
                executionEditing = editing,
            )
        }
    }

    fun onOpenProfileEditor() {
        val (fields, editing) = resetDraft()
        mutableState.update {
            it.copy(
                screen = AppScreen.ProfileEditor,
                executionFields = fields,
                executionEditing = editing,
            )
        }
    }

    fun onCloseProfileEditor() {
        val (fields, editing) = resetDraft()
        mutableState.update {
            it.copy(
                screen = AppScreen.Parameters,
                executionFields = fields,
                executionEditing = editing,
            )
        }
    }

    /** 参数页草稿的唯一来源：已保存设置。 */
    private fun resetDraft(): Pair<List<ExecutionFieldValue>, Map<String, String>> {
        val fields = ToolFields.fields(
            cachedSettings ?: repository.settings(),
            cachedPrimeCore ?: repository.primeCore(),
            cachedCpuMax,
        )
        return fields to fields.associate { field -> field.path to field.value.toString() }
    }

    fun onShowAbout() {
        mutableState.update { it.copy(screen = AppScreen.About) }
    }

    fun onCloseAbout() {
        mutableState.update { it.copy(screen = AppScreen.Advanced) }
    }

    /* ---- 对话框 ---- */

    fun onDialogInputChange(value: String) = mutableState.update { state ->
        val dialog = state.dialog
        if (dialog is DialogState.Input) state.copy(dialog = dialog.copy(value = value)) else state
    }

    fun onDialogConfirm(value: String) {
        val renameTarget = mutableState.value.userProfileRenameTarget
        dismissDialog()
        when {
            renameTarget != null -> renameUserProfile(renameTarget, value)
            else -> parseUrl(value)
        }
    }

    fun onDialogDismiss() = dismissDialog()

    fun onDialogDismissFinished() {
        if (mutableState.value.dialog is DialogState.None) clearDialog()
    }

    private fun showNotice(titleRes: Int, messageRes: Int, docUrl: String? = null) {
        mutableState.update { it.copy(dialog = DialogState.Notice(titleRes, messageRes, docUrl)) }
    }

    private fun dismissDialog() {
        mutableState.update { it.copy(dialog = DialogState.None, userProfileRenameTarget = null) }
    }

    private fun clearDialog() {
        mutableState.update {
            it.copy(dialog = DialogState.None, userProfileRenameTarget = null)
        }
    }

    /* ---- 日志 ---- */

    fun onCloseExecutionSheet() {
        if (running.get() && !mutableState.value.executionSheetDismissible) return
        mutableState.update { it.copy(executionSheetVisible = false) }
    }

    fun copyLogs() {
        val text = mutableState.value.logLines.joinToString(separator = "") { it.text }
        send(UhidrootEffect.Clipboard(text))
        send(UhidrootEffect.Toast(R.string.copied))
    }

    private fun appendLog(line: String) {
        val tagged = if (line.startsWith("result:")) "<k> " + line else line
        val entry = formatLog(tagged)
        val uiLine = UhidrootLogLine(entry.text, entry.tone)
        synchronized(logLineBuffer) {
            if (logLineBuffer.size >= MAX_LOG_LINES) logLineBuffer.removeFirst()
            logLineBuffer.addLast(uiLine)
            val next = logLineBuffer.toList()
            mutableState.update { state -> state.copy(logLines = next) }
        }
    }

    private fun beginOperation(showLogSheet: Boolean = true): Boolean {
        if (!running.compareAndSet(false, true)) return false
        mutableState.update {
            if (showLogSheet) {
                it.copy(running = true, executionSheetVisible = true, executionSheetDismissible = false)
            } else {
                it.copy(running = true)
            }
        }
        return true
    }

    private fun endOperation() {
        running.set(false)
        mutableState.update { it.copy(running = false, executionSheetDismissible = true) }
    }

    private fun send(effect: UhidrootEffect) {
        effectChannel.trySend(effect)
    }

    override fun onCleared() {
        repository.close()
        effectChannel.close()
        super.onCleared()
    }

    private companion object {
        const val BUILTIN_LABEL = "内置（当前内核）"
    }
}
