package org.wholemachine.tally

// Enclosures: a text file or a long passage sent with a letter. Its files: Enclosures.kt and this one. Not a source of
// Tally's world: its own letter carries the enclosure. design-014: each lane writes only directly below its own marker.
object EncloseFeature:Feature {
    override val id="enclose"
    override val breaker=Module.ENCLOSE

    // ·· navigation and chat (lane shell)

    // ·· lifecycle (lane shell)

    // ·· keeping (lane keep)
    // The reviewed text sent with a letter travels in Keep a copy, one small file per turn, compressed. Its receipt
    // travels in tally.db.
    override val copyDirs=listOf(CopyDir(ENCLOSURES_DIR,Regex("$ENCLOSURES_DIR/$COPY_ID\\.txt"),stored=false))

    // ·· Tally's world (none)

}
