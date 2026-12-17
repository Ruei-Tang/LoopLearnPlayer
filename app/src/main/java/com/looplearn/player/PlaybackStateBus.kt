package com.looplearn.player

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

object PlaybackStateBus {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(String?) -> Unit>()

    fun register(listener: (String?) -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun unregister(listener: (String?) -> Unit) {
        listeners.remove(listener)
    }

    fun notifyChanged(toastMessage: String? = null) {
        mainHandler.post {
            for (l in listeners) {
                l.invoke(toastMessage)
            }
        }
    }
}
