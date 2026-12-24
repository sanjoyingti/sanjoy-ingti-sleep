package com.sanjoyingti.sleep

import com.sanjoyingti.sleep.calls.CallCut
import com.sanjoyingti.sleep.calls.CallPoints
import com.sanjoyingti.sleep.calls.Point
import com.sanjoyingti.sleep.calls.Refused
import com.sanjoyingti.sleep.calls.Shell
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cutting the calls of a SIM on a pretend phone that keeps a list of access points the way Android does. */
class CallCutTest {

    private class PretendPhone(vararg rows: Map<String, String>) : Shell {
        val rows = rows.map { it.toMutableMap() }.toMutableList()
        var simListWorks = true
        var mayChange = true
        var service = "com.sec.imsservice"
        val ran = mutableListOf<List<String>>()

        override suspend fun run(command: List<String>): String {
            ran += command
            return if (command[0] == "content") content(command.drop(1)) else ims(command)
        }

        private fun content(words: List<String>): String {
            fun all(key: String) = words.indices.filter { words[it] == key }.map { words[it + 1] }
            val uri = all("--uri").single()
            val where = all("--where").firstOrNull()
            val values = all("--bind").associate {
                val (column, kind, value) = it.split(":", limit = 3)
                if (kind == "i") value.toInt()
                column to value
            }
            val asksForSim = "/sim_apn_list/" in uri
            if (asksForSim && !simListWorks) return "Error while accessing provider:telephony\njava.lang.UnsupportedOperationException: no"
            val number = uri.substringAfterLast('/').toIntOrNull()?.toString()?.takeUnless { asksForSim }
            val hit = rows.filter { row ->
                (number == null || row["_id"] == number) &&
                    (!asksForSim || row["numeric"] == JIO) &&
                    (where == null || matches(row, where))
            }
            if (words[0] != "query" && !mayChange) {
                return "Error while accessing provider:telephony\njava.lang.SecurityException: No permission to access APN settings\n\tat x"
            }
            when (words[0]) {
                "query" -> return if (hit.isEmpty()) "No result found.\n" else hit.withIndex().joinToString("\n") { (i, row) ->
                    "Row: $i " + row.entries.joinToString(", ") { "${it.key}=${it.value}" }
                }
                "update" -> hit.forEach { it.putAll(mapOf("edited" to "4") + values) }
                "insert" -> rows += (mapOf("_id" to "${rows.maxOf { it.getValue("_id").toInt() } + 1}", "edited" to "4") + values)
                    .toMutableMap()
                "delete" -> rows.removeAll(hit)
            }
            return ""
        }

        private fun matches(row: Map<String, String>, where: String) = where.split(" OR ").any { either ->
            either.split(" AND ").all { part ->
                when {
                    " LIKE " in part -> row.getValue(part.substringBefore(" ")).endsWith(part.substringAfter("'%").dropLast(1))
                    else -> row.getValue(part.substringBefore('=')) == part.substringAfter('=').trim('\'')
                }
            }
        }

        private fun ims(words: List<String>): String = when (words[3]) {
            "set-ims-service" -> "true\n".also { service = words.last() }
            "clear-ims-service-override" -> "true\n".also { service = "com.sec.imsservice" }
            else -> "$service\n"
        }

        /** What Android would use for calls, or null when it finds nothing that fits. */
        fun wayForCalls(): String? {
            val able = rows.filter { it["numeric"] == JIO }.filter { row ->
                val types = row.getValue("type").split(',').filter { it.isNotEmpty() }
                types.isEmpty() || "ims" in types || "*" in types
            }
            // Android makes up an entry when none is for calls.
            if (able.isEmpty()) return "ims"
            return able.firstOrNull { it.getValue("network_type_bitmask") != "8192" }?.getValue("apn")
        }

        fun wayForInternet(): String? = rows.filter { it["numeric"] == JIO }.firstOrNull { row ->
            val types = row.getValue("type").split(',').filter { it.isNotEmpty() }
            (types.isEmpty() || "default" in types || "*" in types) && row["network_type_bitmask"] == "0"
        }?.getValue("apn")
    }

    private fun row(id: Int, name: String, apn: String, type: String, numeric: String = JIO, edited: Int = 0) = mapOf(
        "_id" to "$id", "name" to name, "numeric" to numeric, "mcc" to numeric.take(3), "mnc" to numeric.drop(3),
        "apn" to apn, "user" to "NULL", "server" to "", "type" to type, "current" to "1", "protocol" to "IPV4V6",
        "carrier_enabled" to "1", "network_type_bitmask" to "0", "edited" to "$edited", "mvno_type" to "",
    )

