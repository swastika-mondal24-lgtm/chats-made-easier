package io.github.swastikamondal24.chatsmadeeasier.core.model

import java.time.Instant

/**
 * One imported chat, as listed on the home screen.
 *
 * @property maskedTitle the chat title with names masked. Export file names
 *   such as "WhatsApp Chat with Dr …" name people, so the real title is kept
 *   only in the encrypted tag map, like any other name.
 * @property importedAt when the import was committed. An [Instant] (a point on
 *   the global timeline) because it comes from the phone's clock, unlike
 *   message times, which are wall-clock times copied from the export.
 */
data class Conversation(
    val id: ChatId,
    val maskedTitle: String,
    val importedAt: Instant,
    val storageMode: StorageMode,
    val messageCount: Int,
    val participantCount: Int
) {
    init {
        require(maskedTitle.isNotBlank()) { "maskedTitle must not be blank" }
        require(messageCount >= 0) { "messageCount must be 0 or more" }
        require(participantCount >= 0) { "participantCount must be 0 or more" }
    }
}
