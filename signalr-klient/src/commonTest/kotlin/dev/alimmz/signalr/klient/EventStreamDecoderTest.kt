package dev.alimmz.signalr.klient

import kotlin.test.*

class EventStreamDecoderTest {
    private fun decode(input: String): List<String> = buildList {
        val decoder = EventStreamDecoder()
        for (byte in input.encodeToByteArray()) decoder.accept(byte)?.let { add(it) }
    }

    @Test fun decodesUtf8AndMixedLineEndings() {
        assertEquals(listOf("سلام 🌊", "two", "three"),
            decode("\uFEFFdata: سلام 🌊\r\n\r\ndata:two\r\rdata: three\n\n"))
    }

    @Test fun handlesCommentsAndMultilineData() {
        assertEquals(listOf(" one\n\nthree"),
            decode(": connected\n\nid: 9\nevent: message\ndata:  one\ndata\n: note\ndata:three\n\ndata: incomplete\n"))
    }

    @Test fun preservesSignalRFramingAcrossEvents() {
        val framer = Framer()
        val events = decode("data: {\n\ndata: }${RS}${PING}${RS}\n\n")
        assertEquals(listOf("{}", PING), events.flatMap(framer::feed))
    }

    @Test fun rejectsOversizedUnterminatedEvent() {
        val decoder = EventStreamDecoder()
        val bytes = ("data:" + "a".repeat(1024) + "\n").encodeToByteArray()
        assertFailsWith<IllegalArgumentException> {
            repeat(1025) { for (byte in bytes) decoder.accept(byte) }
        }
    }
}
