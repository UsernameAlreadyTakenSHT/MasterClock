package com.masterclock.app.logic

/*
 * Everything that arrives from outside the app, a shared file, a QR code, a backup, and what the app
 * itself wrote to disk an age ago, passes through here before it is believed: paths confined to the
 * app's own files, counts and lengths bounded, ids made safe. The bounds are here with the code that
 * applies them. It all lived in ChessTimerViewModel.kt until that file was 6,000 lines.
 */

/**
 * Imported settings (QR / JSON / ZIP share packages) come from an untrusted source and must never
 * be trusted with raw file paths or note ids: [NotebookNote.id] feeds a `contains(id)` file filter
 * on delete (an empty/crafted id can match every file in `filesDir`), and audioPath/imagePath/
 * videoPath/custom*Uri are read and written to directly.
 */
internal fun sanitizeImportedSettings(
    context: android.content.Context,
    settings: ChessClockSettings,
    grants: Set<String> = persistedReadGrants(context),
): ChessClockSettings =
    sanitizeSettings(context, settings, freshNoteIds = true, grants = grants)

/**
 * Re-checks settings that were read back from DataStore, rather than ones arriving from outside.
 *
 * Every guard above ran on `isImport = true` and nowhere else, so all of them were doors with no
 * room behind them: an import that landed before the guard existed was persisted, and the app read
 * it straight back into [_settings] on every launch afterwards without looking at it again. The
 * v0.8.29 fix for the note that aims the notebook's shredder at `settings.preferences_pb` therefore
 * protected clean installs and did nothing at all for an install that already carried the payload.
 *
 * Note ids are the one thing that must survive: they are what the notebook's own files are named
 * after, so regenerating them on read would orphan every recording and photo on every launch.
 * Everything else here is idempotent, which is what makes it safe to run each time.
 */
internal fun sanitizeStoredSettings(context: android.content.Context, settings: ChessClockSettings): ChessClockSettings =
    sanitizeSettings(context, settings, freshNoteIds = false)

/**
 * The number of players settings from outside the app are kept with: two to four, which is all the
 * clock offers. It was one to four, and a file edited by hand to 0 or 1 gave a game for one player
 * under the two faces the screen draws whatever the count.
 */
internal fun playerCountKept(numberOfPlayers: Int): Int = numberOfPlayers.coerceIn(2, 4)

private fun sanitizeSettings(
    context: android.content.Context,
    settings: ChessClockSettings,
    freshNoteIds: Boolean,
    grants: Set<String> = persistedReadGrants(context),
): ChessClockSettings = sanitizeSettingsIn(context.filesDir, settings, freshNoteIds, grants)

/**
 * [sanitizeSettings] by what it reads of the device: the app's folder and the URIs it may open.
 * Apart, so that every bound below can be tested: behind a Context none of them was, and any could
 * have been taken out with every test still passing.
 */
internal fun sanitizeSettingsIn(
    filesDir: java.io.File,
    settings: ChessClockSettings,
    freshNoteIds: Boolean,
    grants: Set<String>,
): ChessClockSettings {
    val sanitizedNotes = settings.notebookNotes.take(MAX_IMPORTED_NOTES).map { sanitizeNote(filesDir, it, freshNoteIds) }
    val sanitizedNumberOfPlayers = playerCountKept(settings.numberOfPlayers)
    return sanitizeSettingsRest(settings, sanitizedNotes, sanitizedNumberOfPlayers, grants)
}

/**
 * One note as the notebook keeps it: bounded, its board fitted to its variant, its media paths
 * rebuilt for this device. A function of its own so that the media a restore writes is chosen from
 * the notes exactly as the import will keep them; see [ZipBackupManager.restoreDestinations].
 */
