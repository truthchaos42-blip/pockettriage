package com.example.textextracter

import android.content.Context
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

data class CapturedMessage(
    val timestampMillis: Long,
    val sender: String,
    val body: String,
    val source: String,
)

object NotificationMessageStore {
    private const val FILE_NAME = "rcs_notifications.enc"
    private const val LEGACY_FILE_NAME = "rcs_notifications.jsonl"
    private const val DEDUPE_WINDOW_MS = 5L * 60L * 1000L
    private val lock = Any()

    fun appendMessage(
        context: Context,
        timestampMillis: Long,
        sender: String,
        body: String,
        source: String = "RCS/Notif",
    ) {
        appendMessages(
            context = context,
            entries = listOf(
                CapturedMessage(
                    timestampMillis = timestampMillis,
                    sender = sender,
                    body = body,
                    source = source,
                ),
            ),
        )
    }

    fun appendMessages(context: Context, entries: List<CapturedMessage>) {
        if (entries.isEmpty()) return

        synchronized(lock) {
            cleanupLegacyPlaintextLocked(context)
            val file = File(context.filesDir, FILE_NAME)
            val retentionMs = TriagePreferences.getRetentionWindow(context).millis
            val cutoff = System.currentTimeMillis() - retentionMs
            val existing = readAllLocked(file).filter { it.timestampMillis >= cutoff }.toMutableList()
            var changed = false

            for (raw in entries) {
                val cleanSender = raw.sender.trim().ifEmpty { "Unknown" }
                val cleanBody = raw.body.trim()
                if (cleanBody.isEmpty()) continue

                val isDuplicate = existing.any { entry ->
                    (entry.body == cleanBody) &&
                        (entry.sender == cleanSender) &&
                        (entry.source == raw.source) &&
                        (abs(entry.timestampMillis - raw.timestampMillis) <= DEDUPE_WINDOW_MS)
                }
                if (!isDuplicate) {
                    existing.add(
                        CapturedMessage(
                            timestampMillis = raw.timestampMillis,
                            sender = cleanSender,
                            body = cleanBody,
                            source = raw.source,
                        ),
                    )
                    changed = true
                }
            }

            if (changed) {
                writeAllLocked(file, existing)
            }
        }
    }

    fun getSourceCounts(context: Context, cutoffMillis: Long = 0L): Map<String, Int> {
        synchronized(lock) {
            cleanupLegacyPlaintextLocked(context)
            val file = File(context.filesDir, FILE_NAME)
            val retentionMs = TriagePreferences.getRetentionWindow(context).millis
            val retentionCutoff = maxOf(cutoffMillis, System.currentTimeMillis() - retentionMs)
            return readAllLocked(file)
                .asSequence()
                .filter { it.timestampMillis >= retentionCutoff }
                .groupingBy { it.source }
                .eachCount()
        }
    }

    fun pruneExpired(context: Context) {
        synchronized(lock) {
            cleanupLegacyPlaintextLocked(context)
            val file = File(context.filesDir, FILE_NAME)
            if (!file.exists()) return
            val retentionMs = TriagePreferences.getRetentionWindow(context).millis
            val retentionCutoff = System.currentTimeMillis() - retentionMs
            val retained = readAllLocked(file).filter { it.timestampMillis >= retentionCutoff }
            writeAllLocked(file, retained)
        }
    }

    fun readRecentMessages(context: Context, cutoffMillis: Long): List<CapturedMessage> {
        synchronized(lock) {
            cleanupLegacyPlaintextLocked(context)
            val file = File(context.filesDir, FILE_NAME)
            val retentionMs = TriagePreferences.getRetentionWindow(context).millis
            val retentionCutoff = System.currentTimeMillis() - retentionMs
            val retained = readAllLocked(file).filter { it.timestampMillis >= retentionCutoff }
            if (file.exists()) {
                writeAllLocked(file, retained)
            }
            return retained
                .asSequence()
                .filter { it.timestampMillis >= cutoffMillis }
                .sortedBy { it.timestampMillis }
                .toList()
        }
    }

    fun clearAll(context: Context) {
        synchronized(lock) {
            File(context.filesDir, FILE_NAME).delete()
            File(context.filesDir, LEGACY_FILE_NAME).delete()
        }
    }

    private fun cleanupLegacyPlaintextLocked(context: Context) {
        val legacy = File(context.filesDir, LEGACY_FILE_NAME)
        if (legacy.exists()) {
            legacy.delete()
        }
    }

    private fun readAllLocked(file: File): List<CapturedMessage> {
        val raw = KeystoreCrypto.readEncryptedText(file) ?: return emptyList()
        val result = mutableListOf<CapturedMessage>()
        raw.lineSequence().forEach { line ->
            if (line.isBlank()) return@forEach
            runCatching {
                val json = JSONObject(line)
                result.add(
                    CapturedMessage(
                        timestampMillis = json.getLong("ts"),
                        sender = json.getString("sender"),
                        body = json.getString("body"),
                        source = json.optString("source", "RCS/Notif"),
                    ),
                )
            }
        }
        return result
    }

    private fun writeAllLocked(file: File, messages: List<CapturedMessage>) {
        val content = buildString {
            for (msg in messages) {
                val json = JSONObject().apply {
                    put("ts", msg.timestampMillis)
                    put("sender", msg.sender)
                    put("body", msg.body)
                    put("source", msg.source)
                }
                appendLine(json.toString())
            }
        }
        KeystoreCrypto.writeEncryptedText(file, content)
    }
}
