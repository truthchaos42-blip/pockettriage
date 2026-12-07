package com.example.textextracter

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object TriageItemStore {
    private const val FILE_NAME = "triage_items.enc"
    private const val LEGACY_FILE_NAME = "triage_items.json"
    private val lock = Any()

    fun loadItems(context: Context): List<TriageItem> {
        synchronized(lock) {
            cleanupLegacyPlaintextLocked(context)
            val file = File(context.filesDir, FILE_NAME)
            val retentionMs = TriagePreferences.getRetentionWindow(context).millis
            val cutoff = System.currentTimeMillis() - retentionMs
            val items = readLocked(file).filter { it.createdAtMillis >= cutoff }
            if (file.exists()) {
                writeLocked(file, items)
            }
            return items
        }
    }

    fun saveItems(context: Context, items: List<TriageItem>) {
        synchronized(lock) {
            cleanupLegacyPlaintextLocked(context)
            val file = File(context.filesDir, FILE_NAME)
            val retentionMs = TriagePreferences.getRetentionWindow(context).millis
            val cutoff = System.currentTimeMillis() - retentionMs
            writeLocked(file, items.filter { it.createdAtMillis >= cutoff })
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

    private fun readLocked(file: File): List<TriageItem> {
        val raw = KeystoreCrypto.readEncryptedText(file) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val tier = runCatching {
                        UrgencyTier.valueOf(obj.getString("tier"))
                    }.getOrDefault(UrgencyTier.ACTION)
                    add(
                        TriageItem(
                            id = obj.getString("id"),
                            tier = tier,
                            sender = obj.getString("sender"),
                            summary = obj.getString("summary"),
                            timeHint = obj.optString("timeHint", ""),
                            isDone = obj.optBoolean("isDone", false),
                            createdAtMillis = obj.optLong("createdAtMillis", System.currentTimeMillis()),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeLocked(file: File, items: List<TriageItem>) {
        val array = JSONArray()
        for (item in items) {
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("tier", item.tier.name)
                    put("sender", item.sender)
                    put("summary", item.summary)
                    put("timeHint", item.timeHint)
                    put("isDone", item.isDone)
                    put("createdAtMillis", item.createdAtMillis)
                },
            )
        }
        KeystoreCrypto.writeEncryptedText(file, array.toString())
    }
}
