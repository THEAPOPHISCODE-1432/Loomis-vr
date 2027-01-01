package com.loomis.stream.input

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent

/** Dispatches standard Android media playback commands to the active media session. */
object MediaControl {
    fun dispatch(context: Context, action: VrInputAction): String? {
        val code = when (action) {
            VrInputAction.MEDIA_PLAY_PAUSE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            VrInputAction.MEDIA_NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            VrInputAction.MEDIA_PREV -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return null
        }
        val audio = context.applicationContext.getSystemService(AudioManager::class.java) ?: return "Audio unavailable"
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
        return action.label
    }
}
