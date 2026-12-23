package com.sanjoyingti.sleep

import com.sanjoyingti.sleep.apps.Candidate
import com.sanjoyingti.sleep.apps.CutRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CutRulesTest {

    private val self = "com.sanjoyingti.sleep"

    private fun user(pkg: String, uid: Int) = Candidate(pkg, uid, system = false, launchable = true)
    private fun preinstalled(pkg: String, uid: Int) = Candidate(pkg, uid, system = true, launchable = true)
    private fun hidden(pkg: String, uid: Int) = Candidate(pkg, uid, system = true, launchable = false)

    private val phone = listOf(
        user(self, 10_300),
        user("com.whatsapp", 10_301),
        user("com.facebook.orca", 10_302),
        preinstalled("com.android.chrome", 10_120),
        preinstalled("com.sec.android.app.sbrowser", 10_121),
        preinstalled("com.google.android.youtube", 10_122),
        hidden("com.google.android.gms", 10_050),
        hidden("com.google.android.gsf", 10_050),
        hidden("com.sec.spp.push", 10_051),
        hidden("com.sec.epdg", 10_060),
        hidden("com.android.providers.downloads", 10_061),
        hidden("com.samsung.something.in.the.background", 10_062),
        preinstalled("com.android.settings", 1_000),
        hidden("com.android.phone", 1_001),
    )
    private val browsers = setOf("com.android.chrome", "com.sec.android.app.sbrowser")

    @Test
    fun `calling apps lose internet and browsers keep it`() {
        val cut = CutRules.toCut(phone, browsers, self)
        assertTrue("com.whatsapp" in cut)
        assertTrue("com.facebook.orca" in cut)
        assertTrue("com.google.android.youtube" in cut)
        assertFalse("com.android.chrome" in cut)
        assertFalse("com.sec.android.app.sbrowser" in cut)
    }

    @Test
    fun `services that wake other apps up are cut off`() {
        val cut = CutRules.toCut(phone, browsers, self)
        assertTrue("com.google.android.gms" in cut)
        assertTrue("com.sec.spp.push" in cut)
    }

    @Test
    fun `Shizuku can still reach the phone's debugging`() {
        assertFalse(CutRules.SHIZUKU in CutRules.toCut(phone + user(CutRules.SHIZUKU, 10_303), browsers, self))
    }

    @Test
    fun `the phone itself is left alone`() {
        val cut = CutRules.toCut(phone, browsers, self)
        val untouched = listOf(
            self,
            "com.sec.epdg",
            "com.android.providers.downloads",
            "com.samsung.something.in.the.background",
            "com.android.settings",
            "com.android.phone",
        )
        untouched.forEach { assertFalse(it, it in cut) }
    }

    @Test
    fun `keeping one package keeps the others that share its id`() {
        val cut = CutRules.toCut(phone, browsers + "com.google.android.gms", self)
        assertFalse("com.google.android.gms" in cut)
        assertFalse("com.google.android.gsf" in cut)
        assertTrue("com.whatsapp" in cut)
    }

    @Test
    fun `system ids are recognised in a second user as well`() {
        val second = listOf(preinstalled("com.android.settings", 1_001_000), user("com.whatsapp", 1_010_301))
        assertEquals(listOf("com.whatsapp"), CutRules.toCut(second, emptySet(), self))
    }
}
