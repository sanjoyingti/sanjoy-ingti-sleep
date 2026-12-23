package com.sanjoyingti.sleep.apps

/** An installed package, reduced to what decides whether it is cut off. */
data class Candidate(
    val pkg: String,
    val uid: Int,
    /** Came with the phone. */
    val system: Boolean,
    /** Has an icon on the home screen. */
    val launchable: Boolean,
)

/** Decides which packages lose internet. Kept free of Android classes so it can be unit tested. */
object CutRules {

    const val PLAY_SERVICES = "com.google.android.gms"

    /** Apps people call each other with, most common first. Used to name them on the main screen. */
    val CALL_APPS = listOf(
        "com.whatsapp",
        "com.facebook.orca",
        "com.whatsapp.w4b",
        "org.telegram.messenger",
        "com.instagram.android",
        "com.facebook.katana",
        "com.snapchat.android",
        "org.thoughtcrime.securesms",
        "com.google.android.apps.tachyon",
        "com.imo.android.imoim",
        "com.viber.voip",
        "com.skype.raider",
        "com.truecaller",
        "com.discord",
        "us.zoom.videomeetings",
        "com.microsoft.teams",
        "jp.naver.line.android",
        "com.tencent.mm",
    )

    /**
     * Background services that wake other apps up. WhatsApp and Messenger get their "someone is
     * calling" alerts through these, so they have to go quiet too.
     */
    private val ALERT_SERVICES = setOf(
        PLAY_SERVICES,
        "com.google.android.gsf",
        "com.google.android.ims",
        "com.sec.spp.push",
        "com.facebook.services",
        "com.facebook.appmanager",
        "com.facebook.system",
    )

    /** It reaches the phone's debugging through the network, and calls nobody. */
    const val SHIZUKU = "moe.shizuku.privileged.api"

    /**
     * Never cut off: normal phone calls (including Wi-Fi calling and call settings), the browser's
     * downloads, the sign-in page some Wi-Fi networks show, and Shizuku.
     */
    private val ESSENTIAL = setOf(
        "com.android.phone",
        "com.sec.epdg",
        "com.sec.imsservice",
        "com.samsung.android.imsservice",
        "com.google.android.iwlan",
        "com.android.providers.downloads",
        "com.android.captiveportallogin",
        "com.google.android.captiveportallogin",
        SHIZUKU,
    )

    /** Android itself, the phone process, Bluetooth and so on all sit below this number. */
    private const val FIRST_APP_ID = 10_000
    private const val PER_USER = 100_000

    /**
     * @param installed every package on the phone
     * @param allowed packages the user lets keep internet
     * @param self this app
     * @return the packages to cut off, sorted
     */
    fun toCut(installed: List<Candidate>, allowed: Set<String>, self: String): List<String> {
        // Android applies the cut per user id, and some packages share one. If any of them has to
        // keep internet, the others that share its id must be left alone as well.
        val keep = installed
            .filter {
                it.pkg in allowed || it.pkg in ESSENTIAL || it.pkg == self ||
                    it.uid % PER_USER < FIRST_APP_ID
            }
            .mapTo(HashSet()) { it.uid }

        return installed
            .filter { !it.system || it.launchable || it.pkg in ALERT_SERVICES }
            .filter { it.uid !in keep }
            .map { it.pkg }
            .sorted()
    }
}
