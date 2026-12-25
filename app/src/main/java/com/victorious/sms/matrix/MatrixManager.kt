package com.victorious.sms.matrix

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.ClientBuilder
import org.matrix.rustcomponents.sdk.Membership
import org.matrix.rustcomponents.sdk.Room
import org.matrix.rustcomponents.sdk.SlidingSyncVersionBuilder
import org.matrix.rustcomponents.sdk.SqliteStoreBuilder
import org.matrix.rustcomponents.sdk.SyncService
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class RoomSummary(
    val accountId: String,
    val id: String,
    val name: String,
    val room: Room,
    val source: MessageSource = MessageSource.MATRIX,
    /** Time of the room's latest event in milliseconds, 0 when unknown. Used to order the inbox. */
    val lastActivityMs: Long = 0L,
    /** Unread messages the server counts for this room, and the "marked unread" flag. */
    val unreadCount: Int = 0,
    val markedUnread: Boolean = false,
)

private class Account(val id: String, val client: Client, val sync: SyncService, val poller: Job)

/**
 * Several Matrix accounts at once. Each has its own homeserver, encrypted session file and
 * SDK store directory. A login made by this version gives the store a random passphrase kept in the session
 * file; a store from an older login stays as it was (see [MatrixStoreMode]). Logout/remove affects one account only.
 */
