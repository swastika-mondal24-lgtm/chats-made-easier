package io.github.swastikamondal24.chatsmadeeasier.core.model

import java.util.UUID

/*
 * Identifier types.
 *
 * Each is a Kotlin *value class*: at runtime it is just the wrapped String (no
 * extra object, no extra memory), but to the compiler it is a distinct type.
 * Passing a ChatId where a MessageId is expected is a compile error, which a
 * plain String would allow silently. Python's `typing.NewType` is the closest
 * analogy; in C++ it is a "strong typedef".
 */

/** Unique ID of one imported conversation. A random UUID in canonical lower-case form. */
@JvmInline
value class ChatId(val value: String) {
    init {
        require(isCanonicalUuid(value)) { "ChatId must be a lower-case UUID" }
    }

    override fun toString(): String = value

    companion object {
        /** Creates a new random ID. */
        fun random(): ChatId = ChatId(UUID.randomUUID().toString())
    }
}

/**
 * Unique ID of one message. Lets every AI claim point back to the messages
 * that support it, and lets the UI open those messages.
 */
@JvmInline
value class MessageId(val value: String) {
    init {
        require(isCanonicalUuid(value)) { "MessageId must be a lower-case UUID" }
    }

    override fun toString(): String = value

    companion object {
        fun random(): MessageId = MessageId(UUID.randomUUID().toString())
    }
}

/**
 * A pseudonym that replaces a private value, for example `PERSON_3` for a
 * name or `PHONE_1` for a phone number.
 *
 * Format: an upper-case category, an underscore, and a number from 1 to
 * 999999 with no leading zero. The strict format matters: models are told to
 * copy aliases exactly, and the restorer finds them in model output by this
 * pattern.
 */
@JvmInline
value class Alias(val value: String) {
    init {
        require(PATTERN.matches(value)) { "Alias must look like PERSON_1" }
    }

    /** The category before the underscore, for example "PERSON". */
    val category: String get() = value.substringBefore('_')

    /** The number after the underscore, for example 3 for PERSON_3. */
    val number: Int get() = value.substringAfter('_').toInt()

    override fun toString(): String = value

    companion object {
        val PATTERN = Regex("^[A-Z]+_[1-9][0-9]{0,5}$")

        fun of(category: String, number: Int): Alias = Alias("${category}_$number")
    }
}

/**
 * Keyed fingerprint of a message (HMAC-SHA256, lower-case hex), used from
 * v1.1 to recognise messages already imported. The key lives in Android
 * Keystore, so fingerprints cannot be recomputed off the device to guess content.
 */
@JvmInline
value class Fingerprint(val hex: String) {
    init {
        require(HEX_64.matches(hex)) { "Fingerprint must be 64 lower-case hex characters" }
    }

    override fun toString(): String = hex

    private companion object {
        val HEX_64 = Regex("^[0-9a-f]{64}$")
    }
}

/** True if [value] is a UUID written exactly as Java writes it (lower case, with dashes). */
private fun isCanonicalUuid(value: String): Boolean = try {
    UUID.fromString(value).toString() == value
} catch (_: IllegalArgumentException) {
    false
}
