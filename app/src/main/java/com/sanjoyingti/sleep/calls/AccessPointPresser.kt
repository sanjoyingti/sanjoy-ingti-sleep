package com.sanjoyingti.sleep.calls

interface AccessPointPhone : Phone {
    /** What the pages for access points show, or null while none of them is on the screen. */
    fun accessPointPage(): AccessPointPage?

    /** Another entry is about to be selected, which the SIM only goes by when it connects anew. */
    fun selecting()
}

/**
 * Works its way through the phone's pages for access points to remove [AccessPoint] from them: looks at what
 * is on the screen, presses the one thing that comes next, and looks again. It does not rely on a press having worked, and it presses
 * nothing on a page that it does not know.
 *
 * To be used once.
 *
 * @param slot the SIM whose access points are meant.
 * @param labels slot to everything a SIM may be called on the page.
 */
class AccessPointPresser(
    private val phone: AccessPointPhone,
    private val slot: Int,
    private val labels: Map<Int, Set<String>>,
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

    /** How often the page was looked at so far. */
    private var looks = 0

    /** Fields that were seen with the right value. */
    private val right = mutableSetOf<String>()

    /** The field whose question was opened last, and when it was answered. */
    private var asked: String? = null
    private var answeredAt = LONG_AGO
    private val timesAsked = mutableMapOf<String, Int>()

    private var savedAt = LONG_AGO
    private val isSaved: Boolean get() = savedAt != LONG_AGO

    /** The list on the page is that of the right SIM. */
    private var isRightList = false

    private val listSearch = Search(times = 1)
    private val goneSearch = Search(times = 2)
    private val oldSearch = Search(times = 2)
    private val formSearch = Search(times = 2)

    /** Since when something has been so, and the look at which it was so for the last time. */
    private class Spell(val since: Long, var last: Int)

    private val spells = mutableMapOf<String, Spell>()

    /** This app's own entry is still the selected one. */
    private var needsOld = false

    /** There are entries other than this app's own. */
    private var sawOthers = false

    /** When the entry was deleted, or the list reset. */
    private var removedAt = LONG_AGO
    private var timesRemoved = 0
    private var wantsReset = false
    private var cannotDelete = false

    /**
     * Selects the entry that was there before and deletes this app's one, or makes it harmless.
     *
     * @param before the name of the entry that was selected before, if it is known.
     * @return null once that is done.
     */
    suspend fun drop(before: String): Trouble? = work { page ->
        (if (cannotDelete) onFormToChange(page) else onFormToDelete(page)) ?: onList(page) { entries ->
            val ours = entries.firstOrNull { it.name == AccessPoint.NAME }
            val others = entries.filter { it.name != AccessPoint.NAME }
            if (ours != null && ours.isOn) needsOld = true
            if (others.any { it.isOn }) needsOld = false
            when {
                now - removedAt < SETTLES_WITHIN -> Next.Wait
                needsOld -> selectOld(page, others, before)
                ours != null && !isSaved -> press("open ${ours.name}", ours.opener)
                others.any { it.isOn } -> if (ours == null) goneSearch.goOn(page) ?: Next.Done else Next.Done
                else -> goneSearch.goOn(page) ?: selectOld(page, others, before)
            }
        }
    }

    /** Selects the entry that was selected before, or if that is gone, another one of Jio's. */
    private fun selectOld(page: AccessPointPage, others: List<AccessPointPage.Entry>, before: String): Next {
        val old = others.firstOrNull { it.name == before }
            ?: oldSearch.goOn(page)?.let { return it }
            ?: others.firstOrNull { it.mentions("jio") }
        if (old != null) return press("select ${old.name}", old.button) { phone.selecting() }
        if (sawOthers) return Next.Stop(Why.STUCK, "select $before")

        // The phone's own entry has been swallowed. It comes back when the list is reset, and since there
        // are no others, nothing is lost by that.
        val menu = page.menu?.takeIf { lasts("only this one", SETTLES_WITHIN) } ?: return Next.Wait
        return press("menu of the list", menu) { wantsReset = true }
    }

    /** Makes the entry harmless and saves it. Null while neither its form nor anything that belongs to it is there. */
    private fun onFormToChange(page: AccessPointPage): Next? {
        page.question?.let { question ->
            val field = question.field ?: asked
            val text = AccessPoint.HARMLESS[field] ?: return back("a question about $field")
            if (question.input.text.orEmpty() != text) {
                return Next.Act("write $field") { question.input.hands.write(text) }
            }
            return question.ok?.let { ok -> press("OK for $field", ok) { answeredAt = now } } ?: Next.Wait
        }
        if (page.isForm) return fill(page)
        if (page.isFormMenu) {
            val item = page.save?.takeIf { right.containsAll(AccessPoint.HARMLESS.keys) } ?: return back("the menu")
            return press("save", item) { savedAt = now }
        }
        if (isSaved && page.yes != null && page.entries.isEmpty()) return Next.Stop(Why.REFUSED, page.notice.take(200))
        return null
    }

    private fun fill(page: AccessPointPage): Next {
        // It takes a moment until a saved form is gone, and until an answer shows on the form.
        if (now - savedAt < SETTLES_WITHIN) return Next.Wait
        for ((field, wanted) in AccessPoint.HARMLESS) {
            val value = page.value(field) ?: continue
            if (value.replace(" ", "") == wanted) {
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
        val missing = AccessPoint.HARMLESS.keys.firstOrNull { it !in right }
        if (missing != null) return formSearch.goOn(page) ?: Next.Stop(Why.STUCK, missing)

        page.save?.let { return press("save", it) { savedAt = now } }
        return page.menu?.let { press("menu of the form", it) } ?: Next.Wait
    }

    /** Deletes the entry whose form is open. Null while neither the form nor anything that belongs to it is there. */
    private fun onFormToDelete(page: AccessPointPage): Next? {
        if (page.question != null) return back("a question")
        if (page.isForm) {
            val name = page.value(AccessPoint.NAME_FIELD)
            if (name == null) return page.above?.let { formSearch.scroll(page, it, down = false) } ?: Next.Wait
            if (name != AccessPoint.NAME) return back("the form of another entry")
            if (now - removedAt < SETTLES_WITHIN) return Next.Wait
            if (timesRemoved < 2) {
                page.delete?.let { return remove("delete", it) }
                page.menu?.let { return press("menu of the form", it) }
                if (!lasts("no way to delete", SETTLES_WITHIN)) return Next.Wait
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
        if (!lasts("menu without delete", LOADS_WITHIN)) return Next.Wait
        cannotDelete = true
        return back("the menu")
    }

    /** Finds the way to the list of the right SIM, and leaves the rest to [then]. */
    private fun onList(page: AccessPointPage, then: (List<AccessPointPage.Entry>) -> Next): Next {
        page.wayIn?.let { return press("way in", it) }
        val entries = page.entries
        if (entries.isEmpty()) return Next.Wait

        page.tab(slot, labels)?.let { tab -> if (!tab.selected) return press("tab", tab) }

        if (!isRightList) {
            val others = entries.filter { it.name != AccessPoint.NAME }
            if (others.isNotEmpty() && others.none { it.mentions("jio") }) {
                if (lasts("strange list", SHOWS_UP_WITHIN)) return Next.Stop(Why.OTHER_SIM, "")
                // It may have been left further down.
                return page.above?.let { listSearch.scroll(page, it, down = false) } ?: Next.Wait
            }
            isRightList = true
        }
        if (entries.any { it.name != AccessPoint.NAME }) sawOthers = true
        return then(entries)
    }

    private fun remove(name: String, piece: Piece) = press(name, piece) {
        removedAt = now
        timesRemoved++
    }

    /** @param first what to note down right before the press. */
    private fun press(name: String, piece: Piece, first: () -> Unit = {}) = Next.Act(name) { asFinger ->
        first()
        when {
            piece.clickable -> piece.press.now(asFinger)
            // Only a picture, and the row around it is what reacts.
            piece.isSwitch -> if (asFinger) piece.hands.pressRow() else piece.press.now(asFinger = true)
            else -> if (asFinger) piece.press.now(asFinger = true) else piece.hands.pressRow()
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
            return when {
                list != null -> scroll(page, list, down = !goingUp)
                lasts("end of ${hashCode()}", LOADS_WITHIN) -> turn(page)
                else -> Next.Wait
            }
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
                // When the phone says no, there is no need to wait and see.
                scrolledAt = if (list.hands.scroll(down)) now else LONG_AGO
            }
    }

    /**
     * Whether this has been so for that long, at every single look. While a page comes up, parts of it can
     * be missing, so it is not enough to see once that something is not there.
     */
    private fun lasts(what: String, millis: Long): Boolean {
        val spell = spells[what]?.takeIf { it.last >= looks - 1 } ?: Spell(now, looks).also { spells[what] = it }
        spell.last = looks
        return now - spell.since >= millis
    }

    private fun back(from: String) = Next.Act("back from $from") { phone.goBack() }

    private suspend fun work(next: (AccessPointPage) -> Next): Trouble? {
        val start = phone.now()
        var knownAt = start
        var actedAt = start
        var name = ""
        var times = 0
        var last = ""
        var lastDue: String? = null

        while (true) {
            now = phone.now()
            val page = phone.accessPointPage()
            // A page that has just come up is still sliding in.
            if (page != null) last = page.describe() else actedAt = now
            looks++

            val move = page?.let(next) ?: Next.Wait
            val due = when (move) {
                Next.Wait -> null
                Next.Done -> "done"
                is Next.Stop -> "stop ${move.why} ${move.at}"
                is Next.Act -> move.name
            }
            // While a page comes up or goes, a look at it can be wrong. So it takes two that agree.
            val isSure = due != null && due == lastDue
            lastDue = due

            when {
                move is Next.Act -> {
                    knownAt = now
                    val again = move.name == name
                    if (isSure && now - actedAt > (if (again) REACTS_WITHIN else CALMS_DOWN_WITHIN)) {
                        times = if (again) times + 1 else 1
                        if (times > MOST_TRIES) return Trouble(slot, Why.STUCK, last, move.name)
                        name = move.name
                        actedAt = now
                        move.act(times % 2 == 0)
                    }
                }
                !isSure -> Unit
                move is Next.Done -> return null
                move is Next.Stop -> return Trouble(slot, move.why, last, move.at)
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

        const val LOADS_WITHIN = 1_000L
        const val SCROLLS_WITHIN = 3_000L
        const val SETTLES_WITHIN = 2_500L
        const val SHOWS_UP_WITHIN = 8_000L

        const val PAGE_PATIENCE = 15_000L
        const val PATIENCE = 180_000L
    }
}
