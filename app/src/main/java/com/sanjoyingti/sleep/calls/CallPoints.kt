package com.sanjoyingti.sleep.calls

/**
 * An entry of the phone's list of access points. Phones make calls over 4G and 5G through a connection of
 * their own, next to the one for internet, and this list says through which access point each of them goes.
 */
data class Point(
    val id: Long,
    val name: String,
    /** What the phone asks the network for. */
    val apn: String,
    /** What the entry is for, such as "default,supl". Nothing at all stands for everything. */
    val types: String,
    /** The kinds of mobile network it is for, as Android's number for them. 0 stands for all. */
    val networks: Long,
    /** Android's note on who has changed the entry. */
    val edited: Int,
) {
    private val uses: List<String> get() = types.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    val isForCalls: Boolean get() = uses.isEmpty() || "*" in uses || CALLS in uses

    /** Everything the entry is for, apart from calls. */
    val otherUses: List<String> get() = if (uses.isEmpty() || "*" in uses) EVERYTHING_ELSE else uses - CALLS

    val isClosed: Boolean get() = apn.endsWith(CallPoints.OFF)

    private companion object {
        const val CALLS = "ims"

        /** What Android takes an entry to be for that does not say. */
        val EVERYTHING_ELSE = listOf("default", "mms", "supl", "dun", "hipri", "fota", "cbs")
    }
}

/** A change to the list of access points. */
sealed interface PointChange {

    /** @property values column to new value. */
    data class Edit(val id: Long, val values: Map<String, Any>) : PointChange

    data class Add(val values: Map<String, Any>) : PointChange

    data class Drop(val id: Long) : PointChange
}

/**
 * Works out how to keep calls out of a SIM while its internet goes on: the access point for calls is given
 * a name that no network knows. Android then ends the connection for calls and does not get it back until the
 * entry is as it was. Nothing is switched off or removed, and the phone's own Reset to default undoes it too.
 */
object CallPoints {

    /** Added to the name of an access point. Whatever becomes of the app, this tells what was there before. */
    const val OFF = ".sleep-off"

    /** The name of the entry that the app adds when the list has none that is only for calls. */
    const val OWN_NAME = "Calls off"

    /** Only for a kind of network that never existed in India (eHRPD), so the phone does not even try. */
    private const val NOWHERE = 8192L

    /** @param network number of the operator, its first three digits being the country. */
    fun toClose(points: List<Point>, network: String): List<PointChange> {
        val open = points.filter { it.isForCalls && !it.isClosed }
        val (onlyCalls, shared) = open.partition { it.otherUses.isEmpty() }
        val changes = onlyCalls.map { PointChange.Edit(it.id, mapOf(APN to it.apn + OFF, NETWORKS to NOWHERE)) } +
            // Internet or emergency calls go through this one as well, so it stays and only stops being for calls.
            shared.map { PointChange.Edit(it.id, mapOf(TYPES to it.otherUses.joinToString(","))) }
        val hasClosed = onlyCalls.isNotEmpty() || points.any { it.isForCalls && it.isClosed }
        // Without any entry for calls, Android would make up one that works.
        return if (hasClosed) changes else listOf(own(network)) + changes
    }

    private fun own(network: String) = PointChange.Add(
        mapOf(
            "name" to OWN_NAME, APN to "ims$OFF", TYPES to "ims", NETWORKS to NOWHERE, "numeric" to network,
            "mcc" to network.take(3), "mnc" to network.drop(3), "protocol" to "IPV4V6", "roaming_protocol" to "IPV4V6",
            "carrier_enabled" to 1L,
        ),
    )

    /** @param before the entries as they were before the app closed them. */
    fun toOpen(points: List<Point>, before: List<Point>): List<PointChange> = points.mapNotNull { now ->
        val old = before.firstOrNull { cameFrom(now, it) }
        when {
            old != null -> PointChange.Edit(
                now.id,
                mapOf(APN to old.apn, TYPES to old.types, NETWORKS to old.networks, EDITED to old.edited.toLong()),
            )
            !now.isClosed -> null
            now.name == OWN_NAME -> PointChange.Drop(now.id)
            // The app has lost its notes, or was installed anew. An entry that names no kind of network is for all.
            else -> PointChange.Edit(now.id, mapOf(APN to now.apn.removeSuffix(OFF), NETWORKS to 0L))
        }
    }

