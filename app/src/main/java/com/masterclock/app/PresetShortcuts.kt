package com.masterclock.app

import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.masterclock.app.logic.FlavorConfig
import com.masterclock.app.logic.ShortcutTarget
import com.masterclock.app.logic.shortcutIsOurs
import com.masterclock.app.logic.takeWholeChars
import java.util.UUID

/**
 * Publishes the launcher's long-press shortcuts.
 *
 * ShortcutManagerCompat no-ops below API 25, so no version guard is needed here -- but the publish
 * can still be rejected (rate limiting, or a launcher that does not support shortcuts), which is
 * why the call is wrapped rather than assumed to succeed.
 */
object PresetShortcuts {

    const val EXTRA_SHORTCUT_ID = "com.masterclock.app.SHORTCUT_ID"

    /** What says a shortcut is one this app published; see [shortcutIsOurs]. */
    private const val EXTRA_SHORTCUT_KEY = "com.masterclock.app.SHORTCUT_KEY"
    private const val STORE = "shortcuts"
    private const val STORED_KEY = "key"
    private const val STORED_KEYS_ARE_OUT = "keys_are_out"

    private fun store(context: Context) = context.applicationContext.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    /** Drawn once and kept: the system holds each shortcut's intent, key and all, until it is republished. */
    private fun key(context: Context): String {
        val store = store(context)
        store.getString(STORED_KEY, null)?.let { return it }
        return UUID.randomUUID().toString().also { store.edit { putString(STORED_KEY, it) } }
    }

    /** Whether the shortcuts on this phone have been published with the key; see [shortcutIsOurs]. */
    fun keysAreOut(context: Context): Boolean = store(context).getBoolean(STORED_KEYS_ARE_OUT, false)

    /** What the shortcut [id] starts. */
    fun intentFor(context: Context, id: String): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            putExtra(EXTRA_SHORTCUT_ID, id)
            putExtra(EXTRA_SHORTCUT_KEY, key(context))
        }

    /** The shortcut [intent] asks for, if it is one of ours asking: null for any other app's launch. */
    fun idAskedBy(context: Context, intent: Intent?): String? {
        val id = runCatching { intent?.getStringExtra(EXTRA_SHORTCUT_ID) }.getOrNull() ?: return null
        val given = runCatching { intent?.getStringExtra(EXTRA_SHORTCUT_KEY) }.getOrNull()
        return id.takeIf { shortcutIsOurs(given, key(context), keysAreOut(context)) }
    }

    /** Most launchers surface four; asking for more just gets silently trimmed. */
    private const val DESIRED_COUNT = 4

    fun publish(context: Context, targets: List<ShortcutTarget>) {
        // Mini and the E-Ink build have no presets screen at all, so they must publish nothing --
        // including clearing anything a previous install of the same flavor left behind.
        if (!FlavorConfig.hasPresets()) {
            runCatching { ShortcutManagerCompat.removeAllDynamicShortcuts(context) }
            // None of its own to wait for, so nothing is taken without the key.
            store(context).edit { putBoolean(STORED_KEYS_ARE_OUT, true) }
            return
        }

        val allowed = ShortcutManagerCompat.getMaxShortcutCountPerActivity(context)
            .takeIf { it > 0 } ?: DESIRED_COUNT
        val shortcuts = targets.take(minOf(DESIRED_COUNT, allowed)).map { target ->
            ShortcutInfoCompat.Builder(context, target.id)
                .setShortLabel(target.label.takeWholeChars(18))
                .setLongLabel(target.label.takeWholeChars(40))
                .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                .setIntent(intentFor(context, target.id))
                .build()
        }

        val published = runCatching {
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
            // And the ones pinned to the home screen that are in the list no longer -- a preset no
            // longer among the first, an older game: the system keeps the intent each was pinned
            // with, which has no key in it, or an earlier one. Label and icon stay as they are.
            val listed = shortcuts.map { it.id }.toSet()
            val pinned = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
                .filter { it.id !in listed && it.isEnabled }
                .map { ShortcutInfoCompat.Builder(context, it.id).setShortLabel(it.shortLabel).setIntent(intentFor(context, it.id)).build() }
            if (pinned.isNotEmpty()) ShortcutManagerCompat.updateShortcuts(context, pinned)
        }
        // Only once every one of them carries it: a publish refused leaves the old ones in place,
        // and they go on being taken as they are.
        if (published.isSuccess && !keysAreOut(context)) store(context).edit { putBoolean(STORED_KEYS_ARE_OUT, true) }
    }

    /**
     * Disables a shortcut whose target is gone, pinned copies included: the launcher greys it out
     * and shows [message] when it is tapped.
     */
    fun disable(context: Context, id: String, message: String) {
        runCatching { ShortcutManagerCompat.disableShortcuts(context, listOf(id), message) }
    }

    /**
     * Disables the pinned shortcuts of games no longer in the history, [liveIds] being those still
     * there. Trimmed or cleared, a game's shortcut stayed enabled, and tapping it opened the app and
     * did nothing. Only for a history that has been loaded: from the empty list it starts as, this
     * would disable all of them.
     */
    fun disableGoneGames(context: Context, liveIds: Set<String>, message: String) {
        runCatching {
            val gone = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
                .filter { it.id.startsWith("game:") && it.id !in liveIds && it.isEnabled }
                .map { it.id }
            if (gone.isNotEmpty()) ShortcutManagerCompat.disableShortcuts(context, gone, message)
        }
    }

    /**
     * Tells the launcher a shortcut was actually used, so it can rank and predict them. Without
     * this the shortcut list is static from the system's point of view.
     */
    fun reportUsed(context: Context, id: String) {
        runCatching { ShortcutManagerCompat.reportShortcutUsed(context, id) }
    }
}
