package com.example.textextracter

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Telephony
import androidx.core.net.toUri
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

data class MessageReadResult(
    val lines: List<String>,
    val sourceCounts: Map<String, Int>,
)

object MessageReader {

    private const val MAX_CHARS_PER_MESSAGE = 1500

    fun readRecentMessagesSince(
        context: Context,
        cutoffMillis: Long,
        maxMessages: Int,
        includeSmsMms: Boolean,
        resolveContacts: Boolean,
    ): MessageReadResult {
        val combined = mutableListOf<CapturedMessage>()
        val contactCache = mutableMapOf<String, String>()

        if (includeSmsMms) {
            combined.addAll(readRecentSms(context, cutoffMillis, maxMessages, resolveContacts, contactCache))
            combined.addAll(readRecentMms(context, cutoffMillis, maxMessages, resolveContacts, contactCache))
        }

        val notifMessages = NotificationMessageStore.readRecentMessages(context, cutoffMillis)
        for (notif in notifMessages) {
            val alreadyInTelephony = combined.any { existing ->
                (existing.body == notif.body) &&
                    (abs(existing.timestampMillis - notif.timestampMillis) <= 3L * 60L * 1000L)
            }
            if (!alreadyInTelephony) {
                combined.add(notif)
            }
        }

        val recentSorted = combined
            .asSequence()
            .sortedByDescending { it.timestampMillis }
            .take(maxMessages)
            .toList()
            .asReversed()

        val sourceCounts = recentSorted.groupingBy { it.source }.eachCount()
        val fmt = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())
        val lines = recentSorted.map { msg ->
            val clippedBody = if (msg.body.length > MAX_CHARS_PER_MESSAGE) {
                msg.body.take(MAX_CHARS_PER_MESSAGE) + "..."
            } else {
                msg.body
            }
            val time = fmt.format(Date(msg.timestampMillis))
            "[$time] (${msg.source}) From ${msg.sender}: $clippedBody"
        }
        return MessageReadResult(lines = lines, sourceCounts = sourceCounts)
    }

    fun formatItemsAsMarkdown(items: List<TriageItem>): String {
        return TriageParser.formatItemsAsMarkdown(items)
    }

    fun saveToDocuments(context: Context, items: List<TriageItem>): String? {
        val fileTimestamp = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.getDefault()).format(Date())
        val fileName = "PocketTriage_$fileTimestamp.md"
        val content = formatItemsAsMarkdown(items) + "\n"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/markdown")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS)
        }
        val uri = context.contentResolver.insert(MediaStore.Files.getContentUri("external"), values)
            ?: return null
        context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(content.toByteArray())
        }
        return fileName
    }

    private fun readRecentSms(
        context: Context,
        cutoffMillis: Long,
        maxMessages: Int,
        resolveContacts: Boolean,
        contactCache: MutableMap<String, String>,
    ): List<CapturedMessage> {
        val results = mutableListOf<CapturedMessage>()
        val cursor = context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            "${Telephony.Sms.DATE} >= ?",
            arrayOf(cutoffMillis.toString()),
            "${Telephony.Sms.DATE} DESC",
        )
        cursor?.use {
            val addrIdx = it.getColumnIndex(Telephony.Sms.ADDRESS)
            val bodyIdx = it.getColumnIndex(Telephony.Sms.BODY)
            val dateIdx = it.getColumnIndex(Telephony.Sms.DATE)
            while (it.moveToNext() && results.size < maxMessages) {
                val rawAddress = it.getString(addrIdx) ?: "Unknown"
                val sender = resolveSenderName(context, rawAddress, resolveContacts, contactCache)
                val body = it.getString(bodyIdx)?.trim().orEmpty()
                if (body.isEmpty()) continue
                val ts = it.getLong(dateIdx)
                results.add(CapturedMessage(ts, sender, body, "SMS"))
            }
        }
        return results
    }

    private fun readRecentMms(
        context: Context,
        cutoffMillis: Long,
        maxMessages: Int,
        resolveContacts: Boolean,
        contactCache: MutableMap<String, String>,
    ): List<CapturedMessage> {
        val results = mutableListOf<CapturedMessage>()
        // Telephony.Mms.DATE is stored in seconds
        val cutoffSeconds = cutoffMillis / 1000L
        val cursor = context.contentResolver.query(
            Telephony.Mms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Mms._ID, Telephony.Mms.DATE),
            "${Telephony.Mms.DATE} >= ?",
            arrayOf(cutoffSeconds.toString()),
            "${Telephony.Mms.DATE} DESC",
        )
        cursor?.use {
            val idIdx = it.getColumnIndex(Telephony.Mms._ID)
            val dateIdx = it.getColumnIndex(Telephony.Mms.DATE)
            while (it.moveToNext() && results.size < maxMessages) {
                val mmsId = it.getString(idIdx) ?: continue
                val tsMillis = it.getLong(dateIdx) * 1000L
                if (tsMillis < cutoffMillis) continue
                val body = readMmsText(context, mmsId)
                if (body.isBlank()) continue
                val rawSender = readMmsSender(context, mmsId)
                val sender = resolveSenderName(context, rawSender, resolveContacts, contactCache)
                results.add(CapturedMessage(tsMillis, sender, body.trim(), "MMS"))
            }
        }
        return results
    }

    private fun readMmsText(context: Context, mmsId: String): String {
        val sb = StringBuilder()
        val partUri = "content://mms/part".toUri()
        val cursor = context.contentResolver.query(
            partUri,
            arrayOf("_id", "ct", "_data", "text"),
            "mid = ? AND ct = ?",
            arrayOf(mmsId, "text/plain"),
            null,
        )
        cursor?.use {
            val idIdx = it.getColumnIndex("_id")
            val dataIdx = it.getColumnIndex("_data")
            val textIdx = it.getColumnIndex("text")
            while (it.moveToNext()) {
                val data = it.getString(dataIdx)
                val partText = if (data != null) {
                    val partId = it.getString(idIdx)
                    runCatching {
                        context.contentResolver.openInputStream("content://mms/part/$partId".toUri())
                            ?.bufferedReader()
                            ?.use { reader -> reader.readText() }
                    }.getOrNull()
                } else {
                    it.getString(textIdx)
                }
                if (!partText.isNullOrBlank()) {
                    if (sb.isNotEmpty()) sb.append(' ')
                    sb.append(partText)
                }
            }
        }
        return sb.toString()
    }

    private fun readMmsSender(context: Context, mmsId: String): String {
        val addrUri = "content://mms/$mmsId/addr".toUri()
        val cursor = context.contentResolver.query(
            addrUri,
            arrayOf("address"),
            "type = 137", // PduHeaders.FROM
            null,
            null,
        )
        cursor?.use {
            val addrIdx = it.getColumnIndex("address")
            if (it.moveToFirst()) {
                val address = it.getString(addrIdx)
                if (!address.isNullOrBlank() && address != "insert-address-token") {
                    return address
                }
            }
        }
        return "Unknown"
    }

    private fun resolveSenderName(
        context: Context,
        rawAddress: String,
        resolveContacts: Boolean,
        cache: MutableMap<String, String>,
    ): String {
        if (!resolveContacts || rawAddress == "Unknown" || rawAddress.isBlank()) {
            return rawAddress
        }
        return cache.getOrPut(rawAddress) {
            if (rawAddress.any { it.isLetter() }) {
                return@getOrPut rawAddress
            }
            val lookupUri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(rawAddress),
            )
            val displayName = runCatching {
                context.contentResolver.query(
                    lookupUri,
                    arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        cursor.getString(0)
                    } else {
                        null
                    }
                }
            }.getOrNull()
            displayName?.takeIf { it.isNotBlank() } ?: rawAddress
        }
    }
}
