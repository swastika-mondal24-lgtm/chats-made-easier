package io.github.swastikamondal24.chatsmadeeasier.core.cloud

import io.github.swastikamondal24.chatsmadeeasier.core.assist.Sampling
import io.github.swastikamondal24.chatsmadeeasier.core.assist.TextGenerator
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

/**
 * A cloud model behind the same [TextGenerator] interface the on-device
 * model uses, so every Assist feature works with either one unchanged.
 *
 * Every call:
 * 1. Scans the masked prompt ([OutgoingCheck]). Anything that still looks
 *    private stops the call with [CloudException.Kind.LOOKS_PRIVATE], in both
 *    modes, because the person's typed question is new, unchecked text.
 * 2. In [SendMode.UNMASKED] only, puts real names and links in ([Unmasker]).
 * 3. Sends it over HTTPS with the person's key and streams the reply.
 * 4. In UNMASKED mode, turns names and links in the reply back into tags.
 *
 * The network call blocks, so it runs on Dispatchers.IO (a thread pool for
 * waiting on I/O, like Python's run_in_executor). Cancelling the coroutine
 * stops reading the stream at the next line.
 */
class CloudGenerator(
    private val provider: CloudProvider,
    private val key: String,
    private val mode: SendMode,
    values: Map<Alias, String>,
    private val transport: HttpTransport = UrlConnectionTransport(),
    private val check: OutgoingCheck = OutgoingCheck()
) : TextGenerator {
    private val unmasker = Unmasker(values)

    override suspend fun generate(prompt: String, sampling: Sampling, onPiece: (String) -> Unit): String =
        withContext(Dispatchers.IO) {
            if (key.isBlank()) throw CloudException(CloudException.Kind.NO_KEY)
            if (check.blockingFindings(prompt) > 0) throw CloudException(CloudException.Kind.LOOKS_PRIVATE)
            val outgoing = if (mode == SendMode.UNMASKED) unmasker.reveal(prompt) else prompt
            val job = coroutineContext.job
            val reply = when (provider) {
                CloudProvider.CLAUDE -> ClaudeClient(transport).generate(key, outgoing, sampling, onPiece) {
                    !job.isActive
                }

                CloudProvider.GEMINI -> GeminiClient(transport).generate(key, outgoing, onPiece) { !job.isActive }
            }
            ensureActive()
            if (mode == SendMode.UNMASKED) unmasker.hide(reply) else reply
        }

    // The key must never reach a log or a crash report.
    override fun toString(): String = "CloudGenerator($provider, $mode)"
}
