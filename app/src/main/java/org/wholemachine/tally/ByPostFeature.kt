package org.wholemachine.tally

// Letters by post: Tally takes her time over a letter that deserves it and writes back later. Its files: ByPost.kt and
// this one; the turn machinery it rides on (TurnTaking.kt, Participation.kt) is core.
// design-014: each lane writes only directly below its own marker.
object ByPostFeature:Feature {
    override val id="bypost"
    override val breaker=Module.LATER
    override val worldTitle="Letters by post"

    // ·· navigation and chat (lane shell)

    // ·· lifecycle (lane shell)

    // ·· keeping (lane keep)

    // ·· Tally's world (the source is ByPostWorld.kt; the lead links it here)
    override fun world(ctx:WorldContext)=byPostWorld(ctx)

}
