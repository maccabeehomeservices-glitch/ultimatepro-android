package com.ultimatepro.data.session

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Is there typed work that was not saved? Asked before switching company and before an alert opens
 * another job. Opening the keyboard marks the screen; closing the screen or a save that reached the
 * server clears it. A form that opened a picker (price book) stays marked while the picker is open.
 * Same idea as the web (lib/unsaved.js).
 */
object UnsavedWork {
    private val typed = CopyOnWriteArraySet<LifecycleOwner>()
    @Volatile private var screen: LifecycleOwner? = null

    val present: Boolean get() = typed.any { it.lifecycle.currentState != Lifecycle.State.DESTROYED }

    fun onScreen(s: LifecycleOwner?) {
        screen = s
        // Not Kotlin's removeAll { }: it removes through the iterator, which this set refuses with a crash.
        typed.filter { it.lifecycle.currentState == Lifecycle.State.DESTROYED }.forEach { typed.remove(it) }
    }
    fun typing() { screen?.let { typed.add(it) } }
    fun clearAll() = typed.clear()
    /** The person closed a pop-up form that keeps nothing. */
    fun discarded() { screen?.let { typed.remove(it) } }

    // These go out by themselves; they do not mean the person saved something.
    private val BACKGROUND = listOf("/gps", "/notifications", "/uploads", "/auth/switch", "/auth/recover", "/auth/refresh", "/auth/fcm-token", "/auth/confirm")
    fun afterCall(method: String, path: String) {
        if (method in listOf("POST", "PUT", "PATCH") && BACKGROUND.none { path.contains(it) }) screen?.let { typed.remove(it) }
    }
}
