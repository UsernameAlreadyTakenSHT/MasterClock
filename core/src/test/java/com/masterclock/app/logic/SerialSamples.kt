package com.masterclock.app.logic

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random

/**
 * A value of the type [descriptor] describes, as the JSON it is stored in: every field present, each
 * list [listSize] long, every optional part there. Read off the serializer, so a field added to a
 * stored type is in the next sample without anyone remembering to put it there.
 */
@OptIn(ExperimentalSerializationApi::class)
internal fun sampleJson(descriptor: SerialDescriptor, r: Random, listSize: () -> Int = { 1 }): JsonElement = when (descriptor.kind) {
    SerialKind.ENUM -> JsonPrimitive(descriptor.getElementName(r.nextInt(descriptor.elementsCount)))
    PrimitiveKind.BOOLEAN -> JsonPrimitive(r.nextBoolean())
    PrimitiveKind.INT -> JsonPrimitive(r.nextInt(0, 10_000))
    PrimitiveKind.LONG -> JsonPrimitive(r.nextLong(0, 10_000_000))
    // Quarters, which a float holds exactly and writes back as it read them.
    PrimitiveKind.FLOAT -> JsonPrimitive(r.nextInt(0, 400) / 4f)
    PrimitiveKind.STRING -> JsonPrimitive("text-${r.nextInt(100_000)}")
    StructureKind.LIST -> JsonArray(List(listSize()) { sampleJson(descriptor.getElementDescriptor(0), r, listSize) })
    StructureKind.CLASS -> JsonObject(
        (0 until descriptor.elementsCount).associate { descriptor.getElementName(it) to sampleJson(descriptor.getElementDescriptor(it), r, listSize) }
    )
    // Keyed by a number in every stored type that has one, and a key is written as text.
    StructureKind.MAP -> JsonObject(
        List(listSize()) { r.nextInt(0, 100).toString() to sampleJson(descriptor.getElementDescriptor(1), r, listSize) }.toMap()
    )
    else -> error("No sample for ${descriptor.kind} in ${descriptor.serialName}")
}

private val WILD_INTS = listOf(Int.MIN_VALUE, -1, 0, 1, 2, 3, 4, 5, 64, 65, 9_999, 10_000, Int.MAX_VALUE)
private val WILD_LONGS = listOf(Long.MIN_VALUE, -1L, 0L, 1L, 1_000L, 600_000L, MAX_IMPORTED_DURATION_MS + 1, Long.MAX_VALUE - 1, Long.MAX_VALUE)
private val WILD_FLOATS = listOf(-1e30, -1.0, -0.0, 0.0, 0.5, 1.0, 20.5, 3e38)
private val WILD_STRINGS = listOf(
    "", " ", "a", "../../../databases/game_database", "/data/data/other.app/files/audio_1.mp4", "audio_abc.mp4",
    "image_abc.jpg", "video_abc.mp4", "content://media/external/audio/1", "file:///sdcard/a.mp3", "\u0000", "♟", "😀",
    "MOVE", "FLAG", "1-0", "Player 1", "x".repeat(300),
)
private val WRONG_TYPES = listOf(JsonPrimitive("text"), JsonPrimitive(7), JsonPrimitive(true), JsonArray(emptyList()), JsonObject(emptyMap()))

/**
 * What a file from anywhere may hold where [descriptor]'s type is expected: most of it sound, and
 * here and there the largest and smallest numbers, odd text, a list of hundreds, a value no version
 * knows, a field left out, nothing at all, or another type altogether. Not what an export writes:
 * what an import has to survive.
 */
@OptIn(ExperimentalSerializationApi::class)
internal fun wildJson(descriptor: SerialDescriptor, r: Random, listDepth: Int = 0): JsonElement {
    if (descriptor.isNullable && r.nextInt(6) == 0) return kotlinx.serialization.json.JsonNull
    // Rarely: one of these anywhere in the settings refuses the whole file, and a file refused asks
    // nothing of what keeps it.
    if (r.nextInt(20_000) == 0) return WRONG_TYPES.random(r)
    val plain = r.nextBoolean()
    fun size(): Int = when {
        r.nextInt(300) == 0 -> when (listDepth) { 0 -> r.nextInt(50, 700); 1 -> r.nextInt(20, 120); else -> 5 }
        r.nextInt(5) == 0 -> 0
        else -> r.nextInt(1, 4)
    }
    return when (descriptor.kind) {
        SerialKind.ENUM ->
            if (r.nextInt(25) == 0) JsonPrimitive("NOT_A_VALUE") else JsonPrimitive(descriptor.getElementName(r.nextInt(descriptor.elementsCount)))
        PrimitiveKind.BOOLEAN -> JsonPrimitive(r.nextBoolean())
        PrimitiveKind.INT -> if (r.nextInt(500) == 0) JsonPrimitive(3_000_000_000) else JsonPrimitive(if (plain) r.nextInt(0, 10_000) else WILD_INTS.random(r))
        PrimitiveKind.LONG -> JsonPrimitive(if (plain) r.nextLong(0, 10_000_000) else WILD_LONGS.random(r))
        // 1e39 is past what a float holds, and is refused as 3,000,000,000 is for an Int.
        PrimitiveKind.FLOAT -> if (r.nextInt(500) == 0) JsonPrimitive(1e39) else JsonPrimitive(if (plain) r.nextInt(0, 400) / 4.0 else WILD_FLOATS.random(r))
        PrimitiveKind.STRING -> JsonPrimitive(
            when {
                plain -> "text-${r.nextInt(100_000)}"
                r.nextInt(300) == 0 -> "y".repeat(150_000)
                else -> WILD_STRINGS.random(r)
            }
        )
        StructureKind.LIST -> JsonArray(List(size()) { wildJson(descriptor.getElementDescriptor(0), r, listDepth + 1) })
        StructureKind.MAP -> JsonObject(
            List(size().coerceAtMost(30)) { WILD_INTS.random(r).toString() to wildJson(descriptor.getElementDescriptor(1), r, listDepth + 1) }.toMap()
        )
        StructureKind.CLASS -> JsonObject(
            // A field that has a default is left out one time in twelve, as a file from an older version
            // leaves it out. One that has none -- a point's coordinate, a span's end -- hardly ever:
            // without it the whole file is refused, and a file refused asks nothing of what keeps it.
            (0 until descriptor.elementsCount).filter { r.nextInt(if (descriptor.isElementOptional(it)) 12 else 2_000) != 0 }
                .associate { descriptor.getElementName(it) to wildJson(descriptor.getElementDescriptor(it), r, listDepth) }
        )
        else -> error("No sample for ${descriptor.kind} in ${descriptor.serialName}")
    }
}