internal fun sanitizeNote(filesDir: java.io.File, note: NotebookNote, freshId: Boolean): NotebookNote =
        note.copy(
            id = if (freshId) java.util.UUID.randomUUID().toString() else note.id,
            title = note.title.take(MAX_IMPORTED_NOTE_TITLE_CHARS),
            content = note.content.take(MAX_IMPORTED_NOTE_CONTENT_CHARS),
            // Held to the text as it is kept, cut as it may have been.
            richSpans = cleanSpans(note.richSpans, note.content.length.coerceAtMost(MAX_IMPORTED_NOTE_CONTENT_CHARS)),
            drawingPaths = note.drawingPaths.take(MAX_IMPORTED_DRAWING_PATHS).map { stroke ->
                // A piece is kept only as one of the pieces drawn; anything else in its label goes,
                // and a piece of no known name is read as a stroke.
                // So is an emoji, as one emoji and nothing else.
                val piece = stroke.shape == DrawingShape.PIECE && stroke.label in DRAWING_PIECES
                val emoji = stroke.shape == DrawingShape.EMOJI && isOneEmoji(stroke.label)
                val sticker = piece || emoji
                stroke.copy(
                    // Each point within what a drawing can be, and a width a pen can have: a sticker
                    // sized from two points a million pixels apart is laid out at that size.
                    points = stroke.points.take(MAX_IMPORTED_DRAWING_POINTS).map { (x, y) ->
                        (x.takeIf { it.isFinite() } ?: 0f).coerceIn(-MAX_DRAWING_SIDE_PX, 2 * MAX_DRAWING_SIDE_PX) to
                            (y.takeIf { it.isFinite() } ?: 0f).coerceIn(-MAX_DRAWING_SIDE_PX, 2 * MAX_DRAWING_SIDE_PX)
                    },
                    strokeWidth = (stroke.strokeWidth.takeIf { it.isFinite() } ?: 5f).coerceIn(0.5f, 200f),
                    shape = stroke.shape.takeIf { it in DrawingShape.KNOWN && (it !in STICKER_SHAPES || sticker) } ?: DrawingShape.FREE,
                    label = if (sticker) stroke.label else "",
                )
            },
            // A size no screen has, or none: the drawing is then shown as it stands.
            drawingWidth = note.drawingWidth.takeIf { it.isFinite() && it in 0f..MAX_DRAWING_SIDE_PX } ?: 0f,
            drawingHeight = note.drawingHeight.takeIf { it.isFinite() && it in 0f..MAX_DRAWING_SIDE_PX } ?: 0f,
            // The grid is laid out from boardVariant.side, so an imported list of any other length
            // means the tap and drag handlers index past its end the first time the board is
            // touched. Normalising here is what keeps the two in step; the editor's own resize
            // already does the same when the variant changes.
            boardPosition = note.boardPosition.take(note.boardVariant.squareCount).let { squares ->
                if (squares.size == note.boardVariant.squareCount) squares
                else squares + List(note.boardVariant.squareCount - squares.size) { "" }
            },
            audioPath = sanitizeImportedMediaPath(filesDir, note.audioPath),
            imagePath = sanitizeImportedMediaPath(filesDir, note.imagePath),
            videoPath = sanitizeImportedMediaPath(filesDir, note.videoPath),
        )

private fun sanitizeSettingsRest(
    settings: ChessClockSettings,
    sanitizedNotes: List<NotebookNote>,
    sanitizedNumberOfPlayers: Int,
    grants: Set<String>,
): ChessClockSettings {
    return settings.copy(
        notebookNotes = sanitizedNotes,
        customBeepUri = sanitizeImportedContentUri(grants, settings.customBeepUri),
        customGongUri = sanitizeImportedContentUri(grants, settings.customGongUri),
        customFinalBeepUri = sanitizeImportedContentUri(grants, settings.customFinalBeepUri),
        customSwitchUri = sanitizeImportedContentUri(grants, settings.customSwitchUri),
        numberOfPlayers = sanitizedNumberOfPlayers,
        flagCapMs = settings.flagCapMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
        // Volumes are fractions the sliders keep between 0 and 1, and the pause between phases a
        // duration like the others; none of the three was bounded.
        soundsVolume = settings.soundsVolume.coerceIn(0f, 1f),
        voiceVolume = settings.voiceVolume.coerceIn(0f, 1f),
        pauseBetweenPhasesMs = settings.pauseBetweenPhasesMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
        // The one integer that reaches SQL directly, and the one this function used to miss.
        // trimLogs(0) runs DELETE ... WHERE id NOT IN (SELECT id ... LIMIT 0), whose subquery
        // selects nothing, so every row goes -- silently, at the end of the next game. And SQLite
        // reads any negative LIMIT as no limit, so a value like -2 slips past the ceiling in
        // loadHistory, which only recognised -1. The UI offers -1 or 10..10000; nothing else is a
        // value a user could have chosen.
        logHistoryLimit = if (settings.logHistoryLimit == -1) -1
            else settings.logHistoryLimit.coerceIn(1, MAX_UNLIMITED_HISTORY),
        // Per-player customization (p3Custom/p4Custom) is only ever offered by the app's own UI for
        // 2 players (SettingsBehaviorPage forces this same rule when toggling "more players"); an
        // import must not be able to sneak past that restriction.
        differentSettingsPerPlayer = settings.differentSettingsPerPlayer && sanitizedNumberOfPlayers <= 2,
        playerMapping = settings.playerMapping.let { mapping ->
            if (mapping.size == 4 && mapping.all { it in 1..4 }) mapping else listOf(1, 2, 3, 4)
        },
        main = validateImportedPlayerSettings(settings.main),
        p1Custom = validateImportedPlayerSettings(settings.p1Custom),
        // One mode per game, chosen by Player 1: the modes page writes P1's mode into the others
        // and offers no way to change theirs. A file can still carry different ones, and with P2 in
        // RANDOM under a P1 that is not, P2's time was never drawn -- it started at 0:00 and
        // flagged on its first tick. The others follow P1 here too.
        p2Custom = validateImportedPlayerSettings(settings.p2Custom).followingModeOf(settings.p1Custom),
        p3Custom = validateImportedPlayerSettings(settings.p3Custom).followingModeOf(settings.p1Custom),
        p4Custom = validateImportedPlayerSettings(settings.p4Custom).followingModeOf(settings.p1Custom),
    )
}

