package org.wholemachine.tally

// Quiet hours and the day's budget. Always on. Its files: Quiet.kt and this one. The gate every background request
// asks (Unattended, quietly) lives in Quiet.kt and counts as core. design-014: each lane writes only directly below
// its own marker.
object QuietFeature:Feature {
    override val id="quiet"
    override val breaker:Module?=null
    override val worldTitle="Quiet hours"

    // ·· navigation and chat (lane shell)
    // Phone-wide, so it needs no open profile. Its Settings row stays in Setup.kt, in its place.
    override val pages get()=listOf(FeaturePage(Page.QUIET,back=Page.SETTINGS,needsBook=false){QuietPage(it)})

    // ·· lifecycle (lane shell)

    // ·· keeping (lane keep)

    // ·· Tally's world (the source is QuietWorld.kt; the lead links it here)
    override fun world(ctx:WorldContext)=quietWorld(ctx)

}
