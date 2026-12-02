package desu.inugram.core.translate

import kotlin.test.Test
import kotlin.test.assertEquals

class PersianTextTest {
    @Test
    fun persian_text_is_told_from_the_rest() {
        assertEquals(true, PersianText.isMostly("این پیام فارسی است"))
        assertEquals(true, PersianText.isMostly("سلام"))
        assertEquals(true, PersianText.isMostly("https://example.com سلام دوست"))
        assertEquals(false, PersianText.isMostly("Hello world"))
        assertEquals(false, PersianText.isMostly("Hola, ¿cómo estás?"))
        assertEquals(false, PersianText.isMostly("مرحبا بكم في القناة"))
        assertEquals(false, PersianText.isMostly("سلام hello"))
        assertEquals(false, PersianText.isMostly(""))
    }
}
