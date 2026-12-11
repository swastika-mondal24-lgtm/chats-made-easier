package io.github.swastikamondal24.chatsmadeeasier.core.privacy

import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId

fun session(
    vararg senders: String,
    policy: PrivacyPolicy = PrivacyPolicy.STANDARD,
    nicknames: Map<String, String?> = emptyMap(),
    merges: List<Set<String>> = emptyList()
): PrivacySession =
    PrivacySession(ChatId.random(), ParticipantDirectory.build(senders.toList(), nicknames, merges), policy)

fun PrivacySession.mask(text: String): String = maskText(text).text