/**
 * The notebook after an import: every note the device already has, plus each imported note it
 * does not have yet.
 *
 * The notebook lives inside [ChessClockSettings], and an import replaced the settings whole, so it
 * replaced the notebook with whatever the file carried -- and no export but the ZIP carries all of
 * it. A QR code and a settings file without history carry no notes at all, and one with history
 * carries the text notes only. Importing any of them, a user's own export included, deleted every
 * note, drawing and recording on the device, with "Import successful!" on screen.
 *
 * Merging means an import can only ever add to the notebook. A note counts as already present
 * when everything but its id matches, since an import regenerates ids: that keeps re-importing
 * one's own export, or restoring a backup onto the device it came from, from doubling every note.
 *
 * Imported notes stop at [MAX_NOTEBOOK_NOTES]. The device's own notes come first and are never
 * the ones cut; past the ceiling, the launch-time sanitiser would otherwise cut the newest.
 */
internal fun mergeImportedNotes(local: List<NotebookNote>, imported: List<NotebookNote>): List<NotebookNote> {
    // One file under one name. An import's paths are canonical -- sanitizeImportedMediaPath writes
    // them so -- while a note taken in this session names its file as the app's folder is handed
    // out, /data/user/0/ where the canonical form is /data/data/. Compared as written, a backup
    // restored in the session its photo was taken in brought the note in a second time, both
    // naming the one file, and deleting the copy deleted the original's photo.
    fun canonical(path: String?) = path?.let { runCatching { java.io.File(it).canonicalPath }.getOrDefault(it) }
    fun NotebookNote.asCompared() = copy(id = "", audioPath = canonical(audioPath), imagePath = canonical(imagePath), videoPath = canonical(videoPath))
    val present = local.mapTo(HashSet()) { it.asCompared() }
    val room = (MAX_NOTEBOOK_NOTES - local.size).coerceAtLeast(0)
    // A media file belongs to one note. An imported note naming one a note here already has -- the
    // same backup restored again after that note was edited -- kept both pointing at it, and
    // deleting either, or retaking its media, shredded the other's. The note comes in without it.
    val owned = local.flatMapTo(HashSet()) { listOfNotNull(canonical(it.audioPath), canonical(it.imagePath), canonical(it.videoPath)) }
    fun claim(path: String?) = path?.takeIf { owned.add(canonical(it)!!) }
    return local + imported.filter { present.add(it.asCompared()) }.take(room).map { note ->
        note.copy(audioPath = claim(note.audioPath), imagePath = claim(note.imagePath), videoPath = claim(note.videoPath))
    }
}

/**
 * Clamps imported PlayerSettings to sane, non-negative bounds. Without this, a crafted
 * randomMinTimeMs > randomMaxTimeMs crashes the app the moment a RANDOM/HIDDEN-mode game is
 * started: `(min..max).random()` in createInitialState() throws IllegalArgumentException on an
 * empty/inverted range.
 */
private fun validateImportedPlayerSettings(settings: PlayerSettings): PlayerSettings {
    // Bounded above too, as every duration below is: FIDE and byoyomi were, and nothing else. An
    // initial time near Long.MAX_VALUE overflowed as the first increment was added, into a negative
    // clock that flagged on the next tick, and a random range there overflowed the draw.
    // Put in order rather than the maximum raised to the minimum: that made a range typed the wrong
    // way round a fixed time, and lost the bound the user had typed.
    val (lowTime, highTime) = randomRangeOf(settings.randomMinTimeMs, settings.randomMaxTimeMs)
    val randomMinTimeMs = lowTime.coerceIn(0, MAX_IMPORTED_DURATION_MS)
    val randomMaxTimeMs = highTime.coerceIn(randomMinTimeMs, MAX_IMPORTED_DURATION_MS)
    val (lowInc, highInc) = randomRangeOf(settings.randomMinIncMs, settings.randomMaxIncMs)
    val randomMinIncMs = lowInc.coerceIn(0, MAX_IMPORTED_DURATION_MS)
    val randomMaxIncMs = highInc.coerceIn(randomMinIncMs, MAX_IMPORTED_DURATION_MS)
    return settings.copy(
        initialTimeMs = settings.initialTimeMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        moveTimeMs = settings.moveTimeMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        incrementMs = settings.incrementMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        timeCapMs = settings.timeCapMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        // Bounded above as well: a huge progression overflowed the growing goal into unlimited time.
        byoyomiPeriods = settings.byoyomiPeriods.coerceIn(0, MAX_BYOYOMI_COUNT),
        byoyomiTimeMs = settings.byoyomiTimeMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        byoyomiProgression = settings.byoyomiProgression.coerceIn(0, MAX_BYOYOMI_COUNT),
        maxMoves = settings.maxMoves.coerceIn(0, MAX_FIDE_MOVES),
        randomMinTimeMs = randomMinTimeMs,
        randomMaxTimeMs = randomMaxTimeMs,
        randomMinIncMs = randomMinIncMs,
        randomMaxIncMs = randomMaxIncMs,
        gongReflectionMs = settings.gongReflectionMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        gongMoveMs = settings.gongMoveMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        fastMoveGracePeriodMs = settings.fastMoveGracePeriodMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        fastMoveFastPeriodMs = settings.fastMoveFastPeriodMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        // Bounded above by the slider: a rate of 3e38 made each tick's delta Long.MAX_VALUE, and the
        // overrun under NEGATIVE wrapped round to a negative number.
        fastMoveAccelRate = settings.fastMoveAccelRate.coerceIn(0f, MAX_FAST_MOVE_RATE),
        fastMoveFullAccelRate = settings.fastMoveFullAccelRate.coerceIn(0f, MAX_FAST_MOVE_RATE),
        fastMoveShrinkDecrementMs = settings.fastMoveShrinkDecrementMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        fastMoveShrinkFloorMs = settings.fastMoveShrinkFloorMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
        // Every scalar above was clamped and both lists were left alone. Their length drives how
        // much the settings screen composes at once, and phases additionally drives the clock:
        // see performPhaseAdvance, which loops back to phases[0] and needs there to be one.
        // An empty list gets one phase, as the FIDE periods below get one period: kept empty, the face
        // read 0:00, the first tick flagged the game, and the panel offered no phase to edit.
        phases = settings.phases.take(MAX_IMPORTED_PERIODS).map { phase ->
            phase.copy(timeMs = phase.timeMs.coerceIn(0, MAX_IMPORTED_DURATION_MS), name = phase.name.take(MAX_IMPORTED_NOTE_TITLE_CHARS))
        }.ifEmpty { listOf(GamePhase()) },
        // Bounded above too: a period near Long.MAX_VALUE overflowed as its bonus was added, into a
        // negative clock that flagged on the next tick. An empty list fell back to a default period
        // here and there while the face counted "PERIOD: 1/0"; it gets one stated outright.
        fidePeriods = settings.fidePeriods.take(MAX_IMPORTED_PERIODS).map { period ->
            period.copy(
                timeMs = period.timeMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
                incrementMs = period.incrementMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
                movesToNext = period.movesToNext.coerceIn(0, MAX_FIDE_MOVES),
            )
        }.ifEmpty { listOf(FidePeriod()) },
    )
}

