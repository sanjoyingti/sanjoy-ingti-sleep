package com.sanjoyingti.sleep

import android.app.Application
import android.content.Context
import com.sanjoyingti.sleep.calls.Autopilot

class SleepApp : Application() {

    lateinit var store: Store
        private set

    lateinit var autopilot: Autopilot
        private set

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        autopilot = Autopilot(this)
        Status.createChannel(this)
    }
}

/** The one place where the app keeps what the user has chosen. */
val Context.store: Store
    get() = (applicationContext as SleepApp).store

val Context.autopilot: Autopilot
    get() = (applicationContext as SleepApp).autopilot
