package com.victorious.sms.bridge

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.victorious.comms.Direction
import com.victorious.comms.LiveIngest
import com.victorious.sms.archive.ArchiveRuntime
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Uses Android's real Keystore and production review guards, with synthetic data and no transport call. */
@RunWith(AndroidJUnit4::class)
class ReviewedDraftConsentInstrumentedTest {
    @Test fun ownerReviewRechecksPairingAndConversationBeforeAnyCarrierSubmission() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val prefix = "review-test-" + System.nanoTime()
        val dir = File(app.cacheDir, prefix).apply { check(mkdirs()) }
        val ctx = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getDatabasePath(name: String) = File(dir, name)
            override fun getFilesDir() = dir
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences("$prefix-$name", mode)
            override fun deleteSharedPreferences(name: String) = app.deleteSharedPreferences("$prefix-$name")
        }
        val actor = CallerIdentity("ai.droidcommand.app", "AA")
        val paired = PairedApp(actor.packageName, actor.certSha256, true, setOf(OpGroup.DRAFT, OpGroup.ARCHIVE_READ))
        val now = 1_800_000_000_000L
        ArchiveRuntime.resetForTests()
        try {
            val handle = ArchiveRuntime.get(ctx)
            LiveIngest(handle.archive).record("+12025550142", "Synthetic fixture", now, Direction.IN)
            val conv = handle.archive.conversations().single()
            val registry = PairingRegistry(ctx)
            val settings = BridgeSettings(ctx)
            settings.externalControlEnabled = true
            registry.set(paired)
            handle.archive.setAssistantAccess(conv.id, true)
            DraftHandoff.attachStore(MemoryPendingStore(), now)
            val args = JSONObject().put("conversation", conv.uid).put("draftId", "revoke-before-review")
                .put("body", "Synthetic draft fixture")
            val result = DraftHandoff.deliverArchive(handle.archive, actor, args, now) { }
            assertEquals(DraftHandoff.Result.Accepted("revoke-before-review", DraftState.RECEIVED), result)
            val pending = checkNotNull(DraftHandoff.get(actor, "revoke-before-review"))
            // Independent fail-safe: blank edited text cannot call the carrier even if a guard regresses.
            fun preflight() = DraftReview.submit(ctx, pending, accountId = null, body = "", sim = null)
            assertEquals(DraftState.FAILED to "Enter a text message first.", preflight())

            handle.archive.setAssistantAccess(conv.id, false)
            assertEquals(DraftState.DECLINED to "The saved conversation or its SMS recipient changed.", preflight())
            handle.archive.setAssistantAccess(conv.id, true)

            registry.set(paired.copy(groups = setOf(OpGroup.DRAFT)))
            assertEquals(DraftState.DECLINED to "The app's draft permission was removed.", preflight())
            registry.set(paired)
            settings.externalControlEnabled = false
            assertEquals(DraftState.DECLINED to "The app's draft permission was removed.", preflight())
        } finally {
            DraftHandoff.attachStore(MemoryPendingStore(), now)
            ArchiveRuntime.resetForTests()
            ctx.deleteSharedPreferences("bridge_settings")
            ctx.deleteSharedPreferences("paired_apps")
            dir.deleteRecursively()
        }
    }
}
