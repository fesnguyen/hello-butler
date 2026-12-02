// Exercises durable context state transitions without an Android network or database.
package com.hellobutler.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies that later edits survive replay and that receipts do not silently rebase them. */
class ContextOutboxTest {
    private val draft = LocalContext("account", "local")
    private val first = ContextValue("preference", "I prefer tea.")
    private val second = ContextValue("preference", "I prefer coffee.")
    private val receipt = ContextReceipt("accepted", record = ContextRecord("server", 1, false, first))

    @Test
    fun unsentEditsConsolidateAndUnsentAddsCanBeDeleted() {
        val queued = checkNotNull(draft.stage(first, "first"))
        val edited = checkNotNull(queued.stage(second, "second"))
        assertEquals(ContextChange("add", value = second), edited.outgoingChange())
        assertFalse(edited.submitted)
        assertNull(edited.stage(null, "remove"))
    }

    @Test
    fun lostAddReceiptKeepsTheOriginalPayloadAndPromotesTheLatestEdit() {
        val submitted = checkNotNull(draft.stage(first, "first")).copy(submitted = true)
        val edited = checkNotNull(submitted.stage(second, "ignored"))
        assertEquals("first", edited.operation)
        assertEquals(submitted.change, edited.change)
        assertEquals(second, edited.proposal()?.value)

        // Recreate the row from durable fields as a worker would after process restart.
        val restored = edited.copy()
        val queued = restored.reconcile(receipt, LocalContext("account", "server")) { "second" }
        assertEquals("server", queued.id)
        assertEquals("second", queued.operation)
        assertEquals(ContextChange("update", "server", 1, second), queued.outgoingChange())
        assertFalse(queued.submitted)
    }

    @Test
    fun lostAddReceiptPreservesDeletionAndSkipsAnyIntermediateEdit() {
        val submitted = checkNotNull(draft.stage(first, "first")).copy(submitted = true)
        val edited = checkNotNull(submitted.stage(second, "ignored"))
        val deleted = checkNotNull(edited.stage(null, "ignored"))
        assertEquals("first", deleted.operation)
        val queued = deleted.reconcile(receipt, LocalContext("account", "server")) { "delete" }
        assertEquals(ContextChange("remove", "server", 1), queued.outgoingChange())
    }

    @Test
    fun aFollowUpDoesNotOverwriteAConcurrentServerRevision() {
        val saved = LocalContext("account", "server").withAccepted(checkNotNull(receipt.record))
        val updating = checkNotNull(saved.stage(second, "first")).copy(submitted = true)
        val newest = second.copy(content = "I prefer water.")
        val edited = checkNotNull(updating.stage(newest, "ignored"))
        val accepted = ContextRecord("server", 2, false, second)
        val concurrent = accepted.copy(revision = 3, value = first)
        val queued = edited.reconcile(
            ContextReceipt("accepted", record = accepted), edited.withAccepted(concurrent),
        ) { "second" }

        assertEquals(3, queued.revision)
        assertEquals(first, queued.acceptedValue())
        assertEquals(ContextChange("update", "server", 2, newest), queued.outgoingChange())
        val conflict = queued.reconcile(
            ContextReceipt("conflict", record = concurrent, reason = "The record changed"), queued,
        ) { error("A rejected operation must wait for review") }
        assertEquals(newest, conflict.proposal()?.value)
        assertEquals("The record changed", conflict.problem)
        assertFalse(conflict.submitted)
    }

    @Test
    fun rejectedUpdateKeepsTheNewerDeletionForExplicitReview() {
        val saved = LocalContext("account", "server").withAccepted(checkNotNull(receipt.record))
        val submitted = checkNotNull(saved.stage(second, "first")).copy(submitted = true)
        val deleted = checkNotNull(submitted.stage(null, "ignored"))
        val conflict = deleted.reconcile(
            ContextReceipt("conflict", record = receipt.record, reason = "The record changed"), deleted,
        ) { error("A rejected operation must wait for review") }

        assertEquals("remove", conflict.proposal()?.action)
        assertTrue(conflict.problem != null)
        assertEquals(first, conflict.acceptedValue())
    }
}
