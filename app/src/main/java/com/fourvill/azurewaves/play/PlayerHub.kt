package com.fourvill.azurewaves.play

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/** One shared MediaController for all screens. Connects to PlaybackService's MediaSession. */
object PlayerHub {
    interface Listener {
        fun onPlayerUpdate() {}
    }

    private var controller: MediaController? = null
    private var future: ListenableFuture<MediaController>? = null
    private var refs = 0
    private val listeners = LinkedHashSet<Listener>()
    private val handler = Handler(Looper.getMainLooper())

    val c: MediaController? get() = controller

    fun acquire(context: Context, listener: Listener) {
        refs++
        listeners.add(listener)
        connect(context.applicationContext)
        if (controller != null) listener.onPlayerUpdate()
    }

    fun release(listener: Listener) {
        listeners.remove(listener)
        refs = (refs - 1).coerceAtLeast(0)
        if (refs > 0) return
        val ctrl = controller
        if (ctrl != null && ctrl.isConnected && !ctrl.isPlaying) {
            // Ask the service to stop, so an idle app does not keep the player in memory.
            try {
                ctrl.sendCustomCommand(
                    SessionCommand(PlaybackService.CMD_STOP_IF_IDLE, Bundle.EMPTY), Bundle.EMPTY
                )
            } catch (_: Throwable) {
            }
            val f = future
            handler.postDelayed({
                if (refs == 0 && f != null) {
                    try { MediaController.releaseFuture(f) } catch (_: Throwable) {}
                    if (future === f) { future = null; controller = null }
                }
            }, 600)
        } else if (ctrl == null || !ctrl.isConnected) {
            val f = future
            if (f != null) {
                try { MediaController.releaseFuture(f) } catch (_: Throwable) {}
            }
            future = null
            controller = null
        }
    }

    private fun connect(app: Context) {
        val f = future
        if (f != null && (controller == null || controller?.isConnected == true)) return
        if (f != null && controller != null && controller?.isConnected == false) {
            try { MediaController.releaseFuture(f) } catch (_: Throwable) {}
            future = null
            controller = null
        }
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val nf = MediaController.Builder(app, token).buildAsync()
        future = nf
        nf.addListener({
            if (future !== nf) return@addListener
            try {
                val ctrl = nf.get()
                controller = ctrl
                ctrl.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        notifyListeners()
                    }
                })
                notifyListeners()
            } catch (_: Throwable) {
                if (future === nf) controller = null
            }
        }, ContextCompat.getMainExecutor(app))
    }

    private fun notifyListeners() {
        listeners.toList().forEach { it.onPlayerUpdate() }
    }

    /** Show "Nothing playing" again (used only in tests/reset). */
    fun reset() {
        val ctrl = controller
        if (ctrl != null && ctrl.isConnected) {
            try { ctrl.stop() } catch (_: Throwable) {}
        }
    }
}
