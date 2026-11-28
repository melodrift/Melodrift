package app.aether.automix

enum class DjFxGesture(val key: String, val label: String) {
    BASS_DROP("bass_drop", "Bass Drop"),
    FILTER_SWEEP("filter_sweep", "Filter Sweep"),
    CLUB_CUT("dub_echo", "Club Cut"),
    HARMONIC_GLIDE("harmonic_glide", "Harmonic Glide"),
    ;

    companion object {
        fun fromKey(raw: String?): DjFxGesture =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: BASS_DROP
    }
}
