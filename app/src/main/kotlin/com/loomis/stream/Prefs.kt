package com.loomis.stream

import android.content.Context
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** The app's own preferences; system settings are never touched. */
class Prefs(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("loomis", Context.MODE_PRIVATE)

    var stereo by bool("stereo", true)
    var dwell by bool("dwell", false)
    var hands by bool("hands", false)
    /** Scan the room on entry so windows stay fixed in the room. */
    var room by bool("room", true)
    /** On: the pointer follows the hand. Off: the gazed point is selected and the hand only clicks. */
    var handPointer by bool("handPointer", true)
    /**
     * 3 real world camera, 4+ photo environments (Environment.PHOTO_FILES), then the 360-degree videos
     * (Environment.VIDEO_FILES). Older saved values that no longer exist (the removed generated landscapes and
     * videos) read back as [Environment.DEFAULT].
     */
    var environment: Int
        get() = store.getInt("environment", Environment.DEFAULT).let { if (Environment.isValid(it)) it else Environment.DEFAULT }
        set(value) = store.edit().putInt("environment", if (Environment.isValid(value)) value else Environment.DEFAULT).apply()
    /** Small menu that opens when the palm faces the user. */
    var wristMenu by bool("wristMenu", true)
    /** When on, a flat (undistorted) demo video is recorded during the VR session. */
    var demo by bool("demo", false)
    /** Short generated click when a key of the floating keyboard is pressed. */
    var keySound by bool("keySound", true)
    var ipdMm by int("ipd", 63, 54..74)
    /** Screen-to-lens distance; smaller value = wider view. */
    var lensMm by int("lens", 42, 32..60)
    var distortion by int("distortion", 100, 0..160)
    /** PC screen sharing: "host" or "host:port" of the PC on the same network; empty until set on the start screen. */
    var pcAddress by string("pcAddress", "")
    /** Open the PC screen window automatically when VR starts. */
    var pcAuto by bool("pcAuto", false)

    private fun string(key: String, default: String) = object : ReadWriteProperty<Prefs, String> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = store.getString(key, default) ?: default
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: String) =
            store.edit().putString(key, value).apply()
    }

    private fun bool(key: String, default: Boolean) = object : ReadWriteProperty<Prefs, Boolean> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = store.getBoolean(key, default)
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Boolean) =
            store.edit().putBoolean(key, value).apply()
    }

    private fun int(key: String, default: Int, range: IntRange) = object : ReadWriteProperty<Prefs, Int> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = store.getInt(key, default).coerceIn(range)
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Int) =
            store.edit().putInt(key, value.coerceIn(range)).apply()
    }
}
