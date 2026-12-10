package io.github.swastikamondal24.chatsmadeeasier.core.model

import java.time.LocalDateTime

/**
 * Builders for valid objects, so each test changes only the one field it is
 * about. All values are synthetic.
 */
internal object TestData {
    val time: LocalDateTime = LocalDateTime.of(2026, 3, 12, 10, 30)
    val chatId = ChatId("3f2a9c1e-5b7d-4e8a-9c21-7d4e5f6a8b90")
    val messageId = MessageId("0b6f1c2d-8e4a-4b3c-9d5e-1f2a3b4c5d6e")

    fun raw(
        sequence: Long = 0,
        sender: String? = "Asha",
        text: String = "Shall we book the hall for Saturday?",
        kind: MessageKind = MessageKind.TEXT,
        sourceLines: IntRange = 1..1
    ) = RawMessage(
        sequence = sequence,
        dateTime = time,
        precision = TimestampPrecision.MINUTE,
        sender = sender,
        text = text,
        kind = kind,
        sourceLines = sourceLines,
        parseStatus = ParseStatus.VALID
    )

    fun masked(
        sequence: Long = 0,
        senderAlias: Alias? = Alias("PERSON_1"),
        kind: MessageKind = MessageKind.TEXT,
        sourceLines: IntRange = 1..1,
        privacyStatus: PrivacyStatus = PrivacyStatus.MASKED,
        parserVersion: Int = 1
    ) = MaskedMessage(
        id = messageId,
        chatId = chatId,
        sequence = sequence,
        dateTime = time,
        precision = TimestampPrecision.MINUTE,
        senderAlias = senderAlias,
        maskedText = "Shall we book the hall for Saturday?",
        kind = kind,
        sourceLines = sourceLines,
        parseStatus = ParseStatus.VALID,
        privacyStatus = privacyStatus,
        parserVersion = parserVersion
    )

    fun report(
        physicalLines: Int = 100,
        recognisedRecords: Int = 90,
        ambiguousRecords: Int = 0,
        failedRecords: Int = 0,
        orphanLines: Int = 0,
        first: LocalDateTime? = time,
        last: LocalDateTime? = time.plusDays(5)
    ) = ImportReport(
        physicalLines = physicalLines,
        recognisedRecords = recognisedRecords,
        ambiguousRecords = ambiguousRecords,
        failedRecords = failedRecords,
        orphanLines = orphanLines,
        firstMessageAt = first,
        lastMessageAt = last,
        exportFormat = ExportFormat.ANDROID,
        clockFormat = ClockFormat.H24,
        dateOrder = DateOrder.DAY_FIRST,
        dateOrderSource = DateOrderSource.INFERRED_FROM_FILE,
        parserVersion = 1
    )
}
