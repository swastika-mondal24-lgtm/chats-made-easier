package io.github.swastikamondal24.chatsmadeeasier.core.cloud

/**
 * The cloud models the person can choose (ADR 0024). Each one is reached
 * directly from the phone with the person's own API key: there is no server
 * of ours in between, so nobody but the provider sees the request.
 *
 * [host] is the only host this provider's requests may go to; the transport
 * refuses any other host and anything that is not HTTPS.
 *
 * [mayTrainOnFreeTier]: the provider's free tier may use what is sent to
 * improve its products, so the consent dialog says so.
 *
 * ChatGPT follows as one more small adapter of the same shape.
 */
enum class CloudProvider(val label: String, val host: String, val keyPrefix: String, val mayTrainOnFreeTier: Boolean) {
    /** Anthropic's Messages API. Keys start with "sk-ant-". */
    CLAUDE("Claude (Anthropic)", "api.anthropic.com", "sk-ant-", mayTrainOnFreeTier = false),

    /** Google's Gemini API, which has a free tier. Keys from Google AI Studio start with "AIza". */
    GEMINI("Gemini (Google)", "generativelanguage.googleapis.com", "AIza", mayTrainOnFreeTier = true);

    /** Every host the app may contact, for the transport's allow list. */
    companion object {
        val HOSTS: Set<String> = entries.mapTo(LinkedHashSet()) { it.host }
    }
}

/**
 * What a cloud request may contain (ADR 0024).
 *
 * - [MASKED] (the default): exactly what the on-device model sees. Names,
 *   numbers, links and emails are tags like PERSON_2, and every prompt is
 *   scanned again before it leaves ([OutgoingCheck]).
 * - [UNMASKED]: the person chose to send real names and links, which the
 *   cloud model reads better. Numbers, emails, IDs and other secrets stay
 *   masked, because the app never keeps their originals in the first place.
 *   The reply is masked again on arrival ([Unmasker]), so the rest of the app
 *   still works with tags.
 */
enum class SendMode { MASKED, UNMASKED }