/**
 * The three shapes the notebook ever writes a media file in. Nothing else is a note's own media,
 * whatever directory it sits in.
 */
private val NOTE_AUDIO_NAME = Regex("""audio_[A-Za-z0-9-]{1,64}\.mp4""")
private val NOTE_IMAGE_NAME = Regex("""image_[A-Za-z0-9-]{1,64}\.jpg""")
private val NOTE_VIDEO_NAME = Regex("""video_[A-Za-z0-9-]{1,64}\.mp4""")

/**
 * The note media path a stored or imported path stands for on this device, or null if it names
 * nothing the notebook itself could have written: `filesDir/audio_<id>.mp4`,
 * `filesDir/shares/image_<id>.jpg` or `filesDir/shares/video_<id>.mp4`.
 *
 * Only the file name is read, and the path is rebuilt from it in this device's own sandbox. The
 * whole path used to be kept when it already sat there, and dropped otherwise -- but a sandbox's
 * absolute path is not the same everywhere: another user or a work profile, a debug build against a
 * release one, the app moved to adopted storage. A backup restored across any of those lost every
 * link and every media file without a word, and on adopted storage the launch-time pass dropped the
 * device's own links. A name is the same everywhere, and a rebuilt path cannot point anywhere a
 * note's own could not.
 *
 * Containment in the sandbox used to be the whole test, and that is not the same question. The
 * app's own DataStore lives at `filesDir/datastore/settings.preferences_pb`, which is inside
 * filesDir and therefore passed. The notebook's delete button hands these three fields to
 * `shredFile`, which overwrites a file with random bytes and unlinks it -- so a note carrying that
 * path turned one tap on a trash icon into the irrecoverable loss of every setting, preset and note
 * the user had. Five independent reviews found this same path.
 *
 * Matching the naming convention rather than dropping the fields outright keeps the case that is
 * legitimate: restoring a backup, whose media entries [ZipBackupManager.restoreMedia] writes back
 * to exactly the paths this function accepts -- or finds still present, on the device the backup
 * came from. This function is also what decides where those entries may land, through
 * [ZipBackupManager.mediaDestinations], so the two cannot disagree.
 *
 * Residual, and accepted: since note ids are regenerated on import, a path cannot be tied back to
 * the note that owns it, so one note can still name another note's recording. That costs a media
 * file rather than the settings store, and closing it would mean giving up relinking entirely.
 */
internal fun sanitizeImportedMediaPath(filesDirRaw: java.io.File, path: String?): String? {
    if (path.isNullOrBlank()) return null
    return try {
        // The name alone, after the last separator of either kind: a path written on Windows-like
        // tooling, or "..", has no say in where the file is. The patterns admit no separator.
        val name = path.substringAfterLast('/').substringAfterLast('\\')
        val filesDir = filesDirRaw.canonicalFile
        when {
            NOTE_AUDIO_NAME.matches(name) -> java.io.File(filesDir, name).path
            NOTE_IMAGE_NAME.matches(name) || NOTE_VIDEO_NAME.matches(name) -> java.io.File(java.io.File(filesDir, "shares"), name).path
            else -> null
        }
    } catch (_: Exception) {
        null
    }
}

/**
 * Keep an imported custom-sound URI only if this app actually holds a persisted read grant for it.
 *
 * The test used to be `startsWith("content://")`, which is a check on spelling rather than on
 * access: any provider URI on the device survived it, and SoundManager then called
 * openFileDescriptor on whatever arrived, at every settings load.
 *
 * SettingsAudioPage takes a persistable read permission whenever the user picks a sound, so a URI
 * the user chose always has one and a URI that came from somewhere else does not. Dropping the
 * latter also makes the state honest: without a grant the sound could never have played anyway, so
 * the setting silently fell back to the default while still displaying a custom file.
 */