    private val airtel = row(9, "IMS", "ims", "ims", numeric = "40410")

    private fun closeAndOpen(phone: PretendPhone, whileClosed: (List<Point>) -> Unit = {}) = runBlocking {
        val before = phone.rows.map { it.toMap() }
        var noted = emptyList<Point>()
        val cut = CallCut(phone)
        cut.close(3, JIO, emptyList()) { noted = it }
        assertEquals("calls find no way", null, phone.wayForCalls())
        assertEquals("internet goes on", "jionet", phone.wayForInternet())
        whileClosed(noted)

        // The app is uninstalled, and its helper does what it was told for that case.
        val whenClosed = phone.rows.map { it.toMutableMap() }
        val last = cut.openLater(noted)
        last.forEach { phone.run(it) }
        assertEquals("everything is as before for someone who has uninstalled the app", before, phone.rows.map { it.toMap() })
        // By then, the user has reset the list by hand.
        val reset = phone.rows.map { it.toMap() }
        last.forEach { phone.run(it) }
        assertEquals("what is right already stays", reset, phone.rows.map { it.toMap() })
        phone.rows.clear()
        phone.rows += whenClosed

        cut.open(noted)
        assertEquals("everything is as before", before, phone.rows.map { it.toMap() })
        assertEquals("ims", phone.wayForCalls())
    }

    @Test
    fun `a list like that of Jio`() {
        val phone = PretendPhone(row(4, "Jio 4G", "jionet", "default,supl"), row(5, "JIO IMS, India", "ims", "ims"), airtel)
        closeAndOpen(phone) { noted ->
            assertEquals(listOf(5L), noted.map { it.id })
            assertEquals("ims.sleep-off", phone.rows[1]["apn"])
            assertEquals("the other SIM is left alone", "ims", phone.rows[2]["apn"])
        }
    }

    @Test
    fun `an entry that is for emergency calls too goes on with those`() {
        val phone = PretendPhone(row(4, "Jio 4G", "jionet", "default"), row(5, "Jio IMS", "ims", "ims,emergency,xcap"), airtel)
        closeAndOpen(phone) { assertEquals("emergency,xcap", phone.rows.first { it["_id"] == "5" }["type"]) }
    }

    @Test
    fun `one entry for everything keeps the internet`() {
        for (types in listOf("", "*", "NULL")) {
            val phone = PretendPhone(row(4, "Jio", "jionet", types), airtel)
            runBlocking {
                var noted = emptyList<Point>()
                CallCut(phone).close(3, JIO, emptyList()) { noted = it }
                assertEquals(null, phone.wayForCalls())
                assertEquals("jionet", phone.wayForInternet())
                assertEquals("default,mms,supl,dun,hipri,fota,cbs", phone.rows[0]["type"])
                CallCut(phone).open(noted)
                assertEquals(2, phone.rows.size)
                assertEquals("jionet", phone.wayForCalls())
            }
        }
    }

    @Test
    fun `a list without any entry for calls gets a closed one, or Android would make up its own`() {
        val phone = PretendPhone(row(4, "Jio 4G", "jionet", "default,supl"), airtel)
        assertEquals("ims", phone.wayForCalls())
        closeAndOpen(phone) { noted ->
            assertTrue(noted.isEmpty())
            val own = phone.rows.last()
            assertEquals(listOf("405", "857", JIO, "ims"), listOf("mcc", "mnc", "numeric", "type").map(own::get))
        }
    }

    @Test
    fun `closing twice keeps the notes of the first time`() = runBlocking {
        val phone = PretendPhone(row(4, "Jio 4G", "jionet", "default"), row(5, "Jio IMS", "ims", "ims"))
        var noted = emptyList<Point>()
        val cut = CallCut(phone)
        cut.close(3, JIO, noted) { noted = it }
        val first = noted
        cut.close(3, JIO, noted) { noted = it }
        assertEquals(first, noted)
        assertEquals("ims.sleep-off", phone.rows[1]["apn"])
    }

