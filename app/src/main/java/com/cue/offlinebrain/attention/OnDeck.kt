package com.cue.offlinebrain.attention

import java.util.Locale

/** Fixed phrases that ask what is waiting on the Needs attention page ("what's on deck?"). */
object OnDeck {
    private val PHRASES = Regex(
        "^(?:hey |ok |so )?(?:what(?:'?s| is| are)? |whats |anything )?(?:on (?:the |my )?deck|(?:needs?|need) (?:my )?attention|pending for me|on my plate)" +
            "(?: today| now| for me)?\\??$"
    )
    private val EXTRA = setOf("what needs attention", "what needs my attention", "needs attention", "show needs attention", "open needs attention", "anything pending", "what's pending", "whats pending", "what is pending")

    fun matches(text: String): Boolean {
        val t = text.lowercase(Locale.ROOT).replace('’', '\'').replace(Regex("[!.?]+$"), "").replace(Regex("\\s+"), " ").trim()
        return t in EXTRA || PHRASES.matches(t)
    }
}