private fun sanitizeImportedContentUri(grants: Set<String>, uri: String?): String? {
    if (uri.isNullOrBlank() || !uri.startsWith("content://")) return null
    return if (uri in grants) uri else null
}

/**
 * The URIs this app holds a persisted read grant for. Read once per sanitising pass: it is a call
 * into the system, and it was made four times per settings -- for each of the custom sounds -- so
 * forty thousand times for a backup of ten thousand games, on the main thread.
 */
internal fun persistedReadGrants(context: android.content.Context): Set<String> = try {
    context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.mapTo(HashSet()) { it.uri.toString() }
} catch (_: Exception) {
    emptySet()
}

/**
 * The longer of two history limits, where -1 is no limit. A full backup restored onto a device
 * keeps the more generous of the two: kept as the device's, a fresh install's 100 trimmed a backup
 * of 800 games to its newest 100 the moment it was restored.
 */
internal fun longerHistoryLimit(a: Int, b: Int): Int = if (a == -1 || b == -1) -1 else maxOf(a, b)

/**
 * The longest recorded competitive chess game ran 269 moves, so a log carrying more than this many
 * events is not a game anyone played. The cap matters because the log detail screen renders one
 * composable Row per move inside a scrolling Column rather than a lazy list: without it, a crafted
 * backup with a hundred thousand MOVE events freezes the app the moment the log is opened.
 */
const val MAX_IMPORTED_EVENTS_PER_LOG = 2_000

/** Places under [MAX_IMPORTED_EVENTS_PER_LOG] kept for the events that end a game; see [eventFitsLog]. */
internal const val ENDING_EVENTS_HEADROOM = 8

/**
 * Whether a game's log holding [count] events takes [event]. A long game reaching the cap lost what
 * ended it -- its FLAG, its PHASE "Finished", its RESET -- since they come last; those keep the last
 * few places. The cap itself stands, since an import holds a log to it and would cut the same tail.
 */
internal fun eventFitsLog(count: Int, event: GameEvent): Boolean {
    val ending = event.eventType == "FLAG" || event.eventType == "RESET" || (event.eventType == "PHASE" && event.detail == "Finished")
    return count < if (ending) MAX_IMPORTED_EVENTS_PER_LOG else MAX_IMPORTED_EVENTS_PER_LOG - ENDING_EVENTS_HEADROOM
}

/*
 * Ceilings on the parts of an imported notebook that the UI composes eagerly.
 *
 * A drawing is rendered by rebuilding a Path from its points on every frame, and the notebook list
 * and note editors are plain Columns. The 10 MB the reader allows is a great many coordinates, and
 * the settings blob is re-encoded to DataStore on every later change, so an oversized import is
 * paid for again and again rather than once. These are deliberately far above anything a person
 * would produce by hand.
 */
/**
 * How many notes the notebook holds, enforced where notes are made as well as where they arrive.
 *
 * It used to be a ceiling on imports alone, while the notebook let a user go on adding notes past
 * it. sanitizeStoredSettings applies the same ceiling at every launch and new notes are appended
 * last, so the 501st note a user wrote was deleted the next time the app started -- with its media
 * left orphaned on disk. The screen now refuses the note instead, and a merging import stops at
 * the ceiling rather than filling the notebook past it.
 */
const val MAX_NOTEBOOK_NOTES = 500
internal const val MAX_IMPORTED_NOTES = MAX_NOTEBOOK_NOTES
private const val MAX_IMPORTED_PRESETS = 500
/**
 * The longest note or phase title, and the longest note text, the app keeps. Public so the screens
 * that write them stop there: the stored-settings check cuts anything longer at every launch, and
 * the fields used to accept it -- so a long paste was silently shortened the next day.
 */
const val MAX_NOTE_TITLE_CHARS = 200
const val MAX_NOTE_CONTENT_CHARS = 100_000
private const val MAX_IMPORTED_NOTE_TITLE_CHARS = MAX_NOTE_TITLE_CHARS
private const val MAX_IMPORTED_NOTE_CONTENT_CHARS = MAX_NOTE_CONTENT_CHARS
/** More pixels than any canvas is across. */
private const val MAX_DRAWING_SIDE_PX = 100_000f

/** The strokes a drawing keeps and the points a stroke keeps; public so the editor stops there. */
const val MAX_DRAWING_PATHS = 5_000
const val MAX_DRAWING_POINTS = 10_000
private const val MAX_IMPORTED_DRAWING_PATHS = MAX_DRAWING_PATHS
private const val MAX_IMPORTED_DRAWING_POINTS = MAX_DRAWING_POINTS

/**
 * A game has one time control, and a period or phase is a thing a person types in one at a time.
 * Both lists are rendered by a `forEachIndexed` inside a scrolling Column, one Card with several
 * text fields each, so a few hundred thousand of them is an unresponsive settings screen that
 * persists across restarts.
 */
internal const val MAX_IMPORTED_PERIODS = 64

/** Long enough for any detail this app writes. The row as a whole is bounded in bytes; see fitEventsToRow. */
internal const val MAX_IMPORTED_EVENT_DETAIL_CHARS = 256

