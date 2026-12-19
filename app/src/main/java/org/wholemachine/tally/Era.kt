package org.wholemachine.tally

import java.time.ZonedDateTime

// A profile written from another time. A feature that keeps such a profile names its era (Features.era); Y2K's is the one
// today. For such a profile core
// - sends every letter to the era's writer, never to the active connection: worldly() puts the era on the letter's Frame
//   and Transport.written follows it (typed, hands-free, delayed, by post, Post it later, Write first, check-ins). These profiles have no normal model
//   for decisions or background work;
// - prints every moment that reaches her on her calendar (Era.lived): the date line and the stamps of earlier letters
//   (Dateline.kt), the note around the letter (World.kt: worldWhen, worldMoment) and Write first's times (Agenda.kt);
// - leaves the present out: the features that say so (Feature.present, Features.inBook), web lookups and recordings, and
//   pictures (her letters go in words, wordsOnly).
// The owner's own pages keep our dates. View context shows the letter as it goes, her dates included.

// What one letter's request returned: the letter, and the pages it drew on as references (WebLookup.kt), if any.
class Written(val text:String,val webRefs:String="")

interface Era {
    // Who writes its letters, as pages name them: the era's host and model.
    val route:ModelRoute
    fun forWriter(frame:Frame):Frame
    // The era's own connection: its host and key. Null while it can't write (no key, its breaker off), and missing says why.
    val account:ChatAccount?
    val missing:String
    // How the sources under one of her letters are titled (WebLinks).
    val sources:String
    // A moment of ours as she lives it.
    fun lived(t:ZonedDateTime):ZonedDateTime
    // One letter, written through api so that Stop ends it, from a frame that already carries her dates.
    fun write(api:Transport,frame:Frame,emit:(String)->Unit):Written
}

// The era of a profile, or null. Every feature is asked, whatever its breaker: a profile of another time never falls back
// to the present. Its feature answers that it can't write while it is off (account null, missing).
fun TallyApp.era(book:String):Era? = Features.all.firstNotNullOfOrNull{it.era(this,book)}

// Resolve by book before consulting the ordinary provider. Never cross providers.
fun TallyApp.connection(book:String):ChatAccount?{
    val era=era(book) ?:return tape.account()
    return era.account
}

// Whether a profile's letters can be written now: its era's writer has a key, or for every other profile, a connection.
fun TallyApp.writes(book:String?,active:Boolean):Boolean = book?.let{era(it)}?.let{it.account!=null} ?:active

// A letter of another time goes in words: its photo stays on the phone and the letter says (Photo) in its place, as an
// earlier photo letter does in every request (frame).
fun Frame.wordsOnly():Frame = if(jpeg==null)this else copy(jpeg=null,fresh=listOf(fresh,PAST_PHOTO).filter{it.isNotBlank()}.joinToString("\n\n"))

// The database keeps real instants. The book decides how its reader sees them.
fun Era?.shownDay(t:Long):String = this?.lived(localDate(t))?.format(
    java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy",java.util.Locale.US)) ?:day(t)
