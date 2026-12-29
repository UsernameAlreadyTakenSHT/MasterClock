package com.masterclock.app.logic

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Whatever a board sends, the chain that reads it throws nothing.
 *
 * The bytes come from another device over a radio or a cable, and nothing stands between a throw
 * in here and the app closing in the middle of a game: the tests of what each make sends are of
 * messages chosen by hand, each one a mistake somebody had already thought of.
 */
class BoardNoiseTest {

    private val makes = BoardProtocols.known

    private fun hearAll(make: BoardProtocol, chunks: List<ByteArray>): Int {
        val listener = BoardListener(make)
        return chunks.sumOf { listener.hear(it).size }
    }

    @Test
    fun `bytes at random are read by every make without a throw`() {
        val random = Random(20261223)
        for (make in makes) repeat(300) {
            hearAll(make, List(random.nextInt(1, 40)) { random.nextBytes(random.nextInt(0, 300)) })
        }
    }

    @Test
    fun `bytes that look like each make's own are read without a throw`() {
        // Noise seldom looks like a message. These do: drawn from the few values each make's
        // messages are built of, so that headers, lengths and separators turn up by the thousand.
        val random = Random(7)
        val alphabet = "0123456789 :\r\nsxmove abcdefgh+-".toByteArray(Charsets.US_ASCII).toList() +
            listOf(0x00, 0x01, 0x03, 0x07, 0x3D, 0x40, 0x7F, 0x80, 0x86, 0x8E, 0xFF).map { it.toByte() }
        for (make in makes) repeat(300) {
            hearAll(make, List(random.nextInt(1, 30)) { ByteArray(random.nextInt(0, 400)) { alphabet.random(random) } })
        }
    }

    @Test
    fun `a game with bytes changed, dropped and added is read without a throw`() {
        val random = Random(99)
        for (make in SimulatedBoard.makes) repeat(200) {
            val stream = SimulatedBoard.framesOf(make).flatMap { it.toList() }.toMutableList()
            repeat(random.nextInt(1, 12)) {
                val at = random.nextInt(stream.size)
                when (random.nextInt(3)) {
                    0 -> stream[at] = random.nextInt(256).toByte()
                    1 -> stream.removeAt(at)
                    else -> stream.add(at, random.nextInt(256).toByte())
                }
            }
            // In slices of any size, as a link hands them over.
            val chunks = mutableListOf<ByteArray>()
            var from = 0
            while (from < stream.size) {
                val to = minOf(stream.size, from + random.nextInt(1, 200))
                chunks += stream.subList(from, to).toByteArray()
                from = to
            }
            hearAll(make, chunks)
        }
    }

    @Test
    fun `a stream with no message in it is not kept for ever`() {
        // A make's framing waiting for an end that never comes: what is held stays bounded, and a
        // real message after it is still read.
        val neverEnds = ByteArray(1_000_000) { 'a'.code.toByte() }
        for (make in makes) {
            val framing = make.framing ?: continue
            val assembler = StreamAssembler(framing)
            // What is held, asked of the assembler: this counted what came back, which one keeping
            // the whole megabyte passes as well.
            neverEnds.toList().chunked(1_000).forEach { chunk ->
                assembler.offer(chunk.toByteArray())
                assertTrue("${make.name} holds ${assembler.heldBytes} bytes", assembler.heldBytes <= 4096)
            }
        }
        val dgt = BoardListener(DgtProtocol)
        dgt.hear(ByteArray(50_000) { 0x00 })
        dgt.hear(SimulatedBoard.frameOf(DgtProtocol, BoardPosition.STARTING))
        val pawnUp = SimulatedBoard.dgtSquare(52, BoardPosition.EMPTY)
        val pawnDown = SimulatedBoard.dgtSquare(36, 'P')
        assertTrue(dgt.hear(pawnUp).isEmpty())
        assertTrue(dgt.hear(pawnDown) == listOf("e2e4"))
    }
}
