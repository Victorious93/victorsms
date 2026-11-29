package com.victorious.sms.sms

import android.app.Activity
import android.database.sqlite.SQLiteDatabase
import com.victorious.sms.archive.AndroidSqlDb
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MmsSendStoreTest {
    private val sim = SmsSim(2, "SIM 2")

    @Test fun claimSurvivesStoreReopenAndNeverDispatchesTwice() {
        SQLiteDatabase.create(null).use { db ->
            val store = MmsSendStore(AndroidSqlDb(db))
            val (first, claimed) = store.claim("key", "+15551234567", sim, "hash", 1_000)
            assertTrue(claimed)
            assertEquals("MMS sending", first.status(1_001))
            val reopened = MmsSendStore(AndroidSqlDb(db))
            val (existing, again) = reopened.claim("key", "+15551234567", sim, "hash", 2_000)
            assertFalse(again)
            assertEquals(first, existing)
            assertTrue(runCatching { reopened.claim("key", "+15557654321", sim, "hash", 2_000) }.isFailure)
            assertTrue(runCatching { reopened.claim("key", "+15551234567", sim.copy(id = 3), "hash", 2_000) }.isFailure)
            assertTrue(runCatching { reopened.claim("key", "+15551234567", sim, "changed", 2_000) }.isFailure)
        }
    }

    @Test fun unknownIsNotDeliveredAndCallbackIsIdempotent() {
        SQLiteDatabase.create(null).use { db ->
            val store = MmsSendStore(AndroidSqlDb(db))
            store.claim("key", "12345", sim, "hash", 1_000)
            assertTrue(store.get("key")!!.status(121_000).contains("unknown"))
            store.markUnknown("key")
            assertTrue(store.get("key")!!.status(2_000).contains("unknown"))
            assertTrue(store.complete("key", Activity.RESULT_OK))
            assertFalse(store.complete("key", 4))
            assertEquals("MMS submitted · Delivery unconfirmed", store.get("key")!!.status())
            assertTrue(store.recent("67890").isEmpty())
            assertEquals(1, store.recent("12345").size)
        }
    }
}
