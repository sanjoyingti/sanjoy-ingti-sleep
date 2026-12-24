package com.sanjoyingti.sleep.calls

import com.sanjoyingti.sleep.calls.CallPoints.command

/** Runs one of the phone's own tools with more rights than an app has. The tests put a pretend phone here. */
fun interface Shell {
    /**
     * @return what the tool printed.
     * @throws Refused when it did not run.
     */
    suspend fun run(command: List<String>): String
}

/** The phone did not do what the app asked for. */
class Refused(message: String) : Exception(message)

/** Cuts the calls of a SIM while its internet goes on, and brings them back. */
class CallCut(private val shell: Shell) {

    /**
     * The gentle way: closes the access point for calls.
     *
     * @param before what was closed earlier and is still written down.
     * @param note is given how the entries were, before the first of them is changed.
     */
    suspend fun close(subscription: Int, network: String, before: List<Point>, note: (List<Point>) -> Unit) {
        val points = pointsOf(subscription, network)
        val changes = CallPoints.toClose(points, network)
        val touched = changes.filterIsInstance<PointChange.Edit>().map { it.id }.toSet()
        note(before.filterNot { it.id in touched } + points.filter { it.id in touched })
        changes.forEach { ask(it.command()) }
        if (CallPoints.toClose(pointsOf(subscription, network), network).isNotEmpty()) {
            throw Refused("The list of access points stayed as it was")
        }
    }

    suspend fun open(before: List<Point>) {
        CallPoints.toOpen(changedPoints(before), before).forEach { ask(it.command()) }
        if (CallPoints.toOpen(changedPoints(before), before).isNotEmpty()) {
            throw Refused("The list of access points stayed as it was")
        }
    }

    /** The commands for that, for when the app can't do it any more. */
    suspend fun openLater(before: List<Point>): List<List<String>> = CallPoints.toOpenLater(changedPoints(before), before)

    /** The entry of version 1.2 goes. Android takes another one for internet by itself. */
    suspend fun dropQuiet() {
        ask(CallPoints.dropNamed(AccessPoint.NAME))
    }

    private suspend fun changedPoints(before: List<Point>) = CallPoints.read(ask(CallPoints.changed(before)))

    private suspend fun pointsOf(subscription: Int, network: String): List<Point> {
        val own = runCatching { CallPoints.read(ask(CallPoints.ofSim(subscription))) }
        if (own.getOrNull().isNullOrEmpty()) {
            val same = CallPoints.read(ask(CallPoints.ofNetwork(network)))
            if (same.isNotEmpty()) return same
        }
        return own.getOrThrow().ifEmpty { throw Refused("The phone lists no access points for $network") }
    }

    /**
     * The stronger way: takes the phone's service for calls away from Android. That lasts until it is given
     * back or the phone restarts.
     */
    suspend fun unbind(slot: Int) = service(slot, "set-ims-service", "-s", "$slot", "-c", "-f", "0,1", "none")

    suspend fun bind(slot: Int) = service(slot, "clear-ims-service-override", "-s", "$slot")

    fun bindLater(slot: Int): List<List<String>> = listOf(listOf("cmd", "phone", "ims", "clear-ims-service-override", "-s", "$slot"))

    private suspend fun service(slot: Int, vararg words: String) {
        val answer = ask(listOf("cmd", "phone", "ims", *words))
        if (answer.trim() != "true") throw Refused(answer.ifBlank { "No answer for SIM ${slot + 1}" })
    }

    private suspend fun ask(command: List<String>): String {
        val answer = shell.run(command)
        // The tools report most mistakes as text and still end as if all was well.
        val lines = answer.lineSequence().map { it.trim() }
        val mistake = lines.firstOrNull { "Exception" in it } ?: lines.firstOrNull { it.startsWith("[ERROR]") }
        if (mistake != null) throw Refused(mistake)
        return answer
    }

    /** What matters about the phone for whoever repairs the app. Names and numbers of people are not in it. */
    suspend fun report(subscription: Int?, slot: Int?, network: String): String {
        suspend fun answer(vararg command: String) =
            runCatching { shell.run(command.toList()).trim() }.getOrElse { "${it.message}" }

        val points = subscription?.let { runCatching { shell.run(CallPoints.ofSim(it)) }.getOrElse { e -> "${e.message}" } }
            ?: runCatching { shell.run(CallPoints.ofNetwork(network)) }.getOrElse { "${it.message}" }
        val service = slot?.let {
            answer("cmd", "phone", "ims", "get-ims-service", "-s", "$it", "-c") + ", " +
                answer("cmd", "phone", "ims", "get-ims-service", "-s", "$it", "-d")
        }
        val log = answer("logcat", "-b", "radio", "-d", "-t", "3000").lineSequence()
            .filter { line -> LOG.containsMatchIn(line) && "ims" in line.lowercase() }.toList().takeLast(25)
        return buildList {
            CallPoints.read(points).ifEmpty { null }?.forEach { add("$it") } ?: add(points.take(400))
            add("Service $service")
            addAll(log.map { it.take(300) })
        }.joinToString("\n") { it.replace(LONG_NUMBER, "#") }
    }

    private companion object {
        val LOG = Regex(" (DNC|DPM|DN|DRM)-")

        /** Longer than the number of an operator: that could be a phone or a SIM. */
        val LONG_NUMBER = Regex("""\d{8,}""")
    }
}
