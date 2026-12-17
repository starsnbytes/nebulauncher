package dev.nebulauncher.ui.sharing

import com.google.zxing.WriterException
import dev.nebulauncher.widgets.sharing.Share
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ShareQrTest {
    private fun link(length: Int) = (Share.LINK + Share.PREFIX).let { it + "A".repeat(length - it.length) }

    @Test fun theLongestLinkThatFitsMakesACode() {
        assertEquals(181, qrCode(link(Share.MAX_LINK)).width)
    }

    @Test fun oneCharacterMoreDoesnt() {
        assertThrows(WriterException::class.java) { qrCode(link(Share.MAX_LINK + 1)) }
    }

    @Test fun aPastedLinkMakesASmallCode() {
        assert(qrCode(Share.pasteLink("XXXXXXXXX")).width < 50)
    }
}
