package com.masterclock.app

import com.masterclock.app.logic.TickTockSounds
import com.masterclock.core.R as CoreR

/**
 * Hands the ticking clock its two sounds, in the builds with an Audio page to turn it on: Complete
 * and Standard. BuildConfig.TICK_TOCK is a constant, so in Lite and Mini the compiler drops the
 * branch, nothing left refers to tick.mp3 or tock.mp3, and resource shrinking leaves both out of
 * the APK. The E-Ink app never calls this. A plain check of FlavorConfig would keep the reference,
 * and the files, in every build.
 */
internal fun handInTheTickTock() {
    if (BuildConfig.TICK_TOCK) TickTockSounds.set(CoreR.raw.tick, CoreR.raw.tock)
}
