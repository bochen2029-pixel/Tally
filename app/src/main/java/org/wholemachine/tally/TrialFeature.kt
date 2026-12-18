package org.wholemachine.tally

// Try a voice: a draft prompt on one letter; the trial reply is never saved. Its files: Trial.kt and this one.
// A trial never gets the world. design-014: each lane writes only directly below its own marker.
object TrialFeature:Feature {
    override val id="trial"
    override val breaker=Module.TRIAL

    // ·· navigation and chat (lane shell)
    override val pages get()=listOf(FeaturePage(Page.TRIAL,back=Page.PROMPT){TrialPage(it)})
    // In the prompt editor, above its own buttons.
    @androidx.compose.runtime.Composable override fun PromptTools(vm:HomeModel){TryVoice(vm)}

    // ·· lifecycle (lane shell)

    // ·· keeping (lane keep)

    // ·· Tally's world (none)

}
