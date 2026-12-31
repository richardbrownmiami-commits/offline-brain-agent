package com.cue.offlinebrain.lang

/**
 * Last touch on a chat answer: everyday replies (hello, thanks, "note saved", "I don't know") get a varied
 * English or Hinglish wording, and the answer opens with a line that matches the user's mood. Facts inside the
 * answer are never changed.
 */
object ReplyStyle {
    private const val UNKNOWN = "I don't know how to handle that with my local rules. Try a built-in skill or add a trigger phrase in Settings."
    private val NOTE_SAVED = Regex("^Saved a note: “(.*)”\\. It stays in the encrypted database on this device\\.$", RegexOption.DOT_MATCHES_ALL)

    fun restyle(text: String, phrasing: Phrasing, isSmallTalk: Boolean): String {
        if (phrasing.variety.fixed) return text
        val body = everyday(text, phrasing)
        if (isSmallTalk) return body
        val opener = phrasing.moodOpener() ?: return body
        return "$opener\n$body"
    }

    private fun everyday(text: String, p: Phrasing): String {
        when (text) {
            "Hello! How can I help?", "Hey! How can I help?" -> return p.pick("hello",
                listOf("Hello! How can I help?", "Hi there! What can I do for you?", "Hey! What do you need?", "Hello! Ask me about your calls, texts, notifications or notes."),
                listOf("Namaste! Batao, kya madad karun?", "Hello! Kya dekhna hai aaj?", "Haan ji, boliye. Kya chahiye?", "Hi! Calls, SMS, notification ya notes, kuch bhi poochho."))
            "You're welcome!", "You're very welcome!" -> return p.pick("thanks",
                listOf("You're welcome!", "Anytime!", "Glad I could help!", "No problem at all."),
                listOf("Koi baat nahi!", "Aapka swagat hai!", "Kabhi bhi, bas bolo!", "Arre, koi baat nahi."))
            "I'm doing well, thanks for asking! How can I help you?", "Going well, thanks! How can I help?" -> return p.pick("howareyou",
                listOf("I'm doing well, thanks for asking! How can I help you?", "All good here! What can I do for you?", "Doing great, thanks! What do you need?"),
                listOf("Main badhiya hoon, aap batao?", "Sab theek! Aapki kya madad karun?", "Mast hoon! Bolo, kya dekhna hai?"))
        }
        if (text.startsWith(UNKNOWN)) {
            val rest = text.removePrefix(UNKNOWN)
            return p.pick("unknown",
                listOf(UNKNOWN, "I didn't catch that one. My offline rules don't cover it yet. Try a built-in skill or add a trigger phrase in Settings.",
                    "Hmm, I can't handle that on this phone yet. Try a built-in skill or add a trigger phrase in Settings.",
                    "That one's beyond my offline rules for now. Try a built-in skill or add a trigger phrase in Settings."),
                listOf("Ye abhi mujhe samajh nahi aaya, mere offline rules mein nahi hai. Settings mein trigger phrase add kar sakte ho.",
                    "Sorry, ye wala main abhi nahi kar sakta. Settings mein trigger phrase add karke sikha sakte ho.",
                    "Hmm, iska jawab abhi mere paas nahi hai. Koi built-in skill try karo ya Settings mein phrase sikhao.")) + rest
        }
        NOTE_SAVED.matchEntire(text)?.let { m ->
            val note = m.groupValues[1]
            return p.pick("note",
                listOf(text, "Got it, noted: “$note”.", "Noted: “$note”. Saved safely on this phone.", "I'll remember that: “$note”."),
                listOf("Yaad rakh liya: “$note”.", "Note save ho gaya: “$note”.", "Theek hai, likh liya: “$note”."))
        }
        return text
    }
}
