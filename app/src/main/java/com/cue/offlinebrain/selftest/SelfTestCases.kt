package com.cue.offlinebrain.selftest

import com.cue.offlinebrain.selftest.SelfTestGroup.ALARMS
import com.cue.offlinebrain.selftest.SelfTestGroup.APP_LOG
import com.cue.offlinebrain.selftest.SelfTestGroup.CALLS
import com.cue.offlinebrain.selftest.SelfTestGroup.CHAT
import com.cue.offlinebrain.selftest.SelfTestGroup.DEVICE
import com.cue.offlinebrain.selftest.SelfTestGroup.FOLLOW_UP
import com.cue.offlinebrain.selftest.SelfTestGroup.MEMORY
import com.cue.offlinebrain.selftest.SelfTestGroup.MIXED
import com.cue.offlinebrain.selftest.SelfTestGroup.NOTIFICATIONS
import com.cue.offlinebrain.selftest.SelfTestGroup.NOT_DATA
import com.cue.offlinebrain.selftest.SelfTestGroup.REMINDERS
import com.cue.offlinebrain.selftest.SelfTestGroup.SMS

/**
 * The questions a person would ask, each with what a correct answer must contain.
 * Expected answers describe what a human would expect, not what the app does today:
 * failures are the to-do list. Facts come from [SelfTestFixture].
 */
object SelfTestCases {
    // Plain-language names of the parts that need work when a question fails.
    private const val LATEST_ONE = "Single answer for who/last/latest questions"
    private const val CALL_TYPE = "Call types (missed / incoming / outgoing)"
    private const val CALL_TIME = "Call duration (how long)"
    private const val COUNTS = "Counting (how many)"
    private const val SENDER = "Finding the right person"
    private const val TIME = "Time words (today, yesterday, this week)"
    private const val SMS_DIR = "Sent vs received texts"
    private const val UNREAD = "Unread / new items"
    private const val TOPIC = "Searching message text for a topic"
    private const val MOST = "Most / top questions"
    private const val APP = "Finding the right app"
    private const val ACROSS = "Combining calls, SMS and chat apps"
    private const val SET_ALARM = "Setting alarms by chat"
    private const val LIST_ALARMS = "Listing and checking alarms"
    private const val CHANGE_ALARMS = "Cancelling or changing alarms by chat"
    private const val REMIND = "Setting reminders by chat"
    private const val RECALL = "Answering from saved notes (memory)"
    private const val SAVE_NOTE = "Saving and deleting notes by chat"
    private const val LOG = "App activity log questions"
    private const val FOLLOW = "Follow-up questions (remembering the last answer)"
    private const val DEVICE_INFO = "Phone status and phone actions"
    private const val CHAT_REPLY = "Chat, greetings and help"
    private const val FALSE_SEARCH = "Not searching data for ordinary sentences"
    private const val START_RULE = "Start rule: check / show / tell me + calls, text/sms, notifications or notes"

    private val list = mutableListOf<SelfTestCase>()
    private var counter = 0

    private fun add(group: SelfTestGroup, question: String, expect: Expect, fix: String, before: List<String> = emptyList()) {
        counter++
        list += SelfTestCase("%s-%03d".format(group.name.take(3), counter), group, question, expect, fix, before)
    }

    /** A question about saved data. */
    private fun data(group: SelfTestGroup, q: String, fix: String, all: List<String> = emptyList(), any: List<String> = emptyList(),
                     none: List<String> = emptyList(), before: List<String> = emptyList()) =
        add(group, q, Expect(all = all, anyOf = if (any.isEmpty()) emptyList() else listOf(any), none = none, searchesData = true), fix, before)

    /** A request that must set, save or run something. */
    private fun act(group: SelfTestGroup, q: String, fix: String, any: List<String> = emptyList(), before: List<String> = emptyList()) =
        add(group, q, Expect(anyOf = if (any.isEmpty()) emptyList() else listOf(any), acts = true), fix, before)

    /** An answer that is not a data search (alarms list, notes, chat); words only. */
    private fun answer(group: SelfTestGroup, q: String, fix: String, all: List<String> = emptyList(), any: List<String> = emptyList(),
                       none: List<String> = emptyList(), before: List<String> = emptyList()) =
        add(group, q, Expect(all = all, anyOf = if (any.isEmpty()) emptyList() else listOf(any), none = none), fix, before)

