package com.sanjoyingti.sleep

import android.app.Application
import android.content.Context
import com.sanjoyingti.sleep.calls.SimSwitcher

class SleepApp : Application() {

    lateinit var store: Store
        private set

    lateinit var simSwitcher: SimSwitcher
        private set

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        simSwitcher = SimSwitcher(this)
        Status.createChannel(this)
    }
}

/** The one place where the app keeps what the user has chosen. */
val Context.store: Store
    get() = (applicationContext as SleepApp).store

val Context.simSwitcher: SimSwitcher
    get() = (applicationContext as SleepApp).simSwitcher
