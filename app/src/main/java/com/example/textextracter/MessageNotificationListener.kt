package com.example.textextracter

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MessageNotificationListener : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = this
        val appContext = applicationContext
        serviceScope.launch {
            syncActiveNotificationsSync(appContext)
        }
    }

    override fun onListenerDisconnected() {
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return

        val appContext = applicationContext
        val monitoredPackages = TriagePreferences.getMonitoredPackages(appContext)
        if (sbn.packageName !in monitoredPackages) return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return

        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val hasChildInGroup = isGroupSummary &&
            runCatching { activeNotifications }.getOrNull().orEmpty().any { other ->
                (other.packageName == sbn.packageName) &&
                    (other.groupKey == sbn.groupKey) &&
                    (other.notification != null) &&
                    ((other.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0) &&
                    ((other.notification.flags and Notification.FLAG_ONGOING_EVENT) == 0)
            }

        val extracted = extractMessagesFromNotification(
            sbn = sbn,
            hasChildInGroup = hasChildInGroup,
        )
        if (extracted.isNotEmpty()) {
            serviceScope.launch {
                NotificationMessageStore.appendMessages(appContext, extracted)
            }
        }
    }

    private fun syncActiveNotificationsSync(context: Context): Int {
        val active = runCatching { activeNotifications }.getOrNull() ?: return 0
        val monitoredPackages = TriagePreferences.getMonitoredPackages(context)

        val groupsWithChildren = active
            .asSequence()
            .filter { sbn ->
                sbn.packageName in monitoredPackages &&
                    sbn.notification != null &&
                    (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 &&
                    (sbn.notification.flags and Notification.FLAG_ONGOING_EVENT) == 0
            }
            .map { it.packageName to it.groupKey }
            .toSet()

        val collected = mutableListOf<CapturedMessage>()
        for (sbn in active) {
            if (sbn.packageName !in monitoredPackages) continue
            val notification = sbn.notification ?: continue
            if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) continue

            val isSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
            val hasChild = isSummary && (sbn.packageName to sbn.groupKey) in groupsWithChildren
            collected.addAll(extractMessagesFromNotification(sbn, hasChildInGroup = hasChild))
        }

        if (collected.isNotEmpty()) {
            NotificationMessageStore.appendMessages(context, collected)
        }
        return collected.size
    }

    private fun extractMessagesFromNotification(
        sbn: StatusBarNotification,
        hasChildInGroup: Boolean,
    ): List<CapturedMessage> {
        val notification = sbn.notification ?: return emptyList()
        val isSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        if (isSummary && hasChildInGroup) {
            return emptyList()
        }

        val sourceTag = MonitoredAppsCatalog.sourceTagFor(sbn.packageName)

        // 1. MessagingStyle (RCS, WhatsApp, Slack, Teams chat)
        val messagingStyle = NotificationCompat.MessagingStyle
            .extractMessagingStyleFromNotification(notification)
        if (messagingStyle != null && messagingStyle.messages.isNotEmpty()) {
            val selfName = messagingStyle.user.name?.toString()
            val convTitle = messagingStyle.conversationTitle?.toString()
            val results = mutableListOf<CapturedMessage>()
            for (msg in messagingStyle.messages) {
                val senderName = msg.person?.name?.toString()
                val isSelf = (msg.person == null) || (selfName != null && senderName == selfName)
                if (isSelf) continue

                val text = msg.text?.toString()?.trim().orEmpty()
                if (text.isEmpty() || NotificationTextExtractor.isPlaceholderText(text)) continue

                val displaySender = when {
                    !convTitle.isNullOrBlank() && !senderName.isNullOrBlank() -> "$senderName ($convTitle)"
                    !senderName.isNullOrBlank() -> senderName
                    !convTitle.isNullOrBlank() -> convTitle
                    else -> "Unknown"
                }
                val ts = if (msg.timestamp > 0L) msg.timestamp else sbn.postTime
                results.add(CapturedMessage(ts, displaySender, text, sourceTag))
            }
            if (results.isNotEmpty()) {
                return results
            }
        }

        // 2. InboxStyle & BigTextStyle / standard notifications (Gmail, Outlook, Teams alerts)
        val extras = notification.extras ?: return emptyList()
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.asSequence()
            ?.mapNotNull { it?.toString() }
            ?.toList()
            .orEmpty()

        return NotificationTextExtractor.extractStandardOrEmailMessages(
            sourceTag = sourceTag,
            title = title,
            subText = subText,
            text = text,
            bigText = bigText,
            textLines = textLines,
            timestampMillis = sbn.postTime,
        )
    }

    companion object {
        @Volatile
        private var activeInstance: MessageNotificationListener? = null

        fun syncActiveNotificationsNow(context: Context): Int {
            val instance = activeInstance ?: return 0
            return runCatching {
                instance.syncActiveNotificationsSync(context.applicationContext)
            }.getOrDefault(0)
        }
    }
}
