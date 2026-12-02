package desu.inugram.core.translate

object PersianText {
    private val links = Regex("https?://\\S+|[@#]\\w+")
    private val arabicScript = Regex("[\\u0600-\\u06ff\\u0750-\\u077f\\u08a0-\\u08ff]+")
    private const val PERSIAN_ONLY = "پچژگکی"
    private const val ARABIC_ONLY = "يكةىأإؤئ"

    /** Most letters are Arabic script, and the text is not plainly Arabic. Needs no language detector. */
    fun isMostly(text: String): Boolean {
        val words = links.replace(text, " ")
        val letters = words.count { it.isLetter() }
        val scripted = arabicScript.findAll(words).joinToString("") { it.value }
        if (letters == 0 || scripted.count { it.isLetter() } * 2 < letters) return false
        return scripted.any { it in PERSIAN_ONLY } || scripted.none { it in ARABIC_ONLY }
    }
}