/** Long enough for any event name this app writes; short enough not to be a payload. */
private const val MAX_IMPORTED_EVENT_TYPE_CHARS = 64

/** More than anyone has played, and far below what makes the history screen or the database suffer. */
internal const val MAX_IMPORTED_LOGS = 10_000

/** How many imported games are prepared and stored at a time; see updateSettings. */
internal const val IMPORT_BATCH = 200

/**
 * The shortest a Gong phase runs. The editor takes 0, and a phase of nothing ended on every tick:
 * the clock flipped between reflection and move ten times a second, logging a move, striking the
 * gong and speaking at each flip.
 */
internal const val MIN_GONG_PHASE_MS = 1_000L

/** An id this app makes is a UUID, 36 characters. */
private const val MAX_IMPORTED_ID_CHARS = 64

/** More results than any club night records; the scoreboard composes them all. */
const val MAX_SCOREBOARD_GAMES = 5_000

/** A result is "1 - 0" or a few words, a name a name. Public so the screen that takes them stops there. */
const val MAX_SCOREBOARD_TEXT_CHARS = 100

/** A month per move is already absurd; anything past it is a crafted value, not a slow player. */
internal const val MAX_IMPORTED_DURATION_MS = 30L * 24 * 60 * 60 * 1000

/** A move count no game reaches; the editor's field takes four digits. */
const val MAX_FIDE_MOVES = 9_999

/** The same for byoyomi's periods, block moves and progression, entered in the same kind of field. */
const val MAX_BYOYOMI_COUNT = 9_999

/** Long enough for any real SAN/USI/PDN move, short enough not to be a payload. */
internal const val MAX_MOVE_NOTATION_CHARS = 32

/**
 * Bounds the parts of an imported [GameLog] that [sanitizeImportedSettings] does not reach.
 *
 * Only `settings` used to be sanitized, which was the right call for the finding it answered (raw
 * file paths and note ids). But `events` and `initialPlayerStates` were passed through to Room
 * verbatim, and they now feed the statistics screen and its chart. Nothing there can escape the
 * sandbox -- [GameEvent] holds no path or URI -- so the exposure is denial of service and nonsense
 * arithmetic rather than data theft, which is why the limits below are generous rather than strict.
 */
// The id is deliberately left alone, unlike NotebookNote's and ScoreboardGame's. Keeping it is what
// makes restoring a backup idempotent, so a user who restores the same archive twice gets their
// history back rather than two of everything. An imported log carrying the id of a recorded game
// overwrites nothing: updateSettings skips an id already here, which stays the player's.
//
// Takes a log whose settings are already sanitised: the indices into its phases and periods are held
// to those lists, so read from the raw settings they could fit a list the sanitiser then replaced.
internal fun sanitizeImportedLog(log: GameLog): GameLog = log.copy(
    // Kept, as above -- unless it is no id this app could have made. Nothing bounded it, and it is
    // the row's primary key, stored and compared on every write of that game.
    id = if (log.id.length <= MAX_IMPORTED_ID_CHARS) log.id else java.util.UUID.randomUUID().toString(),
    // The history is trimmed by count keeping the newest rows by startTime, so an imported log
    // dated in the future ranks above every game played from then on: ten of them dated 2100, under
    // a limit of ten, and each new game was deleted by the trim that stored it. Nothing imported
    // can have started later than the moment it arrives.
    startTime = log.startTime.coerceIn(0L, System.currentTimeMillis()),
    events = log.events.take(MAX_IMPORTED_EVENTS_PER_LOG).map { event ->
        event.copy(
            // Neither of these was bounded. Characters are not bytes, though: the row itself is
            // held to what Room can read by fitEventsToRow, on the way into the database.
            eventType = event.eventType.take(MAX_IMPORTED_EVENT_TYPE_CHARS),
            detail = event.detail?.take(MAX_IMPORTED_EVENT_DETAIL_CHARS),
            // moveDurations() drops a MOVE with a null playerIndex while the log screen used to
            // keep it, so an out-of-range index desynchronised the two lists. Normalising here
            // means the display never has to guess.
            playerIndex = event.playerIndex?.takeIf { it in 1..4 },
            timeRemainingMs = event.timeRemainingMs?.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
            timeSpentMs = event.timeSpentMs?.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
            moveCount = event.moveCount?.coerceIn(0, MAX_IMPORTED_EVENTS_PER_LOG),
            moveNotation = event.moveNotation?.take(MAX_MOVE_NOTATION_CHARS),
        )
    },
    // The app supports at most four players, so a longer list can only come from outside it. Last
    // Games starts the clock from these states as they are: one per player, or none, which starts
    // from the settings instead -- a single state under four players built a one-player clock. And
    // each index into the game's phases or periods is held to them, since a phase or period change
    // indexed past the list and closed the app.
    initialPlayerStates = log.initialPlayerStates.take(4)
        .takeIf { it.size == playerCountKept(log.settings.numberOfPlayers) }.orEmpty()
        .mapIndexed { idx, state ->
            val own = log.settings.playerSettings(idx + 1)
            state.copy(
                timeRemainingMs = state.timeRemainingMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
                secondaryTimeMs = state.secondaryTimeMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
                delayRemainingMs = state.delayRemainingMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
                pauseTimeRemainingMs = state.pauseTimeRemainingMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
                initialTotalTimeMs = state.initialTotalTimeMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
                // The clocks a game starts with are not out, flagged, overrun or in byoyomi: Last
                // Games starts from these as they are, and a file that said otherwise opened a game
                // already lost.
                isOutOfTime = false,
                isNegative = false,
                hasFlagged = false,
                isInByoyomi = false,
                revealTimeUntilMs = state.revealTimeUntilMs.coerceIn(0L, MAX_IMPORTED_DURATION_MS),
                lastRevealPercentage = state.lastRevealPercentage.coerceIn(0, 101),
                currentPhaseIndex = state.currentPhaseIndex.coerceIn(0, (own.phases.size.coerceAtMost(MAX_IMPORTED_PERIODS) - 1).coerceAtLeast(0)),
                currentPeriodIndex = state.currentPeriodIndex.coerceIn(0, (own.fidePeriods.size.coerceAtMost(MAX_IMPORTED_PERIODS) - 1).coerceAtLeast(0)),
                byoyomiPeriodsRemaining = state.byoyomiPeriodsRemaining.coerceIn(0, MAX_BYOYOMI_COUNT),
                movesRemainingInPeriod = state.movesRemainingInPeriod.coerceIn(0, MAX_BYOYOMI_COUNT),
                currentByoyomiMovesGoal = state.currentByoyomiMovesGoal.coerceIn(0, MAX_BYOYOMI_COUNT),
                moveCount = state.moveCount.coerceIn(0, MAX_IMPORTED_EVENTS_PER_LOG),
            )
        },
)

