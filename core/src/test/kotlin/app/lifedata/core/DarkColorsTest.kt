package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DarkColorsTest {
    private val card = 0xFF1D1F24

    @Test fun `every group's colour can be seen on a dark card`() {
        (CategoryTree.DEFAULTS.map { it.colorArgb } + Sleep.NODE.colorArgb).distinct().forEach { c ->
            assertTrue(DarkColors.contrast(DarkColors.of(c), card) >= 3.0, "%X becomes %X".format(c, DarkColors.of(c)))
        }
    }

    @Test fun `sleep and home are still two blues`() {
        val home = CategoryTree.DEFAULTS.first { it.id == CategoryTree.HOME_ID }.colorArgb
        assertTrue(DarkColors.contrast(DarkColors.of(home), DarkColors.of(Sleep.NODE.colorArgb)) > 1.4)
    }

    @Test fun `hue and faintness are kept`() {
        assertEquals(0xFF4A4F57, DarkColors.of(0xFFD9DADC))
        DarkColors.of(0xFFE07A2E).let { c -> assertTrue((c shr 16 and 0xFF) > (c shr 8 and 0xFF) && (c shr 8 and 0xFF) > (c and 0xFF)) }
        assertEquals(0xFF000000, DarkColors.of(0xFF3B6FD8) and 0xFF000000)
    }
}