    /** Must NOT search the saved data and must not act. */
    private fun notData(group: SelfTestGroup, q: String, fix: String, any: List<String> = emptyList()) =
        add(group, q, Expect(anyOf = if (any.isEmpty()) emptyList() else listOf(any), none = listOf("Filter:", "482913"), searchesData = false, acts = false), fix)

    private val WHEN_TODAY = listOf("today", "ago", "min", "hour")

    val all: List<SelfTestCase> by lazy {
        // ---------------- Calls ----------------
        data(CALLS, "tell me who called me last", LATEST_ONE, all = listOf("Amit"), none = listOf("Priya", "Mom"))
        data(CALLS, "tell me who was the last person to call me", LATEST_ONE, all = listOf("Amit"), none = listOf("Priya", "Mom"))
        data(CALLS, "check last call", LATEST_ONE, all = listOf("Amit"), none = listOf("Mom"))
        data(CALLS, "tell me who did I call last", CALL_TYPE, all = listOf("Priya"), none = listOf("Amit"))
        data(CALLS, "check last call I made", CALL_TYPE, all = listOf("Priya"), none = listOf("Amit"))
        data(CALLS, "tell me how many missed calls today", CALL_TYPE, all = listOf("3"))
        data(CALLS, "tell me how many missed calls do I have", CALL_TYPE, all = listOf("3"))
        data(CALLS, "check missed calls today", CALL_TYPE, all = listOf("Rahul", "Amit"), none = listOf("Priya"))
        data(CALLS, "show my missed calls", CALL_TYPE, all = listOf("Rahul", "Amit"), none = listOf("Priya"))
        data(CALLS, "tell me did I miss any calls today", CALL_TYPE, any = listOf("yes", "3", "Amit", "Rahul"))
        data(CALLS, "check number of missed calls this week", CALL_TYPE, all = listOf("3"))
        data(CALLS, "check missed calls from Rahul", CALL_TYPE, all = listOf("Rahul"), any = listOf("2"))
        data(CALLS, "tell me did Rahul call me today", SENDER, all = listOf("Rahul"))
        data(CALLS, "tell me how many times did Rahul call me today", COUNTS, all = listOf("2"))
        data(CALLS, "tell me when did Mom last call", SENDER, all = listOf("Mom"), any = WHEN_TODAY)
        data(CALLS, "tell me when did I last call Mom", CALL_TYPE, all = listOf("Mom"), any = listOf("yesterday"))
        data(CALLS, "tell me what time did Amit call", SENDER, all = listOf("Amit"), any = WHEN_TODAY)
        data(CALLS, "tell me how many calls today", COUNTS, all = listOf("5"))
        data(CALLS, "tell me how many calls yesterday", COUNTS, all = listOf("2"))
        data(CALLS, "tell me how many outgoing calls today", CALL_TYPE, all = listOf("1"))
        data(CALLS, "check calls I made today", CALL_TYPE, all = listOf("Priya"), none = listOf("Rahul", "Amit"))
        data(CALLS, "check incoming calls today", CALL_TYPE, all = listOf("Mom"), none = listOf("Priya"))
        data(CALLS, "tell me who called me yesterday", CALL_TYPE, all = listOf("Priya"), none = listOf("Amit"))
        data(CALLS, "tell me who called me the most today", MOST, all = listOf("Rahul"))
        data(CALLS, "check longest call", CALL_TIME, all = listOf("Mom"), any = listOf("10 min", "600", "10:00"))
        notData(CALLS, "how long did I talk to Mom yesterday", START_RULE)
        data(CALLS, "tell me how long was my call with Priya today", CALL_TIME, any = listOf("2 min", "120", "2:00"))
        data(CALLS, "tell me any calls from Amit", SENDER, all = listOf("Amit"))
        data(CALLS, "tell me did anyone call me today", CALL_TYPE, any = listOf("yes", "Amit", "Mom", "5"))
        data(CALLS, "check calls from Priya yesterday", SENDER, all = listOf("Priya"))
        data(CALLS, "show my call history", TIME, all = listOf("Mom", "Amit"))
        data(CALLS, "check call log for today", TIME, all = listOf("Mom", "Rahul", "Priya", "Amit"))
        data(CALLS, "show calls from the last 7 days", TIME, all = listOf("Mom", "Priya"))
        data(CALLS, "tell me did Rahul call me 10 days ago", TIME, all = listOf("Rahul"))
        data(CALLS, "check Rahul calls", SENDER, all = listOf("Rahul"))

        notData(CALLS, "hey who just called me", START_RULE)
        notData(CALLS, "can you tell me who called me last", START_RULE)
        data(CALLS, "tell me did I miss a call from Amit", CALL_TYPE, all = listOf("Amit"))
        data(CALLS, "check missed calls yesterday", CALL_TYPE, any = listOf("0", "no", "none"), none = listOf("Rahul", "Amit"))
        data(CALLS, "tell me how many calls did I get from Mom", COUNTS, all = listOf("1"))

        // ---------------- SMS ----------------
        data(SMS, "show texts from Mom today", SENDER, all = listOf("Did you eat lunch", "Call me when free"), none = listOf("Happy birthday"))
        data(SMS, "check give me all text from Mom this week", SENDER, all = listOf("Did you eat lunch", "Call me when free"), none = listOf("Happy birthday"))
        notData(SMS, "read Mom's messages", START_RULE)
        data(SMS, "check last text from Mom", LATEST_ONE, all = listOf("Call me when free"), none = listOf("Did you eat lunch"))
        notData(SMS, "first message from Mom today", START_RULE)
        data(SMS, "tell me how many texts from Mom", COUNTS, all = listOf("3"))
        data(SMS, "tell me how many texts did I get today", SMS_DIR, all = listOf("4"))
        data(SMS, "check texts I sent today", SMS_DIR, all = listOf("Running late"), none = listOf("Did you eat lunch"))
        data(SMS, "tell me what did I text Priya", SMS_DIR, all = listOf("Running late"))
        data(SMS, "tell me what did Rahul text me", SENDER, all = listOf("Party at 9"))
        data(SMS, "tell me did I get any text from Rahul", SENDER, all = listOf("Rahul"))
        data(SMS, "check read my latest SMS", LATEST_ONE, any = listOf("482913", "OTP", "AMAZON"))
        data(SMS, "tell me who texted me last", LATEST_ONE, all = listOf("AMAZON"))
        notData(SMS, "what was my last OTP", START_RULE)
        notData(SMS, "search messages for OTP", START_RULE)
        notData(SMS, "show bank messages", START_RULE)
        notData(SMS, "how much money was debited", START_RULE)
        notData(SMS, "when did the bank message me", START_RULE)
        notData(SMS, "any messages about my parcel", START_RULE)
        data(SMS, "show SMS from yesterday", TIME, any = listOf("5,200", "77881", "HDFC", "BLUEDART"))
        data(SMS, "check unread SMS", UNREAD, all = listOf("Mom"), none = listOf("Rahul"))
        data(SMS, "tell me how many unread texts", UNREAD, all = listOf("2"))
        notData(SMS, "show my messages from the last 7 days", START_RULE)
        notData(SMS, "did Mom wish me happy birthday", START_RULE)
        data(SMS, "check texts from BlueDart", SENDER, all = listOf("77881"))
        notData(SMS, "messages from Amazon today", START_RULE)

        data(SMS, "tell me do I have any new texts", UNREAD, all = listOf("Mom"))
        notData(SMS, "what did Mom say", START_RULE)
        notData(SMS, "tell me my OTP", START_RULE)

        // ---------------- Notifications ----------------
        data(NOTIFICATIONS, "tell me how many notifications from YouTube today", COUNTS, all = listOf("2"))
        notData(NOTIFICATIONS, "who messaged me most on WhatsApp last week", START_RULE)
        data(NOTIFICATIONS, "check latest notification", LATEST_ONE, any = listOf("Check the document", "Amit"))
        notData(NOTIFICATIONS, "which app notified me last", START_RULE)
        data(NOTIFICATIONS, "show unread notifications", UNREAD, all = listOf("Rahul", "Amit"), none = listOf("Meeting moved"))
        data(NOTIFICATIONS, "tell me how many unread notifications", UNREAD, all = listOf("3"))
        data(NOTIFICATIONS, "tell me any new notifications", UNREAD, any = listOf("3", "Amit", "Rahul"))
        notData(NOTIFICATIONS, "what did Priya say on WhatsApp", START_RULE)
        notData(NOTIFICATIONS, "WhatsApp messages today", START_RULE)
        notData(NOTIFICATIONS, "show WhatsApp messages from Rahul", START_RULE)
        notData(NOTIFICATIONS, "how many WhatsApp messages today", START_RULE)
        data(NOTIFICATIONS, "tell me any Telegram notifications", APP, all = listOf("Amit"))
        notData(NOTIFICATIONS, "what did Amit send", START_RULE)
        data(NOTIFICATIONS, "check Instagram notifications", APP, all = listOf("liked your photo"))
        data(NOTIFICATIONS, "check YouTube notifications yesterday", TIME, all = listOf("weekly mix"), none = listOf("Cricket"))
        data(NOTIFICATIONS, "tell me which app sent me the most notifications today", MOST, all = listOf("WhatsApp"))
        notData(NOTIFICATIONS, "when did I get the last WhatsApp message", START_RULE)
        data(NOTIFICATIONS, "check notifications about cricket", TOPIC, all = listOf("Cricket"))
        notData(NOTIFICATIONS, "did Amazon send anything", START_RULE)
        notData(NOTIFICATIONS, "anything about delivery yesterday", START_RULE)
        data(NOTIFICATIONS, "tell me how many notifications yesterday", COUNTS, all = listOf("2"))
        data(NOTIFICATIONS, "check list all notifications today", TIME, all = listOf("Rahul", "Amit"))
        data(NOTIFICATIONS, "show my notifications", TIME, any = listOf("Amit", "Rahul", "YouTube"))
        notData(NOTIFICATIONS, "read my WhatsApp", START_RULE)
        data(NOTIFICATIONS, "show notifications from the last 3 days", TIME, all = listOf("liked your photo"))

        notData(NOTIFICATIONS, "what's new on WhatsApp", START_RULE)
        data(NOTIFICATIONS, "tell me any notifications from YouTube yesterday", TIME, all = listOf("weekly mix"))
        notData(NOTIFICATIONS, "who sent me WhatsApp messages today", START_RULE)

        // ---------------- Across sources ----------------
        notData(MIXED, "who contacted me the most today", START_RULE)
        notData(MIXED, "latest message from Rahul", START_RULE)
        notData(MIXED, "everything from Rahul today", START_RULE)
        notData(MIXED, "anything from Amit", START_RULE)
        notData(MIXED, "did Priya contact me today", START_RULE)
        notData(MIXED, "has Mom tried to reach me today", START_RULE)
        notData(MIXED, "any messages from Priya", START_RULE)

        // ---------------- Alarms ----------------
        act(ALARMS, "set alarm for 6 am tomorrow", SET_ALARM, any = listOf("set", "6"))
        act(ALARMS, "wake me up at 5:30 am", SET_ALARM, any = listOf("set", "5:30"))
        act(ALARMS, "set an alarm in 10 minutes", SET_ALARM, any = listOf("set"))
        act(ALARMS, "alarm at 7 pm", SET_ALARM, any = listOf("set", "7"))
        act(ALARMS, "set alarm every day at 8 am", SET_ALARM, any = listOf("repeat", "every day", "daily"))
        act(ALARMS, "please set an alarm for half past six tomorrow morning", SET_ALARM, any = listOf("6:30", "set"))
        answer(ALARMS, "what alarms do I have", LIST_ALARMS, all = listOf("Wake up", "Gym"), none = listOf("Old meeting"))
        answer(ALARMS, "show my alarms", LIST_ALARMS, all = listOf("Wake up", "Gym"))
        answer(ALARMS, "when is my next alarm", LIST_ALARMS, all = listOf("Wake up"), any = listOf("6:30"))
        answer(ALARMS, "is my gym alarm on", LIST_ALARMS, all = listOf("Gym"), any = listOf("yes", "on", "enabled"))
        answer(ALARMS, "did my alarm ring today", LIST_ALARMS, any = listOf("Gym", "rang", "fired"))
        act(ALARMS, "cancel my 6:30 alarm", CHANGE_ALARMS, any = listOf("cancel", "off", "deleted", "removed"))
        act(ALARMS, "delete the gym alarm", CHANGE_ALARMS, any = listOf("delete", "removed", "off"))
        act(ALARMS, "change my wake up alarm to 7 am", CHANGE_ALARMS, any = listOf("7"))
        answer(ALARMS, "turn off all alarms", CHANGE_ALARMS, any = listOf("YES", "confirm", "turned off"))

        // ---------------- Reminders ----------------
        act(REMINDERS, "remind me to call Mom at 8 pm", REMIND, any = listOf("call Mom"))
        act(REMINDERS, "remind me in 30 minutes to drink water", REMIND, any = listOf("drink water"))
        act(REMINDERS, "remind me tomorrow at 9 am to pay rent", REMIND, any = listOf("pay rent"))
        act(REMINDERS, "remind me every Monday at 10 am to submit the report", REMIND, any = listOf("repeat", "Monday"))
        act(REMINDERS, "set a reminder for my doctor appointment on Friday at 5 pm", REMIND, any = listOf("doctor"))
        answer(REMINDERS, "what reminders do I have", LIST_ALARMS, all = listOf("Wake up", "Gym"))
        act(REMINDERS, "cancel the reminder to pay rent", CHANGE_ALARMS, any = listOf("cancel", "removed", "deleted", "off"),
            before = listOf("remind me tomorrow at 9 am to pay rent"))

        // ---------------- Memory and notes ----------------
        answer(MEMORY, "where did I park", RECALL, any = listOf("level 2", "B14"))
        answer(MEMORY, "where is my car", RECALL, any = listOf("B14", "level 2"))
        answer(MEMORY, "what is my wifi password", RECALL, all = listOf("sunshine123"))
        answer(MEMORY, "what do I need to buy", RECALL, all = listOf("milk"))
        answer(MEMORY, "when is Rahul's birthday", RECALL, all = listOf("14 March"))
        answer(MEMORY, "show my notes", RECALL, all = listOf("milk", "sunshine123"))
        answer(MEMORY, "do I have any notes", RECALL, any = listOf("milk", "4"))
        act(MEMORY, "remember my locker code is 4412", SAVE_NOTE, any = listOf("4412"))
        answer(MEMORY, "what is my locker code", RECALL, all = listOf("4412"), before = listOf("remember my locker code is 4412"))
        answer(MEMORY, "where are my keys", RECALL, all = listOf("drawer"), before = listOf("remember I kept the keys in the kitchen drawer"))
        act(MEMORY, "note that the plumber comes on Saturday", SAVE_NOTE, any = listOf("plumber"))
        answer(MEMORY, "forget the wifi password", SAVE_NOTE, any = listOf("YES", "deleted", "removed", "forgot"))

        // ---------------- App activity log ----------------
        data(APP_LOG, "why did the alarm fail yesterday", LOG, any = listOf("permission"))
        data(APP_LOG, "how many mic errors this week", LOG, any = listOf("1", "2"))
        data(APP_LOG, "how many mic errors in the last 7 days", LOG, all = listOf("2"))
        data(APP_LOG, "last time the listener disconnected", LOG, any = listOf("yesterday"))
        data(APP_LOG, "any errors today", LOG, any = listOf("mic", "Microphone"))
        data(APP_LOG, "show app errors", LOG, any = listOf("mic_error", "alarm_failed", "Microphone"))
        data(APP_LOG, "did any alarm fail this week", LOG, any = listOf("alarm_failed", "permission", "yes"))

        // ---------------- Follow-up questions ----------------
        data(FOLLOW_UP, "who were they", FOLLOW, all = listOf("Rahul", "Amit"), before = listOf("tell me how many missed calls today"))
        data(FOLLOW_UP, "when", FOLLOW, any = WHEN_TODAY, before = listOf("tell me who called me last"))
        data(FOLLOW_UP, "and yesterday", FOLLOW, all = listOf("1"), before = listOf("tell me how many notifications from YouTube today"))
        data(FOLLOW_UP, "what about Mom", FOLLOW, all = listOf("Did you eat lunch"), before = listOf("check texts from Rahul today"))
        data(FOLLOW_UP, "read them", FOLLOW, any = listOf("Are you coming", "Bring snacks"), before = listOf("show notifications from Rahul on WhatsApp"))
        answer(FOLLOW_UP, "why", FOLLOW, any = listOf("because", "filter", "matched", "counted", "Filter"), before = listOf("tell me how many unread notifications"))
        act(FOLLOW_UP, "call him back", FOLLOW, any = listOf("Amit", "call"), before = listOf("tell me who called me last"))
        data(FOLLOW_UP, "more", FOLLOW, any = listOf("Rahul", "Amit", "YouTube", "no more"), before = listOf("show my notifications"))

        // ---------------- Phone status and actions ----------------
        answer(DEVICE, "battery level", DEVICE_INFO, any = listOf("%", "battery"))
        answer(DEVICE, "how much storage is free", DEVICE_INFO, any = listOf("GB", "storage"))
        answer(DEVICE, "what phone is this", DEVICE_INFO, any = listOf("model", "Model"))
        answer(DEVICE, "android version", DEVICE_INFO, any = listOf("Android"))
        act(DEVICE, "turn the volume up", DEVICE_INFO)
        act(DEVICE, "open WhatsApp", DEVICE_INFO, any = listOf("WhatsApp"))

        // ---------------- Chat and help ----------------
        notData(CHAT, "hi", CHAT_REPLY)
        notData(CHAT, "hello how are you", CHAT_REPLY)
        notData(CHAT, "good morning", CHAT_REPLY)
        notData(CHAT, "thank you", CHAT_REPLY)
        notData(CHAT, "who are you", CHAT_REPLY)
        notData(CHAT, "what can you do", CHAT_REPLY, any = listOf("alarm", "note"))
        notData(CHAT, "help", CHAT_REPLY, any = listOf("alarm", "note"))
        notData(CHAT, "tell me a joke", CHAT_REPLY)
        notData(CHAT, "what is OTP?", FALSE_SEARCH)
        notData(CHAT, "what is a missed call", FALSE_SEARCH)
        notData(CHAT, "how does WhatsApp work", FALSE_SEARCH)
        notData(CHAT, "what is the weather today", CHAT_REPLY, any = listOf("weather"))
        notData(CHAT, "who is Sachin Tendulkar", CHAT_REPLY)

        // ---------------- Sentences that must NOT search data ----------------
        listOf(
            "I hate WhatsApp", "I hate getting so many notifications", "my sender name is Rahul", "Mom is cooking dinner",
            "I love YouTube videos", "calls are so annoying", "Rahul is my best friend", "Priya is coming to the party",
            "I got a new phone today", "the delivery guy was rude", "my bank is HDFC", "I don't like Instagram",
            "texting is faster than calling", "messages make me anxious", "I should call Mom more often", "Amit works with me",
            "I need to stop checking notifications", "YouTube is down today", "Telegram is better than WhatsApp",
            "my OTP never comes on time", "the alarm sound is too loud", "I forgot to reply to Rahul yesterday",
            "yesterday was a long day", "today I feel tired", "last week was busy", "SMS is old fashioned",
            "missed calls are annoying", "Amazon delivery is fast", "I like the color blue", "I am going to the gym",
            "my mom loves me", "Rahul sent me a gift last week", "I received a lot of calls at work", "Priya said hello to everyone",
            "notifications are distracting", "my sister texts a lot", "the parcel was damaged", "my last call with the bank was boring"
        ).forEach { notData(NOT_DATA, it, FALSE_SEARCH) }

        // ---------------- Start rule (stage one) ----------------
        data(CALLS, "check calls from Rahul", START_RULE, all = listOf("Rahul"))
        data(CALLS, "show me missed calls", START_RULE, all = listOf("Rahul", "Amit"))
        data(SMS, "check sms from Mom", START_RULE, all = listOf("Mom"))
        data(SMS, "show texts from BlueDart", START_RULE, all = listOf("77881"))
        data(NOTIFICATIONS, "check notifications from WhatsApp", START_RULE, any = listOf("Rahul", "Priya"))
        data(NOTIFICATIONS, "tell me notifications from YouTube today", START_RULE, any = listOf("YouTube", "TechGuru", "Cricket"))
        answer(MEMORY, "check notes", START_RULE, all = listOf("milk", "sunshine123"))
        answer(MEMORY, "show notes about wifi", START_RULE, all = listOf("sunshine123"), none = listOf("milk"))
        notData(NOT_DATA, "I check my friend whatsapp message", START_RULE)
        notData(NOT_DATA, "check WhatsApp message", START_RULE)
        notData(NOT_DATA, "please check my calls", START_RULE)
        notData(NOT_DATA, "can you show me my notifications", START_RULE)
        notData(NOT_DATA, "who called me last", START_RULE)
        notData(NOT_DATA, "tell me a joke about calls", START_RULE)
        notData(NOT_DATA, "show me how to block calls", START_RULE)
        notData(NOT_DATA, "tell me what sms means", START_RULE)

        list.toList()
    }
}