/**
 * Saved presets from a backup, each one's settings through the same sanitiser an imported
 * configuration gets: applying a preset copies its time control onto the clock, so a crafted one
 * is exactly as dangerous as a crafted settings file. Presets never carry a notebook.
 */
internal fun sanitizeImportedPresets(context: android.content.Context, presets: List<SavedPreset>, cap: Int = MAX_IMPORTED_PRESETS): List<SavedPreset> =
    sanitizeImportedPresetsIn(context.filesDir, persistedReadGrants(context), presets, cap)

/** [sanitizeImportedPresets] by what it reads of the device, as [sanitizeSettingsIn] is. */
internal fun sanitizeImportedPresetsIn(filesDir: java.io.File, grants: Set<String>, presets: List<SavedPreset>, cap: Int): List<SavedPreset> {
    // A blank name showed as an empty tile, and as Delete ""?; such a preset is not worth keeping.
    // The newest, should a backup hold more than the cap: presets are saved in order, and taking the
    // first kept the oldest -- restored onto a new phone, the newest went under "Import successful".
    return presets.filter { it.name.isNotBlank() }.takeLast(cap).map { preset ->
        preset.copy(
            // Kept, so a restore onto the same device doubles nothing -- unless it is no id this
            // app could have made: it was unbounded, and it becomes a launcher shortcut's id.
            // Derived from the preset rather than drawn: this runs at every launch, and a random id
            // changed each time, so a pinned shortcut to such a preset broke at every restart.
            id = if (preset.id.isNotBlank() && preset.id.length <= MAX_IMPORTED_ID_CHARS) preset.id
                else java.util.UUID.nameUUIDFromBytes("${preset.name}|${preset.createdAt}".toByteArray()).toString(),
            name = preset.name.trim().take(MAX_PRESET_NAME_CHARS),
            settings = sanitizeSettingsIn(filesDir, preset.settings, freshNoteIds = true, grants = grants).copy(notebookNotes = emptyList()),
        )
    }
}

/** The fastest a Fast Move rate goes, as its slider does. */
const val MAX_FAST_MOVE_RATE = 20f

/**
 * The device's presets plus each restored one it does not already have, by id -- a preset keeps
 * its id through a backup, so restoring onto the same device doubles nothing, and nothing the user
 * saved since is lost.
 */
internal fun mergeImportedPresets(local: List<SavedPreset>, imported: List<SavedPreset>): List<SavedPreset> {
    val present = local.mapTo(HashSet()) { it.id }
    // Held to the cap an import applies, the device's own first: past it, restoring this backup
    // elsewhere kept the first 500 and silently dropped the newest.
    // Of the restored ones, the newest that fit; the device's own are kept whole.
    return local + imported.filter { present.add(it.id) }.takeLast((MAX_IMPORTED_PRESETS - local.size).coerceAtLeast(0))
}

/** A preset's name: what the tile has room for and then some; saving, renaming and restoring all hold to it. */
const val MAX_PRESET_NAME_CHARS = 200

/**
 * Omni settings from a backup. The engine already falls back to a default for every list it finds
 * empty, so what is bounded here is what the settings page composes from: one row per player, per
 * game, per round, per turn and per phase.
 *
 * Durations are held above as the clock's are. They were held to zero or more and no further: one
 * near the largest number there is overflowed as banked time was added to it.
 */
