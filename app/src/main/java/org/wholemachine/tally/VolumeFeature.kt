package org.wholemachine.tally

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.runtime.Composable

// The bound volume: this correspondence as a typeset book. Always on. Its files: Volume.kt, VolumePress.kt,
// VolumeText.kt and this one. design-014: each lane writes only directly below its own marker.
object VolumeFeature:Feature {
    override val id="volume"
    override val breaker:Module?=null
    override val worldTitle="Bound volume"

    // ·· navigation and chat (lane shell)
    override val pages get()=listOf(FeaturePage(Page.BOOK){BookPage(it)})
    @Composable override fun LibraryRows(vm:HomeModel){
        Options("Bound volume","This correspondence as a typeset book",Icons.Outlined.AutoStories){vm.page=Page.BOOK}
    }

    // ·· lifecycle (lane shell)

    // ·· keeping (lane keep)

    // ·· Tally's world (the source is VolumeWorld.kt; the lead links it here)
    override fun world(ctx:WorldContext)=volumeWorld(ctx)

}
