package io.github.swastikamondal24.chatsmadeeasier.importing

import io.github.swastikamondal24.chatsmadeeasier.core.assist.TextGenerator
import io.github.swastikamondal24.chatsmadeeasier.core.cloud.CloudProvider
import io.github.swastikamondal24.chatsmadeeasier.core.cloud.SendMode
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias

/** The person's cloud choice: which provider, and whether masked or unmasked text is sent (ADR 0024). */
data class CloudChoice(val provider: CloudProvider, val mode: SendMode)

/**
 * What Assist needs from the cloud setting. The Android side
 * (cloud/AppCloudAccess.kt) reads the saved choice and the encrypted key;
 * tests pass a fake. [NONE] keeps everything on the phone.
 *
 * (Python analogy: an abstract base class with two methods.)
 */
interface CloudAccess {
    /** The chosen provider and mode, or null when cloud AI is off. */
    fun current(): CloudChoice?

    /** A model for [choice], or null when no key is saved. [values] are used only in UNMASKED mode. */
    fun generator(choice: CloudChoice, values: Map<Alias, String>): TextGenerator?

    companion object {
        val NONE: CloudAccess = object : CloudAccess {
            override fun current(): CloudChoice? = null

            override fun generator(choice: CloudChoice, values: Map<Alias, String>): TextGenerator? = null
        }
    }
}
