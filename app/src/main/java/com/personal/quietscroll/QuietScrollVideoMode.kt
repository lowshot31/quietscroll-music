package com.personal.quietscroll

import android.app.Activity
import android.content.Intent
import java.lang.ref.WeakReference

/** Keeps no browser, decoder or Activity alive while the music mode is open. */
object QuietScrollVideoMode {
    private var owner = WeakReference<Activity>(null)
    fun attach(activity: Activity) { owner = WeakReference(activity) }
    fun open() {
        owner.get()?.let { activity ->
            activity.startActivity(Intent(activity, QuietScrollVideoActivity::class.java))
        }
    }
}
