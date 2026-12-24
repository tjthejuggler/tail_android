package com.example.tail.data.debug

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Which machine runs a dev job. The laptop, with the user's own checkout —
 * or the always-on server, with a clone of the project that follows a
 * branch of its remote (`dev_host.py` on the bridge). The same bridge code
 * runs on both; each has its own projects, its own job history.
 *
 * A job lives on one of them, and so does every request about it — a
 * follow-up, a cancel, an approval. New work is offered to the laptop
 * first: it is where the user works, and it builds in a fraction of the
 * server's time. The server takes what the laptop cannot take — it is off,
 * or it refuses — when the user wants that (Settings → "Use the server as
 * a backup").
 */
enum class DevHost(val key: String) {
    LAPTOP("laptop"),
    SERVER("server");

    /** As a person reads it at the start of a sentence. */
    val title: String get() = key.replaceFirstChar { it.uppercase() }

    companion object {
        /** Data from before there was a server carries no host: it was the laptop's. */
        fun of(key: String?): DevHost = entries.firstOrNull { it.key == key } ?: LAPTOP
    }
}

/** What the phone knows right now about its way to a machine that runs jobs. */
sealed class DevConnection {
    object Unknown : DevConnection()

    data class Reachable(val at: Long) : DevConnection()

    data class Unreachable(val reason: String, val at: Long) : DevConnection()

    /** The token is wrong (401/403): nothing will go through until Settings is fixed. */
    data class NoAccess(val detail: String, val at: Long) : DevConnection()
}

/** When a host last answered, whatever it said; 0 for one that never did. */
private val DevConnection.answeredAt: Long
    get() = when (this) {
        is DevConnection.Reachable -> at
        is DevConnection.Unreachable -> at
        is DevConnection.NoAccess -> at
        DevConnection.Unknown -> 0L
    }

/**
 * The machines that run jobs, as [DevRepository] talks to them: which one
 * to ask for what, and what each last said. Pure bookkeeping over the two
 * [DevApi]s — no request is made here.
 *
 * The laptop leads. The server is its backup only where the user wants
 * that ([serverAsBackup]) and Settings has it; nothing is lost where it is
 * not set up, since it is then not asked at all. A server that has never
 * answered is still tried, after the laptop, for new work: it is the one
 * the user asked for.
 */
class DevHosts(
    private val laptop: DevApi,
    private val server: DevApi?,
    private val cache: DevCache,
    private val serverAsBackup: () -> Boolean,
    private val now: () -> Long
) {
    private val _connections = MutableStateFlow<Map<DevHost, DevConnection>>(emptyMap())

    /** What each host last said, for whatever is about a job on that host. */
    val connections: StateFlow<Map<DevHost, DevConnection>> = _connections.asStateFlow()

    /** Whether work can get through at all: some host that takes it is answering. */
    private val _connection = MutableStateFlow<DevConnection>(DevConnection.Unknown)
    val connection: StateFlow<DevConnection> = _connection.asStateFlow()

    /** Whether [host] last answered — the question to ask before a request that only it can take. */
    fun reachable(host: DevHost): Boolean = _connections.value[host] is DevConnection.Reachable

    /** The bridge of [host]: the server's, or the laptop's for the laptop — and wherever there is no server. */
    fun api(host: DevHost): DevApi = if (host == DevHost.SERVER) server ?: laptop else laptop

    /** The hosts new work for [project] is offered to, first choice first. */
    suspend fun submitOrder(project: String): List<DevHost> {
        val server = server ?: return listOf(DevHost.LAPTOP)
        return devSubmitOrder(project, cache.viewOf(DevHost.LAPTOP), server.configured(),
                              cache.viewOf(DevHost.SERVER), serverAsBackup())
    }

    /** The hosts that can be asked at all: the laptop always; the server when Settings has it. */
    suspend fun withServer(): List<DevHost> {
        val server = server ?: return listOf(DevHost.LAPTOP)
        return if (server.configured()) listOf(DevHost.LAPTOP, DevHost.SERVER) else listOf(DevHost.LAPTOP)
    }

    /**
     * The hosts to read [project]'s history from. The laptop is always
     * asked, as it always was; the server once it has said it has the
     * project — and until it has said anything at all.
     */
    suspend fun listing(project: String): List<DevHost> =
        withServer().filter { it == DevHost.LAPTOP || cache.viewOf(it).let { view -> view == null || view.project(project) != null } }

    /** The hosts that listed [project] the last time they answered; the laptop when none did. */
    suspend fun listingByName(project: String?): List<DevHost> =
        withServer().filter { cache.viewOf(it)?.project(project) != null }.ifEmpty { listOf(DevHost.LAPTOP) }

    /** The hosts that have [packageName] linked to a project; the laptop when none does. */
    fun linkedTo(packageName: String): List<DevHost> =
        DevHost.entries.filter { cache.viewOf(it)?.projectFor(packageName) != null }
            .ifEmpty { listOf(DevHost.LAPTOP) }

    /** Records what [host] just said, and what that means for getting through. */
    fun note(reply: DevReply<String>, host: DevHost = DevHost.LAPTOP) {
        val at = now()
        _connections.update { it + (host to when (reply) {
            is DevReply.Ok -> DevConnection.Reachable(at)
            is DevReply.Unreachable -> DevConnection.Unreachable(reply.reason, at)
            is DevReply.Refused ->
                if (reply.status == 401 || reply.status == 403) DevConnection.NoAccess(reply.detail, at)
                else DevConnection.Reachable(at)
        }) }
        _connection.value = devOverallConnection(_connections.value, serverAsBackup())
    }
}

/**
 * The hosts new work for a project is offered to, first choice first: the
 * laptop, then the server as its backup. A host is left out when what it
 * last said about its projects rules the project out — until it has said
 * anything, it may have it. The server is in only when it is set up and
 * the user wants it used. The laptop is never dropped for an unknown: when
 * neither is known to have the project, it is asked, and it says why not.
 */
internal fun devSubmitOrder(
    project: String,
    laptopView: DevProjectsView?,
    serverConfigured: Boolean,
    serverView: DevProjectsView?,
    serverAsBackup: Boolean
): List<DevHost> {
    fun mayHave(view: DevProjectsView?) = view == null || view.project(project) != null
    val server = serverAsBackup && serverConfigured && mayHave(serverView)
    return when {
        server && mayHave(laptopView) -> listOf(DevHost.LAPTOP, DevHost.SERVER)
        server -> listOf(DevHost.SERVER)          // the laptop said the project is not its own
        else -> listOf(DevHost.LAPTOP)
    }
}

/**
 * What the phone knows right now about its way to the machines that run
 * jobs, read from what each of them last said. With the server as the
 * backup, one reachable of the two is enough — work finds it; a wrong
 * token matters more than silence, since nothing goes through until
 * Settings is fixed; and when every host is silent, every reason is kept.
 */
internal fun devOverallConnection(connections: Map<DevHost, DevConnection>, serverAsBackup: Boolean): DevConnection {
    val order = if (serverAsBackup) listOf(DevHost.LAPTOP, DevHost.SERVER) else listOf(DevHost.LAPTOP)
    val known = order.mapNotNull { connections[it] }
    val at = known.maxOfOrNull { it.answeredAt } ?: 0L
    val silence = known.filterIsInstance<DevConnection.Unreachable>()
    return when {
        known.any { it is DevConnection.Reachable } -> DevConnection.Reachable(at)
        known.any { it is DevConnection.NoAccess } -> known.first { it is DevConnection.NoAccess }
        silence.size == 1 -> silence[0]
        silence.isNotEmpty() -> DevConnection.Unreachable(silence.joinToString("; ") { it.reason }, at)
        else -> DevConnection.Unknown
    }
}
