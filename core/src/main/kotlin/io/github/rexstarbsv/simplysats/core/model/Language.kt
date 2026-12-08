// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import java.util.Locale

/** The Language choice: follow the phone (the default) or one of the eight languages. [tag] is the BCP 47 tag the app applies. */
enum class LanguageChoice(val tag: String?) {
    SYSTEM(null),
    ENGLISH("en"),
    GERMAN("de"),
    SPANISH("es"),
    FRENCH("fr"),
    JAPANESE("ja"),
    PORTUGUESE("pt"),
    RUSSIAN("ru"),
    CHINESE("zh-CN"),
    ;

    /** The locale this choice asks for, or null to keep the phone's. */
    val locale: Locale? get() = tag?.let { Locale.forLanguageTag(it) }

    companion object {
        /** The stored tag back to a choice; anything unknown or missing means follow the phone. */
        fun fromTag(tag: String?): LanguageChoice = values().firstOrNull { it.tag != null && it.tag == tag } ?: SYSTEM

        /**
         * The language the app's texts are in when the app runs in [locale]: one of the seven translations, or English
         * (the default resources) for everything else. Chinese is Simplified only (zh-CN, zh-Hans).
         */
        fun resourceLanguage(locale: Locale): LanguageChoice = when (locale.language) {
            "de" -> GERMAN
            "es" -> SPANISH
            "fr" -> FRENCH
            "ja" -> JAPANESE
            "pt" -> PORTUGUESE
            "ru" -> RUSSIAN
            "zh" -> if (locale.script == "Hans" || (locale.script.isEmpty() && (locale.country == "CN" || locale.country.isEmpty()))) CHINESE else ENGLISH
            else -> ENGLISH
        }

        /** The locale the app's texts, numbers and layout direction use: [locale] when it is English or one of the seven translations, English for every other language (left to right, Latin digits). */
        fun textLocale(locale: Locale): Locale =
            if (resourceLanguage(locale) == ENGLISH && locale.language != "en") Locale.ENGLISH else locale

        /** The choice shown for the locale the system holds for this app (Android 13 and newer keep it there). */
        fun fromLocale(locale: Locale?): LanguageChoice = if (locale == null) SYSTEM else resourceLanguage(locale)
    }
}

/** Where the Language choice is kept, so it survives a restart. The app keeps it in its preferences. */
interface LanguageStore {
    fun load(): LanguageChoice
    fun save(choice: LanguageChoice)
}

class MemoryLanguageStore(var value: LanguageChoice = LanguageChoice.SYSTEM) : LanguageStore {
    override fun load(): LanguageChoice = value
    override fun save(choice: LanguageChoice) { value = choice }
}
