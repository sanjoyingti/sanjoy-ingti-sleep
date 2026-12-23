package com.sanjoyingti.sleep.calls

import com.sanjoyingti.sleep.calls.AccessPoint.Companion.JIO_INTERNET
import com.sanjoyingti.sleep.calls.AccessPoint.Companion.NAME

interface AccessPointPhone : Phone {
    /** What the pages for access points show, or null while none of them is on the screen. */
    fun accessPointPage(): AccessPointPage?

    /**
     * The list is about to be changed, so from now on something may have to be put right again.
     *
     * @param selected the entry that was selected until then. Empty when there was none.
     */
    fun touching(selected: String)

    /** Another entry is about to be selected, which the SIM only goes by when it connects anew. */
    fun selecting()
}

/**
 * Works its way through the phone's pages for access points: looks at what is on the screen, presses the
 * one thing that comes next, and looks again. It does not rely on a press having worked, and it presses
 * nothing on a page that it does not know.
 *
 * To be used once.
 *
 * @param slot the SIM whose access points are meant.
 * @param labels slot to everything a SIM may be called on the page.
 * @param network the numbers of the network, for a phone that does not fill them in by itself.
 */
class AccessPointPresser(
    private val phone: AccessPointPhone,
    private val slot: Int,
    private val labels: Map<Int, Set<String>>,
    private val network: Map<String, String> = emptyMap(),
) {

    private sealed interface Next {
        /** The page is still changing, or it is none that this has to do with. */
        data object Wait : Next

        data object Done : Next

        class Stop(val why: Why, val at: String) : Next

        /** @property name the same name again means that nothing has come of it yet. */
        class Act(val name: String, val act: (asFinger: Boolean) -> Unit) : Next
    }

    private var now = 0L

    /** Fields that were seen with the right value. */
    private val right = mutableSetOf<String>()

    /** The field whose question was opened last, and when it was answered. */
    private var asked: String? = null
    private var answeredAt = LONG_AGO
    private val timesAsked = mutableMapOf<String, Int>()

    private var savedAt = LONG_AGO
    private val isSaved: Boolean get() = savedAt != LONG_AGO

    /** The entry that was selected when the list of the right SIM was seen for the first time, or null until then. */
    private var selected: String? = null

    private val listSearch = Search(times = 1)
    private val listSearchAfterSaving = Search(times = 1)
    private val formSearch = Search(times = 2)

    /** Since when the list has been there without any sign of the right SIM. */
    private var strangeSince: Long? = null

    /** When the entry was deleted, or the list reset. */
    private var removedAt = LONG_AGO
    private var timesRemoved = 0
    private var wantsReset = false
    private var cannotDelete = false

    /**
     * Makes this entry if it is not there, and selects it.
     *
     * @return null once it is selected.
     */
    suspend fun use(point: AccessPoint): Trouble? = work { page ->
        onForm(page, point) ?: onList(page) { entries ->
            val ours = entries.firstOrNull { it.name == point.name }
            when {
                ours == null && isSaved -> when {
                    now - savedAt < SHOWS_UP_WITHIN -> Next.Wait
                    else -> listSearchAfterSaving.goOn(page) ?: Next.Stop(Why.STUCK, "save")
                }
                ours == null -> listSearch.goOn(page)
                    ?: page.add?.let { press("add", it) { phone.touching(selected.orEmpty()) } }
                    ?: Next.Wait
                // One that was there before may be wrong, so it is looked through as well.
                !isSaved -> press("open ${point.name}", ours.opener) { phone.touching(selected.orEmpty()) }
                ours.isOn -> Next.Done
                else -> press("select ${point.name}", ours.button) { phone.selecting() }
            }
        }
    }

    /**
     * Selects the entry that was there before and deletes this one, or makes it harmless.
     *
     * @param before the name of the entry that was selected before, if it is known.
     * @return null once that is done.
     */
    suspend fun drop(point: AccessPoint, before: String): Trouble? = work { page ->
        (if (cannotDelete) onForm(page, AccessPoint.HARMLESS) else onFormToDelete(page, point)) ?: onList(page) { entries ->
            val ours = entries.firstOrNull { it.name == point.name }
            val others = entries.filter { it.name != point.name }
            when {
                now - removedAt < SETTLES_WITHIN -> Next.Wait
                // It has swallowed the phone's own entry. That one comes back when the list is reset, and
                // since there are no others, nothing is lost by that.
                others.isEmpty() -> page.menu?.let { press("menu of the list", it) { wantsReset = true } } ?: Next.Wait
                others.none { it.isOn } -> {
                    val old = others.firstOrNull { it.name == before }
                        ?: others.firstOrNull { it.mentions(JIO_INTERNET) }
                        ?: others.first()
                    press("select ${old.name}", old.button) { phone.selecting() }
                }
                ours != null && !isSaved -> press("open ${point.name}", ours.opener)
                else -> Next.Done
            }
        }
    }

    /** Fills in the form and saves it. Null while neither the form nor anything that belongs to it is there. */
    private fun onForm(page: AccessPointPage, point: AccessPoint): Next? {
        page.question?.let { question ->
            val field = question.field ?: asked
            val text = point.fields[field] ?: network[field] ?: return back("a question about $field")
            if (question.input.text.orEmpty() != text) {
                return Next.Act("write $field") { question.input.hands.write(text) }
            }
            return question.ok?.let { ok -> press("OK for $field", ok) { answeredAt = now } } ?: Next.Wait
        }
        if (page.isForm) return fill(page, point)

        val choice = asked?.takeIf(page::asks)?.let { point.fields[it] }
        if (choice != null) {
            val item = page.choice { same(it, choice) } ?: return Next.Wait
            return press("choose $choice", item) { answeredAt = now }
        }

        if (page.isFormMenu) {
            val item = page.save?.takeIf { right.containsAll(point.fields.keys) } ?: return back("the menu")
            return press("save", item) { savedAt = now }
        }
        if (isSaved && page.yes != null && page.entries.isEmpty()) return Next.Stop(Why.REFUSED, page.notice.take(200))
        return null
    }

    private fun fill(page: AccessPointPage, point: AccessPoint): Next {
        // It takes a moment until a saved form is gone, and until an answer shows on the form.
        if (now - savedAt < SETTLES_WITHIN) return Next.Wait
        for ((field, wanted) in point.fields + network) {
            val value = page.value(field) ?: continue
            if (if (field in network) value.isNotEmpty() else same(value, wanted)) {
                right += field
                continue
            }
            right -= field
            if (field == asked && now - answeredAt < SETTLES_WITHIN) return Next.Wait
            if (timesAsked.getOrDefault(field, 0) >= MOST_TRIES) return Next.Stop(Why.STUCK, field)
            return press("open $field", page.title(field)!!) {
                asked = field
                timesAsked.merge(field, 1, Int::plus)
            }
        }
        val missing = point.fields.keys.firstOrNull { it !in right }
        if (missing != null) return formSearch.goOn(page) ?: Next.Stop(Why.STUCK, missing)

        page.save?.let { return press("save", it) { savedAt = now } }
        return page.menu?.let { press("menu of the form", it) } ?: Next.Wait
    }

    /** Deletes the entry whose form is open. Null while neither the form nor anything that belongs to it is there. */
    private fun onFormToDelete(page: AccessPointPage, point: AccessPoint): Next? {
        if (page.question != null) return back("a question")
        if (page.isForm) {
            val name = page.value(NAME)
            if (name == null) return page.above?.let { formSearch.scroll(page, it, down = false) } ?: Next.Wait
            if (name != point.name) return back("the form of another entry")
            if (now - removedAt < SETTLES_WITHIN) return Next.Wait
            if (timesRemoved < 2) {
                page.delete?.let { return remove("delete", it) }
                page.menu?.let { return press("menu of the form", it) }
            }
            cannotDelete = true
            return Next.Wait
        }
        if (page.entries.isNotEmpty()) return null
        val removing = removedAt != LONG_AGO
        page.yes?.let { return if (removing) press("yes", it) { removedAt = now } else back("a question") }
        page.reset?.takeIf { wantsReset }?.let { return remove("reset", it) }
        page.delete?.let { return remove("delete", it) }
        if (!page.isFormMenu) return null
        cannotDelete = true
        return back("the menu")
    }

    /** Finds the way to the list of the right SIM, and leaves the rest to [then]. */
    private fun onList(page: AccessPointPage, then: (List<AccessPointPage.Entry>) -> Next): Next {
        page.wayIn?.let { return press("way in", it) }
        val entries = page.entries
        if (entries.isEmpty()) return Next.Wait

        page.tab(slot, labels)?.let { tab -> if (!tab.selected) return press("tab", tab) }

        if (selected == null) {
            val others = entries.filter { it.name != AccessPoint.QUIET.name }
            if (others.isNotEmpty() && others.none { it.mentions("jio") }) {
                val since = strangeSince ?: now.also { strangeSince = it }
                if (now - since > SHOWS_UP_WITHIN) return Next.Stop(Why.OTHER_SIM, "")
                // It may have been left further down.
                return page.above?.let { listSearch.scroll(page, it, down = false) } ?: Next.Wait
            }
            selected = entries.firstOrNull { it.isOn }?.name.orEmpty()
        }
        return then(entries)
    }

    /** The same thing, no matter if it is written "IPv4/IPv6" or "IPV4V6". */
    private fun same(one: String, other: String): Boolean {
        fun String.plain() = lowercase().replace(" ", "").replace("ipv4v6", "ipv4/ipv6")
        return one.plain() == other.plain()
    }

    private fun remove(name: String, piece: Piece) = press(name, piece) {
        removedAt = now
        timesRemoved++
    }

    /** @param first what to note down right before the press. */
    private fun press(name: String, piece: Piece, first: () -> Unit = {}) = Next.Act(name) { asFinger ->
        first()
        when {
            asFinger -> piece.press.now(asFinger = true)
            piece.clickable || piece.isSwitch -> piece.press.now(asFinger = false)
            else -> piece.hands.pressRow()
        }
    }

    /**
     * Goes through a list or form that is longer than the screen, down to its end.
     *
     * @param times how often to go through it. From the second time on it starts from the top.
     */
    private inner class Search(private val times: Int) {
        private var goingUp = false
        private var timesThrough = 0
        private var isOver = false

        /** Where the page stood before the last scroll, and when that was. */
        private var before: Int? = null
        private var scrolledAt = LONG_AGO

        /** Null when everything was seen. */
        fun goOn(page: AccessPointPage): Next? {
            if (isOver) return null
            if (page.position == before) {
                if (now - scrolledAt < SCROLLS_WITHIN) return Next.Wait
                // Some lists offer to scroll and then do not move. So this is their end.
                return turn(page)
            }
            val list = if (goingUp) page.above else page.below
            return if (list != null) scroll(page, list, down = !goingUp) else turn(page)
        }

        private fun turn(page: AccessPointPage): Next? {
            before = null
            if (goingUp) {
                goingUp = false
                return Next.Wait
            }
            isOver = page.above == null || ++timesThrough >= times
            goingUp = !isOver
            return Next.Wait.takeUnless { isOver }
        }

        fun scroll(page: AccessPointPage, list: Piece, down: Boolean) =
            Next.Act("scroll ${if (down) "down" else "up"} from ${page.position}") {
                before = page.position
                scrolledAt = now
                list.hands.scroll(down)
            }
    }

    private fun back(from: String) = Next.Act("back from $from") { phone.goBack() }

    private suspend fun work(next: (AccessPointPage) -> Next): Trouble? {
        val start = phone.now()
        var knownAt = start
        var actedAt = start
        var name = ""
        var times = 0
        var last = ""

        while (true) {
            now = phone.now()
            val page = phone.accessPointPage()
            // A page that has just come up is still sliding in.
            if (page != null) last = page.describe() else actedAt = now

            when (val move = page?.let(next) ?: Next.Wait) {
                Next.Wait -> Unit
                Next.Done -> return null
                is Next.Stop -> return Trouble(slot, move.why, last, move.at)
                is Next.Act -> {
                    knownAt = now
                    val again = move.name == name
                    if (now - actedAt > (if (again) REACTS_WITHIN else CALMS_DOWN_WITHIN)) {
                        times = if (again) times + 1 else 1
                        if (times > MOST_TRIES) return Trouble(slot, Why.STUCK, last, move.name)
                        name = move.name
                        actedAt = now
                        move.act(times % 2 == 0)
                    }
                }
            }

            when {
                last.isEmpty() && now - start > PAGE_PATIENCE -> return Trouble(slot, Why.NO_LIST, phone.whatElse())
                now - knownAt > PAGE_PATIENCE || now - start > PATIENCE -> return Trouble(slot, Why.STUCK, last, name)
            }
            phone.pause(LOOK_AGAIN_AFTER)
        }
    }

    private companion object {
        const val LONG_AGO = Long.MIN_VALUE / 2

        const val LOOK_AGAIN_AFTER = 250L

        /** Pages slide in and out, and what is pressed meanwhile may be gone. */
        const val CALMS_DOWN_WITHIN = 500L

        /** A press that has changed nothing by then did not get through. */
        const val REACTS_WITHIN = 4_000L
        const val MOST_TRIES = 4

        const val SCROLLS_WITHIN = 3_000L
        const val SETTLES_WITHIN = 2_500L
        const val SHOWS_UP_WITHIN = 8_000L

        const val PAGE_PATIENCE = 15_000L
        const val PATIENCE = 180_000L
    }
}
