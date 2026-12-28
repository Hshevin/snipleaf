@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package pinleaf

import kotlin.test.*
import pinleaf.host.PL_TEST

class HiddenWindowsTest {
    @Test fun privatePasteboardAndHiddenPanels() {
        assertEquals(0, runDesktop(PL_TEST.toInt()))
    }
}
