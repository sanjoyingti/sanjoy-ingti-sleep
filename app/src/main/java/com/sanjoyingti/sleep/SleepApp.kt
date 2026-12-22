package com.sanjoyingti.sleep

import android.app.Application
import android.content.Context

class SleepApp : Application() {

    lateinit var store: Store
        private set

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        Status.createChannel(this)
    }
}

/** The one place where the app keeps what the user has chosen. */
val Context.store: Store
    get() = (applicationContext as SleepApp).store