    @Test
    fun `after a reset by the user nothing else is touched`() = runBlocking {
        val phone = PretendPhone(row(4, "Jio 4G", "jionet", "default"), row(5, "Jio IMS", "ims", "ims"))
        var noted = emptyList<Point>()
        val cut = CallCut(phone)
        cut.close(3, JIO, noted) { noted = it }
        // The reset fills the list anew, and the numbers now belong to other entries.
        phone.rows.clear()
        phone.rows += row(5, "Vodafone", "portalnmms", "default", numeric = "40411").toMutableMap()
        phone.rows += row(6, "Jio IMS", "ims", "ims").toMutableMap()
        val reset = phone.rows.map { it.toMap() }
        cut.open(noted)
        assertEquals(reset, phone.rows.map { it.toMap() })
    }

    @Test
    fun `it finds its own traces without notes`() = runBlocking {
        val phone = PretendPhone(row(4, "Jio 4G", "jionet", "default"), row(5, "Jio IMS", "ims", "ims"))
        val cut = CallCut(phone)
        cut.close(3, JIO, emptyList()) {}
        cut.open(emptyList())
        assertEquals("ims", phone.wayForCalls())
        assertEquals("0", phone.rows[1]["network_type_bitmask"])
    }

    @Test
    fun `a phone that does not know the list of a SIM is asked by the operator's number`() {
        val phone = PretendPhone(row(4, "Jio 4G", "jionet", "default"), row(5, "Jio IMS", "ims", "ims"), airtel)
        phone.simListWorks = false
        closeAndOpen(phone)
    }

    @Test
    fun `a refusal is passed on in the phone's own words`() {
        val phone = PretendPhone(row(4, "Jio 4G", "jionet", "default"), row(5, "Jio IMS", "ims", "ims"))
        phone.mayChange = false
        val refused = assertThrows(Refused::class.java) { runBlocking { CallCut(phone).close(3, JIO, emptyList()) {} } }
        assertEquals("java.lang.SecurityException: No permission to access APN settings", refused.message)
        assertEquals("ims", phone.wayForCalls())
    }

    @Test
    fun `the access point of version 1_2 goes without pressing anything`() = runBlocking {
        val phone = PretendPhone(row(4, "Jio 4G", "jionet", "default"), row(12, "Quiet", "jionet", "default,supl,ims"))
        CallCut(phone).dropQuiet()
        assertEquals(listOf("Jio 4G"), phone.rows.map { it["name"] })
    }

    @Test
    fun `the stronger way takes the service away and gives it back`() = runBlocking {
        val phone = PretendPhone()
        val cut = CallCut(phone)
        cut.unbind(1)
        assertEquals("none", phone.service)
        assertEquals(listOf("cmd", "phone", "ims", "set-ims-service", "-s", "1", "-c", "-f", "0,1", "none"), phone.ran.last())
        cut.bind(1)
        assertEquals("com.sec.imsservice", phone.service)
    }

    @Test
    fun `the report has no phone or SIM numbers in it`() = runBlocking {
        val phone = Shell { command ->
            when (command[0]) {
                "content" -> "Row: 0 _id=5, name=Jio IMS, numeric=405857, apn=ims, user=919876543210, type=ims, edited=0"
                "logcat" -> "12-23 13:11 1 1 D DNC-0   : ims for 405857012345678\n12-23 13:11 1 1 D RILJ : ims 919876543210"
                else -> "com.sec.imsservice"
            }
        }
        val report = CallCut(phone).report(3, 0, JIO)
        assertTrue(report, "apn=ims" in report && "com.sec.imsservice" in report && "DNC-0" in report)
        assertFalse(report, Regex("""\d{8,}""").containsMatchIn(report))
        assertFalse(report, "RILJ" in report)
    }

    @Test
    fun `it reads what Android's tool prints`() {
        val printed = "Row: 0 _id=23, name=Jio 4G, numeric=405857, apn=jionet, type=default,supl, network_type_bitmask=0, edited=0\n" +
            "Row: 1 _id=24, name=JIO, IMS, numeric=405857, apn=ims, type=NULL, network_type_bitmask=524288, edited=4\n"
        val points = CallPoints.read(printed)
        assertEquals(Point(23, "Jio 4G", "jionet", "default,supl", 0, 0), points[0])
        assertEquals(Point(24, "JIO, IMS", "ims", "", 524288, 4), points[1])
        assertEquals(emptyList<Point>(), CallPoints.read("No result found.\n"))
    }

    private companion object {
        const val JIO = "405857"
    }
}
