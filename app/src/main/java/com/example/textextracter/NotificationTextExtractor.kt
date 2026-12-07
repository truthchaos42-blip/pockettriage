package com.example.textextracter

object NotificationTextExtractor {

    private val GENERIC_COUNT_REGEX = Regex("^\\d+\\s+new\\s+(message|messages|email|emails)$")

    fun isGenericCountTitle(text: String): Boolean {
        val lower = text.lowercase().trim()
        return GENERIC_COUNT_REGEX.matches(lower) || lower == "inbox"
    }

    fun isPlaceholderText(text: String): Boolean {
        val lower = text.lowercase().trim()
        return lower == "new message" ||
            lower == "you may have new messages" ||
            GENERIC_COUNT_REGEX.matches(lower) ||
            lower.startsWith("checking for new") ||
            lower.startsWith("syncing") ||
            lower.startsWith("downloading attachment")
    }

    fun extractStandardOrEmailMessages(
        sourceTag: String,
        title: String,
        subText: String,
        text: String,
        bigText: String,
        textLines: List<String>,
        timestampMillis: Long,
    ): List<CapturedMessage> {
        val cleanTitle = title.trim()
        val cleanSubText = subText.trim()
        val cleanText = text.trim()
        val cleanBigText = bigText.trim()
        val filteredLines = textLines
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !isPlaceholderText(it) }
            .toList()

        val defaultSender = when {
            cleanTitle.isNotEmpty() && !isGenericCountTitle(cleanTitle) -> cleanTitle
            cleanSubText.isNotEmpty() -> "$sourceTag ($cleanSubText)"
            else -> sourceTag
        }

        if (filteredLines.isNotEmpty()) {
            return filteredLines.map { line ->
                CapturedMessage(
                    timestampMillis = timestampMillis,
                    sender = defaultSender,
                    body = line,
                    source = sourceTag,
                )
            }
        }

        val combinedBody = when {
            cleanBigText.isNotEmpty() && cleanText.isNotEmpty() &&
                !cleanBigText.startsWith(cleanText, ignoreCase = true) &&
                !cleanText.equals(cleanBigText, ignoreCase = true) -> "$cleanText — $cleanBigText"
            cleanBigText.isNotEmpty() -> cleanBigText
            else -> cleanText
        }

        if (combinedBody.isNotEmpty() && !isPlaceholderText(combinedBody)) {
            return listOf(
                CapturedMessage(
                    timestampMillis = timestampMillis,
                    sender = defaultSender,
                    body = combinedBody,
                    source = sourceTag,
                ),
            )
        }

        return emptyList()
    }
}
