package com.example.peachbrowser.service

/** Decisions for anonymized playback snapshots. Only an observed interruption can arm a resume. */
internal class InterruptionGate {
    var tab: String? = null
        private set

    fun observe(
        owner: String?,
        playing: Boolean,
        background: Boolean,
        call: Boolean,
        newPlayer: Boolean,
        playerCount: Int
    ): String? {
        if (owner == null || tab != null || !playing) return null
        if (!call && (!background || !newPlayer)) return null
        tab = owner
        // With a single player this may just be a WebView track change.
        return if (call || playerCount > 1) "interrupt" else "interruptIfPaused"
    }

    fun finish(owner: String?, busy: Boolean): String? {
        if (busy) return null
        val interrupted = tab ?: return null
        tab = null
        return if (owner == interrupted) "resume" else "cancel"
    }
}