    /** After a reset of the list, its numbers may belong to other entries, so the number alone does not do. */
    private fun cameFrom(now: Point, old: Point): Boolean = now.id == old.id && now.name == old.name && when {
        old.otherUses.isEmpty() -> now.apn == old.apn + OFF
        else -> now.apn == old.apn && now.isForCalls.not() && now.types == old.otherUses.joinToString(",")
    }

    // The words for Android's own tool "content"

    private const val LIST = "content://telephony/carriers"

    /** The entries for this SIM, by Android's number for it. */
    fun ofSim(subscription: Int): List<String> = query("$LIST/sim_apn_list/filtered/subId/$subscription")

    /** The entries for SIMs of this operator, for a phone that does not know the way above. */
    fun ofNetwork(network: String): List<String> = query(LIST) + listOf("--where", "numeric='$network'")

    /** Whatever the app may have changed. */
    fun changed(before: List<Point>): List<String> = query(LIST) +
        listOf("--where", listOf("apn LIKE '%$OFF'").plus(before.map { "_id=${it.id}" }).joinToString(" OR "))

    fun dropNamed(name: String): List<String> = listOf("content", "delete", "--uri", LIST, "--where", "name='$name'")

    private fun query(uri: String) = listOf("content", "query", "--uri", uri)

    fun PointChange.command(): List<String> = when (this) {
        is PointChange.Edit -> listOf("content", "update", "--uri", "$LIST/$id") + values.bound()
        is PointChange.Add -> listOf("content", "insert", "--uri", LIST) + values.bound()
        is PointChange.Drop -> listOf("content", "delete", "--uri", "$LIST/$id")
    }

    /**
     * The commands that do what [toOpen] says, for whoever runs them much later. Meanwhile the user may have reset
     * the list, so they only touch an entry that is still as it is now.
     */
    fun toOpenLater(points: List<Point>, before: List<Point>): List<List<String>> = toOpen(points, before).mapNotNull { change ->
        when (change) {
            is PointChange.Edit -> {
                val now = points.first { it.id == change.id }
                val same = "_id=${now.id} AND apn=${now.apn.quoted()} AND type=${now.types.quoted()}"
                listOf("content", "update", "--uri", LIST) + change.values.bound() + listOf("--where", same)
            }
            is PointChange.Drop -> dropNamed(OWN_NAME)
            is PointChange.Add -> null
        }
    }

    private fun String.quoted() = "'${replace("'", "''")}'"

    private fun Map<String, Any>.bound(): List<String> = flatMap { (column, value) ->
        listOf("--bind", if (value is Long) "$column:i:$value" else "$column:s:$value")
    }

    /** Reads what the tool prints: one line for each entry, with everything Android knows about it. */
    fun read(printed: String): List<Point> = printed.lineSequence().mapNotNull { line ->
        val values = ROW.matchEntire(line.trim())?.groupValues?.get(1)?.split(NEXT)
            ?.associate { it.substringBefore('=') to it.substringAfter('=').takeIf { text -> text != "NULL" }.orEmpty() }
            ?: return@mapNotNull null
        Point(
            id = values["_id"]?.toLongOrNull() ?: return@mapNotNull null,
            name = values["name"].orEmpty(),
            apn = values[APN].orEmpty(),
            types = values[TYPES].orEmpty(),
            networks = values[NETWORKS]?.toLongOrNull() ?: 0L,
            edited = values[EDITED]?.toIntOrNull() ?: 0,
        )
    }.toList()

    private val ROW = Regex("""Row: \d+ (.*)""")
    private val NEXT = Regex(""", (?=[a-z0-9_]+=)""")

    private const val APN = "apn"
    private const val TYPES = "type"
    private const val NETWORKS = "network_type_bitmask"
    private const val EDITED = "edited"
}