class MatrixManager(private val context: Context) {
    private val registry = AccountRegistry(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val accounts = linkedMapOf<String, Account>()

    private val _accountIds = MutableStateFlow<List<String>>(emptyList())
    val accountIds: StateFlow<List<String>> = _accountIds
    private val _current = MutableStateFlow<String?>(null)
    val current: StateFlow<String?> = _current
    /** Rooms per account id. */
    private val _rooms = MutableStateFlow<Map<String, List<RoomSummary>>>(emptyMap())
    val rooms: StateFlow<Map<String, List<RoomSummary>>> = _rooms

    /** The chat open on screen ("account|room"), which never alerts. */
    @Volatile var openRoomKey: String? = null

    /** Unread counts seen at the last look, per account; null until the first look (no alert for an old backlog). */
    private val lastUnread = ConcurrentHashMap<String, Map<String, Int>>()

    private fun alertNewMessages(accountId: String, rooms: List<RoomSummary>) {
        val unread = rooms.map { it.toUnread() }
        val alerts = MatrixAlertRules.newArrivals(lastUnread[accountId], unread, openRoomKey)
        lastUnread[accountId] = MatrixAlertRules.counts(unread)
        alerts.forEach { a ->
            val key = "mx:" + a.accountId + ":" + a.roomId
            // Snoozed (7a) and muted (10a) rooms post no alert; their messages still count as unread.
            if (!com.victorious.sms.sms.SnoozeAlarms.isSnoozed(context, key) && !com.victorious.sms.sms.MutedChats.isMuted(context, key)) {
                runCatching { MatrixAlerts.post(context, a) }
            }
        }
    }

    /** Bridge badge per account|room, refreshed at most every [BRIDGE_TTL_MS]. */
    private val bridgeCache = ConcurrentHashMap<String, Pair<MessageSource, Long>>()

    private suspend fun bridgeSource(c: Client, accountId: String, r: Room, heroes: List<String>): MessageSource {
        val key = accountId + "|" + r.id()
        bridgeCache[key]?.let { (src, at) -> if (System.currentTimeMillis() - at < BRIDGE_TTL_MS) return src }
        val state = runCatching { bridgeStateContents(c, r.id()) }.getOrDefault(emptyList())
        val members = runCatching {
            val it = r.membersNoSync()
            it.nextChunk(it.len())?.map { m -> m.userId }.orEmpty()
        }.getOrDefault(emptyList())
        val src = BridgeDetector.resolve(state, members, heroes)
        bridgeCache[key] = src to System.currentTimeMillis()
        return src
    }

    /**
     * Reads m.bridge / uk.half-shot.bridge state (empty state key) via the client-server API, because the
     * FFI cannot build custom StateEventTypes. The access token goes only to the account's own homeserver
     * and is never logged.
     */
    private fun bridgeStateContents(c: Client, roomId: String): List<String> {
        val s = c.session()
        val room = URLEncoder.encode(roomId, "UTF-8")
        return BridgeDetector.STATE_EVENT_TYPES.mapNotNull { type ->
            val u = URL(s.homeserverUrl.trimEnd('/') + "/_matrix/client/v3/rooms/$room/state/" + URLEncoder.encode(type, "UTF-8") + "/")
            val h = u.openConnection() as HttpURLConnection
            try {
                h.connectTimeout = 5_000; h.readTimeout = 5_000
                h.setRequestProperty("Authorization", "Bearer " + s.accessToken)
                if (h.responseCode == 200) h.inputStream.bufferedReader().use { it.readText() } else null
            } finally { h.disconnect() }
        }
    }

    private fun dirs(key: String) =
        File(context.filesDir, "matrix/$key") to File(context.cacheDir, "matrix/$key")

    /** With [storePassphrase] the SDK store is encrypted; null opens a store created before passphrases (older login). */
    private fun builder(key: String, storePassphrase: String?): ClientBuilder {
        val (data, cache) = dirs(key)
        data.mkdirs(); cache.mkdirs()
        val b = ClientBuilder()
        if (storePassphrase != null) {
            b.sqliteStore(SqliteStoreBuilder(data.absolutePath, cache.absolutePath).passphrase(storePassphrase))
        } else {
            b.sessionPaths(data.absolutePath, cache.absolutePath)
        }
        return b
            .slidingSyncVersionBuilder(SlidingSyncVersionBuilder.DISCOVER_NATIVE)
            .userAgent("VictorSMS/0.1")
    }

    /** Adds (logs in) an account and makes it current. */
    suspend fun login(homeserver: String, user: String, password: String) {
        val tmpKey = "pending_" + UUID.randomUUID().toString().take(8)
        val passphrase = StoreProtection.newPassphrase()
        val c = builder(tmpKey, passphrase).serverNameOrHomeserverUrl(homeserver.trim()).build()
        c.login(user.trim(), password, "VictorSMS", null)
        val session = c.session()
        val id = session.userId
        val key = AccountRegistry.key(id)
        // Move the store to the final per-account directory: rebuild from the saved session.
        val store = SessionStore(context, key)
        store.clear()
        check(store.saveStorePassphrase(passphrase)) { "could not save the Matrix store key" }
        store.save(session)
        registry.add(id)
        registry.setCurrent(id)
        runCatching { c.close() }
        val (d, k) = dirs(tmpKey); val (fd, fk) = dirs(key)
        fd.deleteRecursively(); fk.deleteRecursively()
        d.renameTo(fd); k.renameTo(fk)
        restoreOne(id)
        publish()
    }

    /** Restores every stored account. Returns true if at least one is available. */
    suspend fun restoreAll(): Boolean {
        for (id in registry.ids()) if (id !in accounts) runCatching { restoreOne(id) }
        publish()
        return accounts.isNotEmpty()
    }

    private suspend fun restoreOne(id: String) {
        val key = AccountRegistry.key(id)
        val store = SessionStore(context, key)
        val s = store.load() ?: return
        val passphrase = store.storePassphrase()?.takeIf(StoreProtection::isUsable)
        val c = builder(key, passphrase).homeserverUrl(s.homeserverUrl).build()
        c.restoreSession(s)
        val svc = c.syncService().finish()
        svc.start()
        val job = scope.launch {
            while (isActive) {
                val list = c.rooms().filter { it.membership() == Membership.JOINED }
                    .map { r ->
                        val heroes = runCatching { r.heroes().map { h -> h.userId } }.getOrDefault(emptyList())
                        val activity = runCatching { RoomRecency.activityMs(r.latestEvent(), System.currentTimeMillis()) }
                            .getOrDefault(0L)
                        val info = runCatching { r.roomInfo() }.getOrNull()
                        RoomSummary(id, r.id(), r.displayName() ?: r.id(), r, bridgeSource(c, id, r, heroes), activity,
                            unreadCount = info?.numUnreadMessages?.toLong()?.coerceIn(0, 9_999)?.toInt() ?: 0,
                            markedUnread = info?.isMarkedUnread ?: false)
                    }
                    .sortedByRecency({ it.lastActivityMs }, { it.name })
                _rooms.value = _rooms.value + (id to list)
                alertNewMessages(id, list)
                delay(3000)
            }
        }
        accounts[id] = Account(id, c, svc, job)
    }

    private fun publish() {
        _accountIds.value = accounts.keys.toList()
        _current.value = registry.current()?.takeIf { it in accounts } ?: accounts.keys.firstOrNull()
    }

    /** How each stored account's SDK store is kept. Reads the session files only; opens no store. */
    fun storeModes(): Map<String, MatrixStoreMode> =
        registry.ids().associateWith { id -> StoreProtection.modeFor(SessionStore(context, AccountRegistry.key(id)).storePassphrase()) }

    fun switchTo(id: String) { registry.setCurrent(id); publish() }

    fun client(accountId: String?): Client? = accounts[accountId ?: _current.value]?.client

    /** Waits until sync has the room (a chat just created on the server), so it can be opened. False on timeout. */
    suspend fun awaitRoom(accountId: String, roomId: String, timeoutMs: Long = 10_000): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (runCatching { client(accountId)?.getRoom(roomId) }.getOrNull() != null) return true
            delay(500)
        }
        return false
    }

    /** Bridge-setup calls for one account, against its own homeserver only. Null when the account is not signed in. */
    fun bridgeSetupApi(accountId: String?): BridgeSetupApi? = runCatching {
        val s = client(accountId)?.session() ?: return null
        BridgeSetupApi(s.homeserverUrl, s.accessToken, s.userId)
    }.getOrNull()

    /** Logs out and removes the CURRENT account only. */
    suspend fun logoutCurrent() { _current.value?.let { remove(it) } }

    /** Logs out one account and deletes its session and store. Others are untouched. */
    suspend fun remove(id: String) {
        val a = accounts.remove(id)
        a?.poller?.cancel()
        runCatching { a?.sync?.stop() }
        runCatching { a?.client?.logout() }
        val key = AccountRegistry.key(id)
        SessionStore(context, key).clear()
        dirs(key).let { (d, c) -> d.deleteRecursively(); c.deleteRecursively() }
        registry.remove(id)
        lastUnread.remove(id)
        _rooms.value = _rooms.value - id
        publish()
    }

    companion object {
        private const val BRIDGE_TTL_MS = 10 * 60_000L
        @Volatile private var instance: MatrixManager? = null
        fun get(context: Context): MatrixManager =
            instance ?: synchronized(this) {
                instance ?: MatrixManager(context.applicationContext).also { instance = it }
            }
    }
}
