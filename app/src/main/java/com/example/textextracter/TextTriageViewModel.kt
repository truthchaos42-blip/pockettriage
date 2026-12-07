package com.example.textextracter

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.ModelReleaseStage
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.google.mlkit.genai.prompt.generationConfig
import com.google.mlkit.genai.prompt.modelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

enum class ModelReadiness {
    INITIALIZING,
    READY,
    DOWNLOADING,
    ERROR,
}

data class TextTriageUiState(
    val statusText: String = "Initializing Gemini Nano...",
    val modelReadiness: ModelReadiness = ModelReadiness.INITIALIZING,
    val items: List<TriageItem> = emptyList(),
    val streamingPreviewLine: String = "",
    val isScanning: Boolean = false,
    val downloadProgress: Float? = null,
    val selectedWindow: ScanWindow = ScanWindow.LAST_24H,
    val selectedTierFilter: TierFilter = TierFilter.ALL,
    val retentionWindow: RetentionWindow = RetentionWindow.HOURS_48,
    val rolePreset: TriageRolePreset = TriageRolePreset.CLINICAL,
    val lastScanMillis: Long = 0L,
    val monitoredPackages: Set<String> = MonitoredAppsCatalog.defaultPackages,
    val strictComplianceMode: Boolean = true,
    val cachedSourceCounts: Map<String, Int> = emptyMap(),
    val lastSourceBreakdown: String = "",
)

class TextTriageViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(
        TextTriageUiState(
            items = TriageItemStore.loadItems(application),
            selectedWindow = TriagePreferences.getScanWindow(application),
            retentionWindow = TriagePreferences.getRetentionWindow(application),
            rolePreset = TriagePreferences.getRolePreset(application),
            lastScanMillis = TriagePreferences.getLastScanMillis(application),
            monitoredPackages = TriagePreferences.getMonitoredPackages(application),
            strictComplianceMode = TriagePreferences.isStrictComplianceMode(application),
        ),
    )
    val uiState: StateFlow<TextTriageUiState> = _uiState.asStateFlow()

    private val generativeModel = Generation.getClient(
        generationConfig {
            modelConfig = modelConfig {
                releaseStage = ModelReleaseStage.PREVIEW
            }
        },
    )

    private var warmupJob: Job? = null
    private var scanJob: Job? = null
    private var pendingSharedImageUri: Uri? = null
    private var pendingSharedText: String? = null

    init {
        refreshCachedSourceCounts(syncActive = false)
        warmupJob = viewModelScope.launch {
            runCatching {
                when (val status = generativeModel.checkStatus()) {
                    FeatureStatus.AVAILABLE -> {
                        generativeModel.warmup()
                        _uiState.update {
                            it.copy(
                                modelReadiness = ModelReadiness.READY,
                                statusText = "Gemini Nano ready. Scan messages or capture an image.",
                            )
                        }
                    }
                    FeatureStatus.DOWNLOADABLE -> {
                        _uiState.update {
                            it.copy(
                                modelReadiness = ModelReadiness.INITIALIZING,
                                statusText = "Gemini Nano ready to provision on first scan.",
                            )
                        }
                    }
                    FeatureStatus.DOWNLOADING -> {
                        _uiState.update {
                            it.copy(
                                modelReadiness = ModelReadiness.DOWNLOADING,
                                statusText = "Gemini Nano is downloading in AICore...",
                            )
                        }
                    }
                    else -> {
                        _uiState.update {
                            it.copy(
                                modelReadiness = ModelReadiness.ERROR,
                                statusText = "Gemini Nano (AICore) unavailable on this device (status $status). Requires a supported Pixel/Android device with Google AICore enabled.",
                            )
                        }
                    }
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        modelReadiness = ModelReadiness.ERROR,
                        statusText = "Initialization error: ${error.message}",
                    )
                }
            }
        }
    }

    fun refreshCachedSourceCounts(syncActive: Boolean = false) {
        val appContext = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            if (syncActive) {
                MessageNotificationListener.syncActiveNotificationsNow(appContext)
            }
            val retentionMs = _uiState.value.retentionWindow.millis
            val cutoff = System.currentTimeMillis() - retentionMs
            val counts = NotificationMessageStore.getSourceCounts(appContext, cutoff)
            _uiState.update { it.copy(cachedSourceCounts = counts) }
        }
    }

    fun updateStatus(message: String) {
        _uiState.update { it.copy(statusText = message) }
    }

    fun selectScanWindow(window: ScanWindow) {
        TriagePreferences.setScanWindow(getApplication(), window)
        _uiState.update { it.copy(selectedWindow = window) }
    }

    fun selectTierFilter(filter: TierFilter) {
        _uiState.update { it.copy(selectedTierFilter = filter) }
    }

    fun selectRetentionWindow(window: RetentionWindow) {
        val appContext = getApplication<Application>()
        TriagePreferences.setRetentionWindow(appContext, window)
        _uiState.update { it.copy(retentionWindow = window) }
        viewModelScope.launch(Dispatchers.IO) {
            NotificationMessageStore.pruneExpired(appContext)
            val remainingItems = TriageItemStore.loadItems(appContext)
            val counts = NotificationMessageStore.getSourceCounts(appContext)
            _uiState.update {
                it.copy(
                    items = TriageParser.sortTriageItems(remainingItems),
                    cachedSourceCounts = counts,
                )
            }
        }
        updateStatus("Auto-purge retention set to ${window.label}.")
    }

    fun selectRolePreset(preset: TriageRolePreset) {
        TriagePreferences.setRolePreset(getApplication(), preset)
        _uiState.update { it.copy(rolePreset = preset) }
        updateStatus("Triage preset set to ${preset.label}.")
    }

    fun toggleMonitoredPackage(packageName: String) {
        val current = _uiState.value.monitoredPackages
        val updated = if (packageName in current) current - packageName else current + packageName
        TriagePreferences.setMonitoredPackages(getApplication(), updated)
        _uiState.update { it.copy(monitoredPackages = updated) }
        refreshCachedSourceCounts(syncActive = true)
    }

    fun setStrictComplianceMode(enabled: Boolean) {
        TriagePreferences.setStrictComplianceMode(getApplication(), enabled)
        _uiState.update { it.copy(strictComplianceMode = enabled) }
        updateStatus(
            if (enabled) {
                "Strict Compliance Mode ON: Copy, Share & Export disabled."
            } else {
                "Strict Compliance Mode OFF: Copy, Share & Export enabled."
            },
        )
    }

    fun toggleItemDone(itemId: String) {
        val updated = TriageParser.sortTriageItems(
            _uiState.value.items.map { item ->
                if (item.id == itemId) item.copy(isDone = !item.isDone) else item
            },
        )
        _uiState.update { it.copy(items = updated) }
        viewModelScope.launch(Dispatchers.IO) {
            TriageItemStore.saveItems(getApplication(), updated)
        }
    }

    fun deleteItem(itemId: String): TriageItem? {
        val target = _uiState.value.items.firstOrNull { it.id == itemId } ?: return null
        val updated = _uiState.value.items.filterNot { it.id == itemId }
        _uiState.update { it.copy(items = updated) }
        viewModelScope.launch(Dispatchers.IO) {
            TriageItemStore.saveItems(getApplication(), updated)
        }
        return target
    }

    fun restoreItems(restored: List<TriageItem>) {
        if (restored.isEmpty()) return
        val existingIds = _uiState.value.items.map { it.id }.toSet()
        val combined = _uiState.value.items + restored.filterNot { it.id in existingIds }
        val sorted = TriageParser.sortTriageItems(combined)
        _uiState.update { it.copy(items = sorted) }
        viewModelScope.launch(Dispatchers.IO) {
            TriageItemStore.saveItems(getApplication(), sorted)
        }
    }

    fun clearCompletedItems(): List<TriageItem> {
        val completed = _uiState.value.items.filter { it.isDone }
        if (completed.isEmpty()) return emptyList()
        val remaining = _uiState.value.items.filterNot { it.isDone }
        _uiState.update { it.copy(items = remaining) }
        viewModelScope.launch(Dispatchers.IO) {
            TriageItemStore.saveItems(getApplication(), remaining)
        }
        return completed
    }

    fun clearAllLogs() {
        _uiState.update {
            it.copy(
                items = emptyList(),
                streamingPreviewLine = "",
                selectedTierFilter = TierFilter.ALL,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            TriageItemStore.clearAll(getApplication())
            NotificationMessageStore.clearAll(getApplication())
        }
        updateStatus("Encrypted triage log and message cache wiped.")
    }

    fun exportToDocuments() {
        if (_uiState.value.strictComplianceMode) {
            updateStatus("Export blocked while Strict Compliance Mode is active.")
            return
        }
        val items = _uiState.value.items
        if (items.isEmpty()) return
        viewModelScope.launch {
            val fileName = withContext(Dispatchers.IO) {
                MessageReader.saveToDocuments(getApplication(), items)
            }
            updateStatus(
                if (fileName != null) {
                    "Exported to Documents/$fileName"
                } else {
                    "Could not export to Documents."
                },
            )
        }
    }

    fun cancelScan() {
        scanJob?.cancel()
    }

    fun queuePendingShare(imageUri: Uri?, text: String?) {
        if (imageUri != null) {
            pendingSharedImageUri = imageUri
            pendingSharedText = null
        } else if (!text.isNullOrBlank()) {
            pendingSharedText = text
            pendingSharedImageUri = null
        }
    }

    fun consumePendingShare() {
        val imageUri = pendingSharedImageUri
        val text = pendingSharedText
        pendingSharedImageUri = null
        pendingSharedText = null

        if (imageUri != null) {
            triageImage(imageUri)
        } else if (!text.isNullOrBlank()) {
            triageSharedText(text)
        }
    }

    fun triageImage(imageUri: Uri, tempCaptureFile: File? = null) {
        if (_uiState.value.isScanning) return

        scanJob = viewModelScope.launch {
            _uiState.update { it.copy(isScanning = true, streamingPreviewLine = "") }
            var decodedBitmap: Bitmap? = null
            try {
                warmupJob?.join()
                if (!ensureModelAvailable()) return@launch

                updateStatus("Reading image securely on-device...")
                val appContext = getApplication<Application>()
                decodedBitmap = withContext(Dispatchers.IO) {
                    decodeScaledBitmap(appContext, imageUri)
                }

                if (decodedBitmap == null) {
                    updateStatus("Could not decode the selected image.")
                    return@launch
                }

                val preset = _uiState.value.rolePreset
                val request = generateContentRequest(
                    ImagePart(decodedBitmap),
                    TextPart(TriageParser.buildImageTriagePrompt(preset)),
                ) {
                    temperature = 0.2f
                    maxOutputTokens = 1024
                }

                updateStatus("Extracting action items from image with Gemini Nano 4...")
                val accumulated = _uiState.value.items.toMutableList()
                val added = streamIntoChecklist(request, accumulated)

                val finalItems = TriageParser.sortTriageItems(accumulated)
                withContext(Dispatchers.IO) {
                    TriageItemStore.saveItems(appContext, finalItems)
                }
                _uiState.update { it.copy(items = finalItems, streamingPreviewLine = "") }

                updateStatus(
                    if (added > 0) {
                        "Done! Extracted $added item(s) from image to encrypted storage."
                    } else {
                        "Image scanned: no actionable tasks or dates detected."
                    },
                )
            } catch (_: CancellationException) {
                _uiState.update { it.copy(streamingPreviewLine = "") }
                updateStatus("Image scan cancelled.")
            } catch (e: GenAiException) {
                _uiState.update { it.copy(streamingPreviewLine = "") }
                updateStatus(formatGenAiError(e, isImage = true))
            } catch (e: Exception) {
                _uiState.update { it.copy(streamingPreviewLine = "") }
                updateStatus("Image Triage Error: ${e.message}")
            } finally {
                decodedBitmap?.recycle()
                tempCaptureFile?.delete()
                _uiState.update { it.copy(isScanning = false, downloadProgress = null) }
            }
        }
    }

    fun triageSharedText(sharedText: String) {
        if (_uiState.value.isScanning) return
        val cleanText = sharedText.trim()
        if (cleanText.isEmpty()) return

        scanJob = viewModelScope.launch {
            _uiState.update { it.copy(isScanning = true, streamingPreviewLine = "") }
            try {
                warmupJob?.join()
                if (!ensureModelAvailable()) return@launch

                val appContext = getApplication<Application>()
                val clipped = if (cleanText.length > 4000) cleanText.take(4000) else cleanText
                val preset = _uiState.value.rolePreset
                val request = generateContentRequest(
                    TextPart(TriageParser.buildTriagePrompt("(Shared) $clipped", preset)),
                ) {
                    temperature = 0.2f
                    maxOutputTokens = 1024
                }

                updateStatus("Extracting action items from shared text...")
                val accumulated = _uiState.value.items.toMutableList()
                val added = streamIntoChecklist(request, accumulated)

                val finalItems = TriageParser.sortTriageItems(accumulated)
                withContext(Dispatchers.IO) {
                    TriageItemStore.saveItems(appContext, finalItems)
                }
                _uiState.update { it.copy(items = finalItems, streamingPreviewLine = "") }

                updateStatus(
                    if (added > 0) {
                        "Done! Extracted $added item(s) from shared text."
                    } else {
                        "Shared text scanned: no urgent or actionable items found."
                    },
                )
            } catch (_: CancellationException) {
                _uiState.update { it.copy(streamingPreviewLine = "") }
                updateStatus("Scan cancelled.")
            } catch (e: GenAiException) {
                _uiState.update { it.copy(streamingPreviewLine = "") }
                updateStatus(formatGenAiError(e, isImage = false))
            } catch (e: Exception) {
                _uiState.update { it.copy(streamingPreviewLine = "") }
                updateStatus("AICore Error: ${e.message}")
            } finally {
                _uiState.update { it.copy(isScanning = false, downloadProgress = null) }
            }
        }
    }

    fun startScan(includeSmsMms: Boolean, resolveContacts: Boolean) {
        if (_uiState.value.isScanning) return

        scanJob = viewModelScope.launch {
            _uiState.update { it.copy(isScanning = true, streamingPreviewLine = "") }
            try {
                warmupJob?.join()

                val isReady = ensureModelAvailable()
                if (!isReady) return@launch

                val appContext = getApplication<Application>()
                val scanStartedAt = System.currentTimeMillis()
                val cutoffMillis = TriageParser.computeCutoffMillis(
                    now = scanStartedAt,
                    window = _uiState.value.selectedWindow,
                    lastScanMillis = _uiState.value.lastScanMillis,
                )

                updateStatus("Syncing active notifications & reading messages (${_uiState.value.selectedWindow.label})...")
                val readResult = withContext(Dispatchers.IO) {
                    MessageNotificationListener.syncActiveNotificationsNow(appContext)
                    MessageReader.readRecentMessagesSince(
                        context = appContext,
                        cutoffMillis = cutoffMillis,
                        maxMessages = 80,
                        includeSmsMms = includeSmsMms,
                        resolveContacts = resolveContacts,
                    )
                }

                val retentionCutoff = scanStartedAt - _uiState.value.retentionWindow.millis
                val cachedCounts = withContext(Dispatchers.IO) {
                    NotificationMessageStore.getSourceCounts(appContext, retentionCutoff)
                }
                _uiState.update { it.copy(cachedSourceCounts = cachedCounts) }

                val messageLines = readResult.lines
                val breakdown = readResult.sourceCounts.entries
                    .asSequence()
                    .sortedByDescending { it.value }
                    .joinToString(" · ") { "${it.key}: ${it.value}" }

                if (messageLines.isEmpty()) {
                    _uiState.update { it.copy(lastSourceBreakdown = "") }
                    updateStatus(
                        if (!includeSmsMms) {
                            "No new notifications in this window. Grant SMS access or capture a screenshot."
                        } else {
                            "No new messages or email alerts found in this window."
                        },
                    )
                    return@launch
                }

                _uiState.update { it.copy(lastSourceBreakdown = breakdown) }
                updateStatus("Preparing ${messageLines.size} message(s)...")
                val preset = _uiState.value.rolePreset
                val slices = buildTokenSafeSlices(
                    messageLines = messageLines,
                    rolePreset = preset,
                    maxOutputTokens = 1024,
                )

                if (slices.isEmpty()) {
                    updateStatus("Messages exceed the model token limit.")
                    return@launch
                }

                val existingItems = if (_uiState.value.selectedWindow == ScanWindow.SINCE_LAST) {
                    _uiState.value.items
                } else {
                    emptyList()
                }
                val accumulatedItems = existingItems.toMutableList()
                var newExtractedCount = 0
                var safetySkippedCount = 0

                for ((index, slice) in slices.withIndex()) {
                    val batchLabel = if (slices.size > 1) " (batch ${index + 1}/${slices.size})" else ""
                    updateStatus("Triaging ${messageLines.size} message(s)$batchLabel...")
                    val (added, skipped) = triageSliceWithSafetySplit(
                        slice = slice,
                        rolePreset = preset,
                        maxOutputTokens = 1024,
                        accumulatedItems = accumulatedItems,
                    )
                    newExtractedCount += added
                    safetySkippedCount += skipped
                }

                val finalItems = TriageParser.sortTriageItems(accumulatedItems)
                withContext(Dispatchers.IO) {
                    TriageItemStore.saveItems(appContext, finalItems)
                    TriagePreferences.setLastScanMillis(appContext, scanStartedAt)
                }

                _uiState.update {
                    it.copy(
                        items = finalItems,
                        lastScanMillis = scanStartedAt,
                        selectedWindow = ScanWindow.SINCE_LAST,
                        streamingPreviewLine = "",
                    )
                }
                TriagePreferences.setScanWindow(appContext, ScanWindow.SINCE_LAST)

                val skippedNote = if (safetySkippedCount > 0) {
                    " ($safetySkippedCount skipped by safety filter)"
                } else {
                    ""
                }
                updateStatus(
                    when {
                        newExtractedCount > 0 ->
                            "Extracted $newExtractedCount item(s) from ${messageLines.size} messages$skippedNote."
                        safetySkippedCount == messageLines.size ->
                            "AICore safety filter (Error 4) blocked this batch."
                        else ->
                            "Scanned ${messageLines.size} message(s): no urgent or actionable items$skippedNote."
                    },
                )
            } catch (_: CancellationException) {
                _uiState.update { it.copy(streamingPreviewLine = "") }
                updateStatus("Scan cancelled.")
            } catch (e: GenAiException) {
                _uiState.update { it.copy(streamingPreviewLine = "") }
                updateStatus(formatGenAiError(e, isImage = false))
            } catch (e: Exception) {
                _uiState.update { it.copy(streamingPreviewLine = "") }
                updateStatus("AICore Error: ${e.message}")
            } finally {
                _uiState.update { it.copy(isScanning = false, downloadProgress = null) }
            }
        }
    }

    private suspend fun triageSliceWithSafetySplit(
        slice: List<String>,
        rolePreset: TriageRolePreset,
        maxOutputTokens: Int,
        accumulatedItems: MutableList<TriageItem>,
    ): Pair<Int, Int> {
        val request = generateContentRequest(
            TextPart(TriageParser.buildTriagePrompt(slice.joinToString("\n"), rolePreset)),
        ) {
            temperature = 0.2f
            this.maxOutputTokens = maxOutputTokens
        }

        return try {
            val added = streamIntoChecklist(request, accumulatedItems)
            added to 0
        } catch (e: GenAiException) {
            val isSafetyOrSizeError = e.errorCode == GenAiException.ErrorCode.REQUEST_PROCESSING_ERROR ||
                e.errorCode == GenAiException.ErrorCode.REQUEST_TOO_LARGE
            if (!isSafetyOrSizeError) throw e

            if (slice.size <= 1) {
                0 to 1
            } else {
                updateStatus("AICore safety filter triggered — isolating flagged message...")
                val mid = slice.size / 2
                val (leftAdded, leftSkipped) = triageSliceWithSafetySplit(
                    slice = slice.subList(0, mid),
                    rolePreset = rolePreset,
                    maxOutputTokens = maxOutputTokens,
                    accumulatedItems = accumulatedItems,
                )
                val (rightAdded, rightSkipped) = triageSliceWithSafetySplit(
                    slice = slice.subList(mid, slice.size),
                    rolePreset = rolePreset,
                    maxOutputTokens = maxOutputTokens,
                    accumulatedItems = accumulatedItems,
                )
                (leftAdded + rightAdded) to (leftSkipped + rightSkipped)
            }
        }
    }

    private fun formatGenAiError(e: GenAiException, isImage: Boolean): String {
        return when (e.errorCode) {
            GenAiException.ErrorCode.REQUEST_PROCESSING_ERROR -> {
                if (isImage) {
                    "Blocked by AICore safety filter (Error 4). Some photos or screenshots trigger on-device safety checks."
                } else {
                    "Blocked by AICore safety filter (Error 4). Try narrowing the time window."
                }
            }
            GenAiException.ErrorCode.BUSY -> "AICore is busy. Wait a moment and try again."
            GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> "Keep PocketTriage open in the foreground while scanning."
            GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> "AICore daily app quota reached. Try again later."
            else -> "AICore Error (${e.errorCode}): ${e.message}"
        }
    }

    private suspend fun streamIntoChecklist(
        request: GenerateContentRequest,
        accumulatedItems: MutableList<TriageItem>,
    ): Int {
        var addedCount = 0
        val lineBuffer = StringBuilder()

        generativeModel.generateContentStream(request).collect { chunk ->
            val text = chunk.candidates.firstOrNull()?.text ?: ""
            lineBuffer.append(text)

            while (true) {
                val newlineIdx = lineBuffer.indexOf('\n')
                if (newlineIdx < 0) break
                val completedLine = lineBuffer.substring(0, newlineIdx)
                lineBuffer.delete(0, newlineIdx + 1)

                val parsed = TriageParser.parseTriageLine(completedLine)
                if (parsed != null && !TriageParser.isDuplicateItem(accumulatedItems, parsed)) {
                    accumulatedItems.add(parsed)
                    addedCount++
                    _uiState.update {
                        it.copy(items = TriageParser.sortTriageItems(accumulatedItems))
                    }
                }
            }

            _uiState.update {
                it.copy(streamingPreviewLine = lineBuffer.toString().trim())
            }
        }

        val tailItem = TriageParser.parseTriageLine(lineBuffer.toString())
        if (tailItem != null && !TriageParser.isDuplicateItem(accumulatedItems, tailItem)) {
            accumulatedItems.add(tailItem)
            addedCount++
        }
        _uiState.update {
            it.copy(
                items = TriageParser.sortTriageItems(accumulatedItems),
                streamingPreviewLine = "",
            )
        }
        return addedCount
    }

    private fun decodeScaledBitmap(context: Application, uri: Uri): Bitmap? {
        val maxDimension = 1600
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val longest = max(info.size.width, info.size.height)
                    if (longest > maxDimension) {
                        val scale = maxDimension.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            (info.size.width * scale).toInt().coerceAtLeast(1),
                            (info.size.height * scale).toInt().coerceAtLeast(1),
                        )
                    }
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                val longest = max(bounds.outWidth, bounds.outHeight)
                var sampleSize = 1
                while (longest / sampleSize > maxDimension) {
                    sampleSize *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
            }
        }.getOrNull()
    }

    private suspend fun ensureModelAvailable(): Boolean {
        updateStatus("Checking model availability...")
        return when (val status = generativeModel.checkStatus()) {
            FeatureStatus.AVAILABLE -> {
                generativeModel.warmup()
                _uiState.update { it.copy(modelReadiness = ModelReadiness.READY) }
                true
            }
            FeatureStatus.DOWNLOADABLE -> {
                var downloaded = false
                var totalBytes = 0L
                generativeModel.download().collect { downloadStatus ->
                    when (downloadStatus) {
                        is DownloadStatus.DownloadStarted -> {
                            totalBytes = downloadStatus.bytesToDownload
                            val mb = totalBytes / (1024 * 1024)
                            _uiState.update {
                                it.copy(
                                    downloadProgress = 0f,
                                    modelReadiness = ModelReadiness.DOWNLOADING,
                                )
                            }
                            updateStatus("Downloading Gemini Nano ($mb MB)...")
                        }
                        is DownloadStatus.DownloadProgress -> {
                            val downloadedBytes = downloadStatus.totalBytesDownloaded
                            val mb = downloadedBytes / (1024 * 1024)
                            val progress = if (totalBytes > 0L) {
                                (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            } else {
                                null
                            }
                            _uiState.update {
                                it.copy(
                                    downloadProgress = progress,
                                    modelReadiness = ModelReadiness.DOWNLOADING,
                                )
                            }
                            updateStatus("Downloading Gemini Nano: $mb MB...")
                        }
                        DownloadStatus.DownloadCompleted -> {
                            _uiState.update {
                                it.copy(
                                    downloadProgress = null,
                                    modelReadiness = ModelReadiness.READY,
                                )
                            }
                            updateStatus("Model download complete! Warming up...")
                            downloaded = true
                        }
                        is DownloadStatus.DownloadFailed -> {
                            _uiState.update {
                                it.copy(
                                    downloadProgress = null,
                                    modelReadiness = ModelReadiness.ERROR,
                                )
                            }
                            updateStatus("Download failed: ${downloadStatus.e.message}")
                        }
                    }
                }
                if (downloaded) {
                    generativeModel.warmup()
                }
                downloaded
            }
            FeatureStatus.DOWNLOADING -> {
                _uiState.update { it.copy(modelReadiness = ModelReadiness.DOWNLOADING) }
                updateStatus("Model is currently downloading in AICore. Please wait and try again.")
                false
            }
            else -> {
                _uiState.update { it.copy(modelReadiness = ModelReadiness.ERROR) }
                updateStatus("Model unavailable (status $status). Verify AICore Preview download.")
                false
            }
        }
    }

    private suspend fun buildTokenSafeSlices(
        messageLines: List<String>,
        rolePreset: TriageRolePreset,
        maxOutputTokens: Int,
    ): List<List<String>> {
        val tokenLimit = runCatching { generativeModel.getTokenLimit() }.getOrDefault(4096)
        val maxInputTokens = (tokenLimit - maxOutputTokens).coerceAtLeast(1024)

        val slices = mutableListOf<List<String>>()
        var index = 0

        while (index < messageLines.size) {
            var end = messageLines.size
            var fittingSlice: List<String>? = null

            while (end > index) {
                val slice = messageLines.subList(index, end).toList()
                val prompt = TriageParser.buildTriagePrompt(slice.joinToString("\n"), rolePreset)
                val request = generateContentRequest(TextPart(prompt)) {
                    temperature = 0.2f
                    this.maxOutputTokens = maxOutputTokens
                }
                val inputTokens = runCatching {
                    generativeModel.countTokens(request).totalTokens
                }.getOrElse {
                    prompt.length / 4
                }

                if (inputTokens <= maxInputTokens) {
                    fittingSlice = slice
                    break
                }
                val step = ((end - index) / 3).coerceAtLeast(1)
                end -= step
            }

            if (fittingSlice == null) {
                index++
            } else {
                slices.add(fittingSlice)
                index = end
            }
        }
        return slices
    }

    override fun onCleared() {
        scanJob?.cancel()
        warmupJob?.cancel()
        generativeModel.close()
        super.onCleared()
    }
}
