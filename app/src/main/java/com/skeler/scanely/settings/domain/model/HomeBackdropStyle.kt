package com.skeler.scanely.settings.domain.model

/** The moving background behind the home screen; stored by [key]. */
enum class HomeBackdropStyle(val key: String) {
    Off("off"),
    Shapes("shapes"),
    Aurora("aurora"),
    Snow("snow");

    companion object {
        val DEFAULT = Shapes

        /** An unknown key (a style removed in a later version) falls back to the default. */
        fun fromKey(key: String): HomeBackdropStyle = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}
