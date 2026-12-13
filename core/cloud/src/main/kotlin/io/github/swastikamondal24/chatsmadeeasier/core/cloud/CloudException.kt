package io.github.swastikamondal24.chatsmadeeasier.core.cloud

/**
 * Why a cloud request failed, as a closed list the screen turns into a
 * sentence. The exception never carries the prompt, the reply, the key or the
 * provider's error text, so logging it (or a crash report) leaks nothing.
 */
class CloudException(val kind: Kind, cause: Throwable? = null) : Exception(kind.name, cause) {
    enum class Kind {
        /** No API key is saved for the chosen provider. */
        NO_KEY,

        /** The provider refused the key (wrong, revoked, or without access). */
        BAD_KEY,

        /** Too many requests, or the account is out of credit for now. */
        RATE_LIMITED,

        /** The provider is overloaded or had an internal error: try again later. */
        BUSY,

        /** The provider rejected the request itself (for example, too long). */
        REJECTED,

        /** The model declined to answer (safety refusal), even after its fallback. */
        REFUSED,

        /** The masked prompt still looked private, so nothing was sent. */
        LOOKS_PRIVATE,

        /** No connection, a timeout, or a host that is not allowed. */
        NETWORK,

        /** The reply could not be read. */
        BAD_REPLY
    }
}
