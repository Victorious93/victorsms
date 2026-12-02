package com.victorious.sms.sms

import android.app.Activity
import com.victorious.comms.SqlDb
import com.victorious.comms.long
import com.victorious.comms.one
import com.victorious.comms.str

internal data class MmsReceipt(
    val key: String,
    val address: String,
    val simId: Int,
    val simLabel: String,
    val digest: String,
    val createdAt: Long,
    val result: Int?,
    val uncertain: Boolean,
) {
    fun status(now: Long = System.currentTimeMillis()): String = when {
        result == Activity.RESULT_OK -> "MMS submitted · Delivery unconfirmed"
        result != null -> "MMS failed (Android result $result)"
        uncertain || now - createdAt >= 120_000L -> "MMS outcome unknown · Check before resending"
        else -> "MMS sending"
    }
}

/** A send is claimed durably before Android is called. Never automatically re-dispatch a claimed key. */
internal class MmsSendStore(private val db: SqlDb) {
    init {
        db.exec("""CREATE TABLE IF NOT EXISTS mms_sends (
            request_key TEXT PRIMARY KEY NOT NULL, address TEXT NOT NULL, sim_id INTEGER NOT NULL,
            sim_label TEXT NOT NULL, digest TEXT NOT NULL, created_at INTEGER NOT NULL,
            result INTEGER, uncertain INTEGER NOT NULL DEFAULT 0
        )""")
        db.exec("CREATE INDEX IF NOT EXISTS mms_sends_address ON mms_sends(address, created_at)")
        // Added with the sent-MMS provider record; older journals gain the column in place.
        if (db.rows("PRAGMA table_info(mms_sends)").none { it["name"] == "provider_id" }) {
            db.exec("ALTER TABLE mms_sends ADD COLUMN provider_id INTEGER")
        }
    }

    /** The Telephony MMS row that mirrors this send, if VictorSMS wrote one. */
    fun providerId(key: String): Long? =
        db.one("SELECT provider_id FROM mms_sends WHERE request_key=?", key)?.get("provider_id")?.toLongOrNull()

    fun attachProvider(key: String, id: Long) {
        db.update("UPDATE mms_sends SET provider_id=? WHERE request_key=? AND provider_id IS NULL", id, key)
    }

    fun claim(key: String, address: String, sim: SmsSim, digest: String, now: Long): Pair<MmsReceipt, Boolean> = db.tx {
        val old = get(key)
        if (old != null) {
            require(old.address == address && old.simId == sim.id && old.digest == digest) {
                "This request belongs to a different MMS."
            }
            return@tx old to false
        }
        db.insert("INSERT INTO mms_sends(request_key,address,sim_id,sim_label,digest,created_at) VALUES(?,?,?,?,?,?)",
            key, address, sim.id, sim.label, digest, now)
        checkNotNull(get(key)) to true
    }

    fun get(key: String): MmsReceipt? = db.one("SELECT * FROM mms_sends WHERE request_key=?", key)?.let(::decode)

    fun recent(address: String): List<MmsReceipt> =
        db.rows("SELECT * FROM mms_sends WHERE address=? ORDER BY created_at DESC, request_key DESC LIMIT 20", address).map(::decode)

    fun markUnknown(key: String) {
        db.update("UPDATE mms_sends SET uncertain=1 WHERE request_key=? AND result IS NULL", key)
    }

    fun complete(key: String, result: Int): Boolean =
        db.update("UPDATE mms_sends SET result=? WHERE request_key=? AND result IS NULL", result, key) == 1

    private fun decode(row: com.victorious.comms.Row) = MmsReceipt(
        row.str("request_key"), row.str("address"), row.long("sim_id").toInt(), row.str("sim_label"),
        row.str("digest"), row.long("created_at"), row["result"]?.toIntOrNull(), row.long("uncertain") != 0L,
    )
}
