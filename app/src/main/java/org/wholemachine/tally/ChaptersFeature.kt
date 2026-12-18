package org.wholemachine.tally

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Toc
import androidx.compose.runtime.Composable

// Chapters: the parts of a correspondence, named. Its files: Chapters.kt, ChapterText.kt and this one.
// design-014: each lane writes only directly below its own marker.
object ChaptersFeature:Feature {
    override val id="chapters"
    override val breaker=Module.CHAPTERS
    override val worldTitle="Chapters"

    // ·· navigation and chat (lane shell)
    override val pages get()=listOf(FeaturePage(Page.CHAPTERS){ChaptersPage(it)})
    @Composable override fun LibraryRows(vm:HomeModel){
        if(vm.app.allows(Module.CHAPTERS))Options("Chapters","The parts of this correspondence, named",Icons.Outlined.Toc){vm.page=Page.CHAPTERS}
    }
    // A chapter's title above its first letter. Asked with the breaker off too: a letter the Chapters page asked for
    // is brought into view there (rememberChapterMarks), and the titles stay away.
    @Composable override fun dividers(vm:HomeModel,book:LetterBook,list:LazyListState,lead:Int):Map<String,@Composable ()->Unit> =
        rememberChapterMarks(vm,book,list,lead).mapValues{(_,title)->@Composable {ChapterDivider(title)}}

    // ·· lifecycle (lane shell)

    // ·· keeping (lane keep)

    // ·· Tally's world (the source is ChaptersWorld.kt; the lead links it here)
    override fun world(ctx:WorldContext)=chaptersWorld(ctx)

}
