package com.sanjoyingti.sleep

import android.app.Application
import android.content.Context
import com.sanjoyingti.sleep.calls.Autopilot
import com.sanjoyingti.sleep.calls.CallLine
import com.sanjoyingti.sleep.calls.Cutter
import com.sanjoyingti.sleep.calls.Helper

class SleepApp : Application() {

    lateinit var store: Store
        private set

    lateinit var autopilot: Autopilot
        private set

    lateinit var cutter: Cutter
        private set

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        autopilot = Autopilot(this)
        cutter = Cutter(this, Helper(this), CallLine(this))
        Status.createChannel(this)
        cutter.start()
    }
}

/** The one place where the app keeps what the user has chosen. */
val Context.store: Store
    get() = (applicationContext as SleepApp).store

val Context.autopilot: Autopilot
    get() = (applicationContext as SleepApp).autopilot

val Context.cutter: Cutter
    get() = (applicationContext as SleepApp).cutter