internal fun sanitizeImportedOmniSettings(settings: OmniSettings): OmniSettings = settings.copy(
    // The settings page's slider runs from 1 to 20.
    numberOfPlayers = settings.numberOfPlayers.coerceIn(1, 20),
    playerColors = settings.playerColors.take(20),
    globalDurationMs = settings.globalDurationMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
    gameDurationMs = settings.gameDurationMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
    interTurnPauseMs = settings.interTurnPauseMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
    interRoundPauseMs = settings.interRoundPauseMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
    interGamePauseMs = settings.interGamePauseMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
    launchCountdownMs = settings.launchCountdownMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
    games = settings.games.take(MAX_IMPORTED_PERIODS).map { game ->
        game.copy(
            name = game.name.take(MAX_IMPORTED_NOTE_TITLE_CHARS),
            durationMs = game.durationMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
            rounds = game.rounds.take(MAX_IMPORTED_PERIODS).map { round ->
                round.copy(
                    name = round.name.take(MAX_IMPORTED_NOTE_TITLE_CHARS),
                    durationMs = round.durationMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
                    turnDurationMs = round.turnDurationMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
                    fixedTurnPhases = round.fixedTurnPhases.take(MAX_IMPORTED_PERIODS).map { phase ->
                        phase.copy(name = phase.name.take(MAX_IMPORTED_NOTE_TITLE_CHARS), durationMs = phase.durationMs.coerceIn(0, MAX_IMPORTED_DURATION_MS))
                    },
                    customTurns = round.customTurns.take(MAX_IMPORTED_PERIODS).map { turn ->
                        turn.copy(
                            durationMs = turn.durationMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
                            phases = turn.phases.take(MAX_IMPORTED_PERIODS).map { phase ->
                                phase.copy(
                                    name = phase.name.take(MAX_IMPORTED_NOTE_TITLE_CHARS),
                                    durationMs = phase.durationMs.coerceIn(0, MAX_IMPORTED_DURATION_MS),
                                )
                            },
                        )
                    },
                )
            // A game needs a round, and the session a game: the wizard opens on the first of each, and
            // an empty list from a backup crashed it on every opening after the restore.
            }.ifEmpty { listOf(OmniRoundSettings()) },
        )
    }.ifEmpty { listOf(OmniGameSettings()) },
)

/**
 * The scoreboard with [imported]'s games added to [local]'s, a game already there -- same result at
 * the same moment -- not twice, and the local names kept. An import used to replace the scoreboard
 * outright: a friend's settings file "with games", or an older backup, wiped every game on it under
 * "Import successful", the loss the notebook merge was written to prevent.
 */
internal fun mergeImportedScoreboard(local: ScoreboardSession, imported: ScoreboardSession): ScoreboardSession {
    val seen = local.games.map { it.result to it.timestamp }.toHashSet()
    // Within the cap, the device's own first, as presets and notes are merged.
    // Of the imported ones, the newest that fit, as sanitizeImportedScoreboard keeps them.
    val added = imported.games.filter { seen.add(it.result to it.timestamp) }.takeLast((MAX_SCOREBOARD_GAMES - local.games.size).coerceAtLeast(0))
    return if (added.isEmpty()) local else local.copy(games = (local.games + added).sortedBy { it.timestamp })
}

// The ids were the only thing bounded: the number of games and the length of every string went
// straight into the stored settings and the scoreboard screen, which composes each game.
/**
 * The scoreboard was the one import channel reaching the UI with no validation at all.
 *
 * Its games live in memory rather than in Room, so unlike [GameLog] -- whose id is a primary key,
 * and whose uniqueness the database therefore enforces -- nothing else stops two imported games
 * from carrying the same id. The scoreboard list is keyed on that id, and Compose throws on a
 * duplicate key, so a crafted session would crash the screen the moment it was opened.
 *
 * Fresh ids on the way in, which is the same treatment [sanitizeImportedSettings] gives
 * [NotebookNote.id]. The games are held to [MAX_SCOREBOARD_GAMES], and it is the newest that are
 * kept: the list is oldest first, and taking its first five thousand dropped, at the next launch,
 * the games just played -- for good, since the next result saved the shortened list.
 *
 * The stored session goes through this too at every launch, since a restore is what usually wrote
 * it. Regenerating its ids there costs nothing: nothing refers to a scoreboard game by id but the
 * list's own keys.
 */
/**
 * What the two names defaulted to before they were empty. A store or a backup that still holds them
 * holds no name anyone typed -- the stored session passes through [sanitizeImportedScoreboard] at
 * each launch -- so they are read as empty, and the fields show their translated labels instead of
 * the English text in every language. A name typed by hand, "Player 1" among them on purpose, is
 * the one thing this cannot tell apart, and it is the rarer case.
 */
internal val OLD_DEFAULT_PLAYER_NAMES = "Player 1" to "Player 2"

internal fun sanitizeImportedScoreboard(session: ScoreboardSession): ScoreboardSession = session.copy(
    id = java.util.UUID.randomUUID().toString(),
    player1Name = session.player1Name.takeUnless { it == OLD_DEFAULT_PLAYER_NAMES.first }.orEmpty().take(MAX_SCOREBOARD_TEXT_CHARS),
    player2Name = session.player2Name.takeUnless { it == OLD_DEFAULT_PLAYER_NAMES.second }.orEmpty().take(MAX_SCOREBOARD_TEXT_CHARS),
    games = session.games.takeLast(MAX_SCOREBOARD_GAMES).map { game ->
        game.copy(id = java.util.UUID.randomUUID().toString(), result = game.result.take(MAX_SCOREBOARD_TEXT_CHARS))
    },
)
