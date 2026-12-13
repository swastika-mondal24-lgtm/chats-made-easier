package io.github.swastikamondal24.chatsmadeeasier.core.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportPipeline
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportResult
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportSource
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.VerifiedConversation
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
import io.github.swastikamondal24.chatsmadeeasier.core.storage.ConversationStore.Outcome
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The step 8b repository on a real runtime: save, re-import, replace, stale
 * tickets and delete. Every chat is synthetic and built at run time.
 */
@RunWith(AndroidJUnit4::class)
class ConversationStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var storage: SavedChatStorage
    private lateinit var store: ConversationStore
    private val pipeline = ImportPipeline()

    @Before
    fun setUp() = runBlocking<Unit> {
        storage = SavedChatStorage.create(context, KeyPolicy(allowSoftwareKeys = true), "store-" + UUID.randomUUID())
        assertTrue(storage.open(createIfMissing = true) is StorageOpenResult.Opened)
        store = ConversationStore(storage)
    }

    @After
    fun tearDown() = runBlocking<Unit> {
        storage.deleteAll()
        storage.files.directory.deleteRecursively()
    }

    /** One line per message: (minute of the day, sender, text). Day 13 makes the date order unambiguous. */
    private fun export(vararg lines: Triple<Int, String, String>): ByteArray = buildString {
        for ((minute, sender, text) in lines) {
            append("13/04/2026, %02d:%02d - %s: %s\n".format(minute / 60, minute % 60, sender, text))
        }
    }.toByteArray()

    private val base = arrayOf(
        Triple(600, "Asha Rao", "are we still meeting at the station"),
        Triple(601, "Ravi Kumar", "yes, platform two"),
        Triple(602, "Asha Rao", "bring the tickets please"),
        Triple(603, "Ravi Kumar", "ok"),
        Triple(603, "Ravi Kumar", "ok"),
        Triple(604, "Asha Rao", "see you soon")
    )

    private fun source(bytes: ByteArray) = object : ImportSource {
        override val reopenable = true

        override fun open(): InputStream = ByteArrayInputStream(bytes)
    }

    private fun <T> ok(outcome: Outcome<T>): T = when (outcome) {
        is Outcome.Ok -> outcome.value
        is Outcome.Error -> throw AssertionError("expected a value, got $outcome")
    }

    private suspend fun ticket(target: SaveTarget) = ok(store.prepare(target))

    private fun import(bytes: ByteArray, ticket: SaveTicket): VerifiedConversation {
        val result = pipeline.run(source(bytes), ticket.importOptions())
        assertTrue("$result", result is ImportResult.Ready)
        return (result as ImportResult.Ready).conversation
    }

    private suspend fun saveNew(bytes: ByteArray): ChatId {
        val t = ticket(SaveTarget.NewChat)
        val saved = store.save(t, import(bytes, t))
        assertTrue("$saved", saved is SaveResult.Saved)
        return (saved as SaveResult.Saved).chatId
    }

    private suspend fun db(): ChatDatabase = storage.withDatabase { it } ?: error("storage not open")

    @Test
    fun newChatIsSavedListedAndReadBack() = runBlocking<Unit> {
        val t = ticket(SaveTarget.NewChat)
        val conversation = import(export(*base), t)
        assertEquals(SavePreview.NewChat(6), ok(store.preview(t, conversation)))
        val saved = store.save(t, conversation) as SaveResult.Saved
        assertEquals(6, saved.added)

        val list = ok(store.conversations()).first()
        assertEquals(1, list.size)
        assertEquals("Chat with PERSON_1, PERSON_2", list[0].maskedTitle)
        assertEquals(6, list[0].messageCount)
        assertEquals(2, list[0].participantCount)
        assertFalse(list[0].needsReverification)

        val messages = ok(store.messages(saved.chatId))
        assertEquals((0L..5L).toList(), messages.map { it.sequence })
        assertEquals(conversation.messages.map { it.maskedText }, messages.map { it.maskedText })
        assertTrue(messages.none { "Asha" in it.maskedText || "Ravi" in it.maskedText })
        assertEquals(listOf("PERSON_1", "PERSON_2"), messages.take(2).map { it.senderAlias?.value })
    }

    @Test
    fun aRetriedSaveAndTheSameFileAgainChangeNothing() = runBlocking<Unit> {
        val t = ticket(SaveTarget.NewChat)
        val conversation = import(export(*base), t)
        assertTrue(store.save(t, conversation) is SaveResult.Saved)
        assertEquals(SaveResult.NotSaved(SavePreview.AlreadyImported), store.save(t, conversation))

        val again = ticket(SaveTarget.Existing(t.chatId))
        assertEquals(SavePreview.AlreadyImported, ok(store.preview(again, import(export(*base), again))))
        assertEquals(6, db().conversationDao().messageCount(t.chatId.value))
    }

    @Test
    fun aLongerExportAppendsOnlyNewMessagesAndKeepsAliasesAndRepeats() = runBlocking<Unit> {
        val chatId = saveNew(export(*base))
        // The new export starts with Ravi (a fresh import would call him PERSON_1), repeats
        // the last "ok"-style message pattern and brings a newcomer.
        val longer = export(
            *base.drop(1).toTypedArray(),
            Triple(605, "Ravi Kumar", "ok"),
            Triple(605, "Ravi Kumar", "ok"),
            Triple(606, "Meena Das", "hello both")
        )
        val t = ticket(SaveTarget.Existing(chatId))
        val conversation = import(longer, t)
        assertEquals(SavePreview.Append(3, 5), ok(store.preview(t, conversation)))
        val saved = store.save(t, conversation) as SaveResult.Saved
        assertEquals(3, saved.added)

        val messages = ok(store.messages(chatId))
        assertEquals(9, messages.size)
        assertEquals((0L..8L).toList(), messages.map { it.sequence })
        // Ravi is PERSON_2 in both imports; Meena gets the next free number.
        assertEquals("PERSON_2", messages[6].senderAlias?.value)
        assertEquals("PERSON_2", messages[7].senderAlias?.value)
        assertEquals("PERSON_3", messages[8].senderAlias?.value)
        assertEquals(3, ok(store.conversations()).first().single().participantCount)
    }

    @Test
    fun anUnrelatedExportNeedsAChoiceAndCanReplace() = runBlocking<Unit> {
        val chatId = saveNew(export(*base))
        val other = export(
            Triple(700, "Asha Rao", "a different conversation entirely"),
            Triple(701, "Ravi Kumar", "with different words"),
            Triple(702, "Asha Rao", "and no overlap")
        )
        val t = ticket(SaveTarget.Existing(chatId))
        val conversation = import(other, t)
        val preview = ok(store.preview(t, conversation))
        assertTrue("$preview", preview is SavePreview.NeedsChoice)
        assertEquals(SaveResult.NotSaved(preview), store.save(t, conversation))
        assertEquals(6, db().conversationDao().messageCount(chatId.value))

        val replaced = store.save(t, conversation, replace = true) as SaveResult.Saved
        assertTrue(replaced.replaced)
        assertEquals(3, db().conversationDao().messageCount(chatId.value))
        assertEquals(listOf(0L, 1L, 2L), ok(store.messages(chatId)).map { it.sequence })
        assertEquals(1, db().conversationDao().batchCountForChat(chatId.value))
    }

    @Test
    fun aStaleTicketIsRefusedAndWritesNothing() = runBlocking<Unit> {
        val chatId = saveNew(export(*base))
        val longer = export(*base, Triple(610, "Asha Rao", "running late"))
        val first = ticket(SaveTarget.Existing(chatId))
        val second = ticket(SaveTarget.Existing(chatId))
        val secondConversation = import(longer, second)
        assertTrue(store.save(first, import(longer, first)) is SaveResult.Saved)
        assertEquals(SaveResult.Failed(StoreError.CHANGED_SINCE_PREPARE), store.save(second, secondConversation))
        assertEquals(7, db().conversationDao().messageCount(chatId.value))
    }

    @Test
    fun aConversationImportedForAnotherTicketIsRefused() = runBlocking<Unit> {
        val chatId = saveNew(export(*base))
        val forNewChat = ticket(SaveTarget.NewChat)
        val existing = ticket(SaveTarget.Existing(chatId))
        val conversation = import(export(*base, Triple(610, "Asha Rao", "x")), forNewChat)
        assertEquals(SaveResult.Failed(StoreError.WRONG_TICKET), store.save(existing, conversation))
    }

    @Test
    fun deleteRemovesTheChatAndCheckpointsTheLog() = runBlocking<Unit> {
        val keep = saveNew(export(*base))
        val gone = saveNew(export(Triple(800, "Meena Das", "only message here"), Triple(801, "Asha Rao", "reply")))
        assertEquals(true, ok(store.delete(gone)))
        assertEquals(0, db().conversationDao().rowsBelongingTo(gone.value))
        assertEquals(listOf(keep), ok(store.conversations()).first().map { it.chatId })
        assertEquals(false, ok(store.delete(gone)))
        val wal = File(storage.files.directory, StorageFiles.DATABASE_NAME + "-wal")
        assertTrue("wal still holds ${wal.length()} bytes", !wal.exists() || wal.length() == 0L)
    }

    @Test
    fun nothingWorksWhileStorageIsClosed() = runBlocking<Unit> {
        storage.close()
        assertEquals(Outcome.Error(StoreError.NOT_OPEN), store.prepare(SaveTarget.NewChat))
        assertEquals(Outcome.Error(StoreError.NOT_OPEN), store.messages(ChatId.random()))
    }

    @Test
    fun anExistingTargetThatIsGoneIsNotFound() = runBlocking<Unit> {
        assertEquals(Outcome.Error(StoreError.NOT_FOUND), store.prepare(SaveTarget.Existing(ChatId.random())))
    }

    @Test
    fun memberNamesAreSavedForSendersOnlyAndDeletedWithTheChat() = runBlocking<Unit> {
        val t = ticket(SaveTarget.NewChat)
        val conversation = import(export(*base), t)
        val names = mapOf(
            Alias("PERSON_1") to " Asha Rao ",
            Alias("PERSON_2") to "Ravi Kumar",
            // Not a sender in this chat: must be dropped.
            Alias("PERSON_9") to "Nobody"
        )
        val saved = store.save(t, conversation, memberNames = names) as SaveResult.Saved
        val stored = ok(store.memberNames(saved.chatId))
        assertEquals(mapOf(Alias("PERSON_1") to "Asha Rao", Alias("PERSON_2") to "Ravi Kumar"), stored)

        // A later import never overwrites a stored name.
        val t2 = ticket(SaveTarget.Existing(saved.chatId))
        val longer = import(export(*base, Triple(605, "Ravi Kumar", "on my way")), t2)
        val appended = store.save(t2, longer, memberNames = mapOf(Alias("PERSON_2") to "Changed")) as SaveResult.Saved
        assertEquals(1, appended.added)
        assertEquals("Ravi Kumar", ok(store.memberNames(saved.chatId))[Alias("PERSON_2")])

        assertTrue(ok(store.delete(saved.chatId)))
        assertTrue(ok(store.memberNames(saved.chatId)).isEmpty())
        assertEquals(0, db().conversationDao().rowsBelongingTo(saved.chatId.value))
    }

    @Test
    fun linksAndNamesOfPeopleMentionedAreKeptOnlyForTheirTagsAndGoWithTheChat() = runBlocking<Unit> {
        val t = ticket(SaveTarget.NewChat)
        // Built at run time, so no phone-number-shaped literal sits in the source (privacy guard).
        val number = "98765" + " " + "43210"
        val conversation = import(
            export(
                Triple(600, "Asha Rao", "notes are here https://example.com/r/physics"),
                Triple(601, "Ravi Kumar", "thanks, my number is $number")
            ),
            t
        )
        val tags = conversation.messages.flatMap { m -> TAG.findAll(m.maskedText).map { it.value }.toList() }
        val link = Alias(tags.first { it.startsWith("URL_") })
        val phone = Alias(tags.first { it.startsWith("PHONE_") })
        val values = mapOf(
            link to " https://example.com/r/physics ",
            // Never kept, whatever the caller passes: not a name or a link.
            phone to number,
            // A member: kept with the members' names instead.
            Alias("PERSON_1") to "Asha Rao",
            // Not in this chat.
            Alias("PERSON_9") to "Nobody",
            Alias("URL_9") to "https://example.com/elsewhere"
        )
        val saved = store.save(
            t,
            conversation,
            shownValues = values,
            chatName = "  Physics\n  group "
        ) as SaveResult.Saved
        assertEquals(mapOf(link to "https://example.com/r/physics"), ok(store.shownValues(saved.chatId)))
        assertEquals("Physics group", ok(store.conversations()).first().single().customName)

        assertTrue(ok(store.delete(saved.chatId)))
        assertTrue(ok(store.shownValues(saved.chatId)).isEmpty())
        assertEquals(0, db().conversationDao().rowsBelongingTo(saved.chatId.value))
    }

    @Test
    fun aChatCanBeRenamedAndGoBackToItsDefaultTitle() = runBlocking<Unit> {
        val chatId = saveNew(export(*base))
        val before = ok(store.conversations()).first().single()
        assertEquals(null, before.customName)

        assertTrue(ok(store.rename(chatId, "Station trip")))
        val renamed = ok(store.conversations()).first().single()
        assertEquals("Station trip", renamed.customName)
        // Not a new revision: the list order and an open save are unaffected.
        assertEquals(before.updatedAt, renamed.updatedAt)

        assertTrue(ok(store.rename(chatId, "   ")))
        assertEquals(null, ok(store.conversations()).first().single().customName)
        assertFalse(ok(store.rename(ChatId.random(), "Nobody's chat")))
    }

    private companion object {
        val TAG = Regex("[A-Z]+_[1-9][0-9]*")
    }
}
