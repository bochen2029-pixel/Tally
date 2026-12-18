package org.wholemachine.tally

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.update
import java.net.SocketTimeoutException
import java.io.IOException
import java.util.UUID

enum class Page { START, CHAT, SETTINGS, PROMPT, LIBRARY, AGENDA, ADD, INSPECT, NEW, VOICE, CONTROLS, MEET, MEMORY, REPLIES, PHOTO_SETUP, MEETING_OPTIONS, GO, BROWSER,
    BACKUP, USAGE, TALLY, BOOK, WORKSHOP, QUIET, CONSULT, ERRANDS, RESULTS, CHAPTERS, YEAR, TRIAL, OUTBOX }
data class Snapshot(val book: LetterBook?,val editions:List<Edition>,val plans:List<Plan>,
                    val initiative:Boolean,val status:String?,val keySet:Boolean,
                    val deepgram:Boolean,val jev:Boolean,val speak:Boolean,val pause:String,val typed:Boolean,val interrupt:Boolean,
                    val routes:RouteList=RouteList(),val locked:Boolean=false)

class HomeModel(application:Application):AndroidViewModel(application) {
    val app = application as TallyApp
    val pictures=Pictures(app)
    val seed=app.assets.open("tally.txt").bufferedReader().use { it.readText().trimEnd() }
    private val db=app.tape
    private val io=Dispatchers.IO.limitedParallelism(1)
    var page by mutableStateOf(Page.START)
    var returnTo by mutableStateOf(Page.START)
    var latest by mutableStateOf<Snapshot?>(null)
    val book get()=latest?.book
    var draft by mutableStateOf("")
    var photo by mutableStateOf<String?>(null)
    val enclose=EncloseDesk(app,viewModelScope)
    var photoMenu by mutableStateOf(false)
    var camera by mutableStateOf<Shutter?>(null)
    var snapshot by mutableStateOf<Shot?>(null)
    var findOnOpen by mutableStateOf(false)
    var roll by mutableStateOf(false)
    var quietCamera by mutableStateOf(false)
    fun stopPhotoListening(){
        if(app.voice.value.mode==VoiceService.PHOTOS)
            app.stopService(android.content.Intent(app,VoiceService::class.java))
    }
    fun openCamera(order:PhotoOrder?=null){
        val id=book?.id ?:return
        if(page!=Page.CHAT || !app.allows(Module.CAMERA) || camera!=null || snapshot!=null)return
        pauseDispatch()
        if(book?.cameraHoldsReturn()==true)stopWaiting()
        photoMenu=false
        camera=Shutter(id,order)
    }
    fun attachShot(shot:Shot)=runLocal {
        if(!app.allows(Module.PHOTO) || book?.pending!=null || book?.queued?.isNotEmpty()==true || photo!=null)return@runLocal
        stopWaiting()
        photo=withContext(io){pictures.store(shot.forLookup())}
        snapshot=null
        roll=false
        findOnOpen=false
    }
    var prompt by mutableStateOf(seed)
    var key by mutableStateOf("")
    var selectedRoute by mutableStateOf<ModelRoute?>(null)
    private var hostConfirmed by mutableStateOf(false)
    // Clearing the confirmed provider also clears a model chosen under Provider and model (see checksModel).
    var confirmedHost:Boolean
        get()=hostConfirmed
        set(v){hostConfirmed=v;if(!v)modelChosen=false}
    var modelChosen by mutableStateOf(false)
    var listingFor by mutableStateOf<String?>(null)
    val route get()=selectedRoute ?:latest?.routes?.offered() ?:ModelRoute()
    fun updatedKey(text:String){
        val newKey=text.trim()
        val suggested=hintFor(newKey)
        if(newKey.isNotEmpty() && suggested!=null && suggested!=route.host){
            selectedRoute=latest?.routes?.route(suggested) ?:ModelRoute(suggested)
            confirmedHost=false
        }
        if(newKey.isEmpty())confirmedHost=false
        if(key.isNotBlank() && key.trim()!=newKey && newKey.length>key.length+3)confirmedHost=false
        key=newKey
    }
    fun providerProblem():String?{
        val r=route
        val k=key.trim()
        if(k.isNotBlank() && !validKey(k))return "Paste the key only, without spaces."
        if(k.isNotBlank())notAnApiKey(k,r.host)?.let{return it}
        if(k.isNotBlank() && hintFor(k)!=r.host && !confirmedHost)return "Choose the provider for this key."
        val issue=r.issue()
        if(issue!=null)return issue
        if(k.isBlank() && latest?.routes?.saved?.none{it.sameDestination(r)}!=false)
            return "Enter a key for "+r.host.label+"."
        return null
    }
    fun forgetProvider(host:ModelHost)=runLocal {
        val active=latest?.routes?.active?.host==host
        withContext(io){
            db.removeAccount(host)
            if(active)db.library().forEach{db.setAwake(it.id,false)}
        }
        key="";selectedRoute=null;confirmedHost=false
        refresh()
        info=host.label+" key removed."
    }
    suspend fun listAccount(r:ModelRoute,entered:String):ChatAccount=withContext(io){
        if(entered.isNotBlank())ChatAccount(r,entered)
        else db.accounts().entries[r.host]?.takeIf{it.route.sameDestination(r)}?.let{ChatAccount(r,it.key)}
            ?:throw RequestIssue("Enter a key for this destination first.")
    }
    var info by mutableStateOf<String?>(null)
    var problem by mutableStateOf<String?>(null)
    var fatal by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var sending by mutableStateOf(false)
    var reply by mutableStateOf("")
    var reviewStage by mutableStateOf("")
    var inspect by mutableStateOf("")
    var profileName by mutableStateOf("")
    var memoryFrom=Page.CHAT
    var inspectFrom=Page.SETTINGS
    var memoryTarget by mutableStateOf<String?>(null)
    var invitation by mutableStateOf<MemoryItem?>(null)
    var previewReasons by mutableStateOf(emptyList<Recall>())
    var browserAddress=""
    fun openBrowser(raw:String="",fromChat:Boolean=false){
        if(!app.allows(Module.BROWSER) || sending || busy || book==null || app.meeting.value.active)return
        if(fromChat)changeDraft("")
        pauseDispatch();stopReading();stopPhotoListening()
        browserAddress=raw
        page=Page.BROWSER
    }
    fun askFromBrowser(question:String,clip:BrowserQuote){
        if(page!=Page.BROWSER || busy || sending || clip.book!=book?.id || !app.allows(Module.BROWSER) ||
            latest?.routes?.active!=clip.provider || photo!=null || book?.pending!=null || book?.queued?.isNotEmpty()==true ||
            question.isBlank() || !canSharePassage(clip.passage))return
        page=Page.CHAT
        browserAddress=""
        changeDraft(question)
        send(clip=clip)
    }
    var workshopInvite:WorkshopInvite?=null
    fun openWorkshop(invite:WorkshopInvite?){
        if(!app.allows(Module.WORKSHOP) || sending || busy || book==null || app.meeting.value.active)return
        if(invite!=null)changeDraft("")
        pauseDispatch();stopReading();stopPhotoListening()
        workshopInvite=invite
        page=Page.WORKSHOP
    }
    fun askFromWorkshop(question:String,clip:WorkshopQuote){
        if(page!=Page.WORKSHOP || busy || sending || clip.book!=book?.id || !app.allows(Module.WORKSHOP) ||
            latest?.routes?.active!=clip.provider || photo!=null || book?.pending!=null || book?.queued?.isNotEmpty()==true ||
            question.isBlank() || !canShareOutput(clip.passage))return
        page=Page.CHAT
        changeDraft(question)
        send(clip=clip)
    }
    var openGoBook:String?=null
    fun openGo(id:String?=book?.id,consume:Boolean=false){
        if(id==null || !app.allows(Module.GO))return
        if(book==null){openGoBook=id;return}
        if(id!=book?.id){info="A Go game is waiting in another profile.";return}
        // A reply being written no longer keeps the board shut: letters are written on the board too (GoTalkUi.kt).
        if(busy || app.meeting.value.active)return
        if(consume)changeDraft("")
        pauseDispatch()
        stopPhotoListening()
        stopReading()
        page=Page.GO
    }
    var openAgenda by mutableStateOf(false)
    var openMeeting by mutableStateOf(false)
    var meetingSeed by mutableStateOf("")
    var meetingInvite by mutableStateOf<Invitation?>(null)
    var archiveRefs by mutableStateOf<String?>(null)
    var recordsWindow by mutableStateOf<RecordWindow?>(null)
    fun openRecords(setup:Boolean=false,refs:String=""){
        val b=book ?:return
        if(!app.allows(Module.RECORDS) || sending || busy)return
        pauseDispatch()
        stopPhotoListening()
        recordsWindow=RecordWindow(b.id,setup,refs)
    }
    fun askRecords(question:String,selection:RecordSelection){
        if(page !in listOf(Page.CHAT,Page.AGENDA,Page.LIBRARY,Page.SETTINGS))return
        if(book?.id!=selection.book || latest?.routes?.active!=selection.provider || !app.allows(Module.RECORDS) ||
            busy || sending || playing!=null || app.meeting.value.active || app.voice.value.mode.isNotEmpty() ||
            app.delayedTurn.value!=null || book?.pending!=null || book?.queued?.isNotEmpty()==true || photo!=null || question.isBlank() || question.length>MAX_LETTER)return
        recordsWindow=null
        page=Page.CHAT
        changeDraft(question)
        send(selection=selection)
    }
    var webSettings by mutableStateOf(false)
    fun saveWeb(access:WebAccess,value:String)=runLocal{
        val id=book?.id ?:return@runLocal
        withContext(io){
            if(value.isNotBlank())db.keepWebKey(value)
            check(app.webPrefs().edit().putBoolean("search/"+id,access.search).putBoolean("fetch/"+id,access.fetch)
                .putBoolean("judge/"+id,access.search && access.auto && access.jev)
                .putBoolean("auto/"+id,access.search && access.auto).putInt("threshold/"+id,access.threshold).commit())
        }
        refresh()
        webSettings=false
        info=if(access.search || access.fetch)"Web preferences saved." else "Web tools are off for this profile."
    }
    var clockEnd by mutableLongStateOf(0)
    var checking by mutableStateOf(false)
    var jump by mutableIntStateOf(0)
    var sendAt by mutableLongStateOf(0L)
        private set
    private var pauseVersion=0L
    var filing by mutableStateOf<List<String>?>(null)
        private set
    fun pauseDispatch() { pauseVersion++;sendAt=0L }
    val timing:MessageTiming get()=if(app.allows(Module.TIMING))
        book?.replies?.timing ?:MessageTiming.INSTANT else MessageTiming.INSTANT
    private var saveDraft:Job? = null
    private var transport:Transport?=null
    private var chooser by mutableStateOf<TurnTaking?>(null)
    val choosing get()=chooser!=null
    fun skipChoice(){chooser?.cancel();chooser=null;reviewStage=""}
    private var output:Aura?=null
    private var live:LiveSpeaker?=null
    internal val liveAudioStarted:Boolean get()=live?.started==true
    var playing by mutableStateOf<String?>(null)
        private set
    fun read(id:String,text:String) {
        if(!app.allows(Module.OUTPUT))return
        if(playing!=null){stopReading();return}
        val speaker=Aura(app)
        output=speaker
        playing=id
        viewModelScope.launch {
            try {withContext(Dispatchers.IO){speaker.play(text)}}
            catch(e:Exception){ if(!speaker.cancelled)info=if(e is RequestIssue)e.human else "Couldn’t play this reply." }
            finally { if(output===speaker) {output=null;playing=null} }
        }
    }
    fun stopReading() { live?.cancel();live=null;output?.cancel();playing=null;output=null }

    init {
        viewModelScope.launch {
            if(app.allows(Module.GO))launch(io){runCatching{app.go.recover()}}
            // WorkManager starts on demand in this app. Starting it when Tally opens puts back the reminders, the
            // sweep and the returns Android cancelled with a force stop.
            if(!app.switches.plain)launch(Dispatchers.IO){runCatching{WorkManager.getInstance(app)}}
            app.revision.collect {
                if (!busy && !sending) runCatching { refresh() }.onFailure { fatal=true }
            }
        }
    }
    fun resume(agenda:Boolean) {
        openAgenda=agenda && app.allows(Module.SCHEDULE)
        if (openAgenda && book!=null && !busy) page=Page.AGENDA
        if(app.allows(Module.GO))viewModelScope.launch(io){runCatching{app.go.recover()}}
        if (latest!=null && !busy && !sending) viewModelScope.launch {
            runCatching { refresh() }.onFailure { problem="Couldn’t read the tape. Reopen Tally to try again." }
        }
    }
    private suspend fun refresh() {
        val next=withContext(io) {
            val id=db.currentId()
            val providers=runCatching{db.accounts().visible()}
            val list=providers.getOrDefault(RouteList())
            if(app.switches.plain) return@withContext Snapshot(id?.let(db::load),db.library(),emptyList(),false,null,
                list.active!=null,false,false,false,"1.5",false,false,list,providers.isFailure)
            Snapshot(id?.let(db::load), db.library(),id?.let { db.agenda(it) }.orEmpty(),
                id!=null && db.awake(id),id?.let(db::planningStatus),list.active!=null,
                db.serviceKey("deepgram")!=null,db.serviceKey("jev")!=null,db.setting("speak")=="1",db.setting("pause") ?: "1.5",db.setting("typed")=="1",db.setting("interrupt")=="1",list,providers.isFailure)
        }
        if(next.book!=null && next.book.id != book?.id) {
            pauseDispatch()
            draft=next.book.draft
            app.writingIn=next.book.id.takeIf{draft.isNotBlank()}
            photoMenu=false;camera=null;snapshot=null;roll=false;findOnOpen=false;archiveRefs=null;recordsWindow=null
            meetingInvite=null;meetingSeed="";quietCamera=false
            photo=null
            prompt=next.book.prompt
            page=when {
                app.allows(Module.MEETING) && (app.meeting.value.active || openMeeting) -> Page.MEET
                openGoBook==next.book.id && app.allows(Module.GO) ->Page.GO
                openAgenda -> Page.AGENDA
                else -> Page.CHAT
            }
            openGoBook=null
            openMeeting=false
            openAgenda=false
            jump++
        }
        app.historyLane.prepare(next.book?.takeIf{app.allows(Module.MEMORY)})
        latest=next
    }

    private fun runLocal(action:suspend ()->Unit) {
        if(busy) return
        busy=true
        problem=null
        viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            // Provider settings this phone can't unlock say what to do (remove the saved keys), not to check storage.
            catch (e:RequestIssue) { problem=e.human }
            catch (e:Exception) { problem="Couldn’t save the change. Check storage and try again." }
            finally { busy=false }
        }
    }
    fun changeDraft(s:String) {
        if(sending || (busy && filing==null))return
        pauseDispatch()
        val parts=filing ?: book?.queued.orEmpty()
        if(!parts.fits(s)) { info="A complete letter can be up to 100,000 characters."; return }
        val id=book?.id ?: return
        draft=s
        app.writingIn=id.takeIf{s.isNotBlank()}
        if(s.isNotBlank() && book?.resting?.pause?.live==true)stopWaiting()
        saveDraft?.cancel()
        saveDraft=viewModelScope.launch(io) { delay(320); db.putDraft(id,s) }
    }
    fun flush() {
        val id=book?.id ?: return
        if (sending || (busy && filing==null)) return
        val txt=draft
        saveDraft?.cancel()
        saveDraft=viewModelScope.launch(io) { db.putDraft(id,txt) }
    }
    fun toSettings() {
        pauseDispatch()
        confirmedHost=false;selectedRoute=null
        if(app.voice.value.mode.isNotEmpty())app.stopService(android.content.Intent(app,VoiceService::class.java))
        stopReading()
        prompt=book?.prompt ?: seed
        profileName=book?.name.orEmpty()
        key=""
        page=Page.SETTINGS
    }
    fun setSwitches(disabled:Set<String>) {
        pauseDispatch()
        val previous=app.switches.off
        app.switches.save(disabled)
        if(!app.allows(Module.GO))WorkManager.getInstance(app).cancelAllWorkByTag("go-turns")
        else if(Module.GO.name in previous)viewModelScope.launch(io){runCatching{app.go.recover()}}
        if(!app.allows(Module.TURNS)){
            chooser?.cancel()
            stopWaiting()
        }
        if(!app.allows(Module.TURN_CHECK))chooser?.cancel()
        if(!app.allows(Module.REVIEW) || !app.allows(Module.STYLE) || !app.allows(Module.MEMORY))app.reviewer.interrupt()
        if(app.meeting.value.active) {
            if(!app.allows(Module.MEETING))MeetingService.send(app,MeetingService.END)
            else {
                val blocked=setOf(Module.INPUT,Module.PROMPTER,Module.WATCH,Module.ROOM,Module.OUTPUT,Module.INVITES).filterNot{app.allows(it)}.toSet()
                if(!app.meeting.value.disabled.containsAll(blocked)) {
                    app.meeting.update{it.limit(blocked)}
                    MeetingService.send(app,MeetingService.LIMIT)
                }
            }
        }
        if(!app.allows(Module.OUTPUT))stopReading()
        if(!app.allows(Module.PHOTO))photo=null
        if(app.voice.value.mode.isNotEmpty())app.stopService(android.content.Intent(app,VoiceService::class.java))
        if(app.switches.plain) info="Text only. Your history and settings are preserved."
        if(Module.SCHEDULE.name in previous && app.allows(Module.SCHEDULE)) {
            viewModelScope.launch(io) {
                runCatching {
                    Wakes.install(app)
                    db.agenda().filter{it.state=="open" && it.due!=null}.forEach{Wakes.schedule(app,it)}
                }
            }
        }
        app.changed()
    }
    fun saveVoice(dg:String,jev:String,spoken:Boolean,removeD:Boolean,removeJ:Boolean,pause:String,typed:Boolean,interrupt:Boolean) {
        if (listOf(dg,jev).any { it.isNotBlank() && !validKey(it.trim()) }) {
            problem="Use a key without spaces."; return
        }
        runLocal {
            if(removeJ || jev.isNotBlank())app.reviewer.reset()
            withContext(io) {
                if(removeD || dg.isNotBlank())db.setServiceKey("deepgram",if(removeD)"" else dg.trim())
                if(removeJ || jev.isNotBlank())db.setServiceKey("jev",if(removeJ)"" else jev.trim())
                db.configure("speak",if(spoken)"1" else "0")
                db.configure("pause",pause)
                db.configure("typed",if(typed && !removeD)"1" else "0")
                db.configure("interrupt",if(interrupt && spoken && !removeD)"1" else "0")
            }
            refresh()
            info="Voice settings saved."
            page=Page.CHAT
        }
    }
    fun saveReplySettings(value:ReplySettings)=runLocal {
        val id=book?.id ?:return@runLocal
        app.reviewer.interrupt()
        withContext(io){db.replySettings(id,value)}
        refresh()
        info="Reply style saved for this profile."
        page=Page.CHAT
    }
    // The editor's unsaved text lives here, so a rotation, a theme change that rebuilds the page or a trial of the
    // draft (Try a voice, Trial.kt) doesn't revert it. The editor and the trial read this one state.
    var promptEdit by mutableStateOf("")
    fun editPrompt() { returnTo=page;promptEdit=prompt;page=Page.PROMPT }
    // A provider chosen in Settings but never saved must not ride along into a new correspondence.
    fun newBook() { prompt=seed; profileName=""; key=""; selectedRoute=null; confirmedHost=false; page=Page.NEW }
    fun openMemory(target:String?=null) {
        if(busy || sending || !app.allows(Module.MEMORY) || app.voice.value.busy())return
        memoryFrom=page
        memoryTarget=target
        page=Page.MEMORY
    }
    fun memoryOptions(enabled:Boolean,recent:Int)=runLocal {
        val id=book?.id ?:return@runLocal
        withContext(io){db.memoryOptions(id,enabled,recent)}
        refresh()
    }
    fun mark(id:String,choice:Marking)=runLocal {
        val profile=book?.id ?:return@runLocal
        withContext(io){db.mark(profile,id,choice)}
        refresh()
    }
    fun returnToLetter(item:MemoryItem) {
        if(!item.canRecall || item.pending!=null || busy)return
        invitation=item
        page=Page.ADD
    }
    fun closePage() {
        problem=null
        if(recordsWindow!=null){recordsWindow=null;return}
        if(webSettings){webSettings=false;return}
        if(page==Page.BROWSER)browserAddress=""
        when(page) {
            Page.REPLIES -> page=Page.SETTINGS
            Page.BACKUP, Page.USAGE, Page.QUIET -> page=Page.SETTINGS
            Page.TALLY, Page.BOOK, Page.WORKSHOP, Page.CONSULT, Page.ERRANDS, Page.RESULTS -> page=Page.CHAT
            Page.CHAPTERS, Page.YEAR, Page.OUTBOX -> page=Page.CHAT
            Page.TRIAL -> page=Page.PROMPT
            Page.PHOTO_SETUP -> page=Page.SETTINGS
            Page.MEETING_OPTIONS -> page=Page.SETTINGS
            Page.CONTROLS -> page=if(app.meeting.value.active && app.allows(Module.MEETING)) Page.MEET else Page.CHAT
            Page.PROMPT -> page=returnTo
            Page.ADD -> {page=if(invitation==null)Page.AGENDA else Page.MEMORY;invitation=null}
            Page.MEMORY -> {memoryTarget=null;page=memoryFrom}
            Page.NEW -> { page=Page.LIBRARY; key="";prompt=book?.prompt ?: seed }
            Page.INSPECT -> { inspect="";previewReasons=emptyList();page=inspectFrom }
            else -> { page=Page.CHAT; key="";confirmedHost=false;selectedRoute=null;prompt=book?.prompt ?: seed }
        }
    }

    fun saveSettings() {
        if (sending) return
        val given=key.trim().takeIf { it.isNotEmpty() }
        providerProblem()?.let{problem=it;return}
        val provider=route
        if(app.meeting.value.active && (given!=null || latest?.routes?.active!=provider)){
            problem="Finish the meeting before changing providers."
            return
        }
        val text=prompt
        if(text.isBlank() || text.length>MAX_PROMPT) { problem="Enter a system prompt of up to 100,000 characters.";return }
        val current=if (page==Page.NEW || page==Page.START) null else book?.id
        val listing=given?.takeIf{checksModel()}
        runLocal {
            val original=book
            saveDraft?.cancel()
            // A pasted key is checked once: the key alone asks for the model list and a listed model is kept.
            val checked=listing?.let{settleModel(provider,it)}
            withContext(io) {
                if(original!=null) db.putDraft(original.id,draft)
                app.reviewer.interrupt()
                db.settings(current,text,given,profileName,
                    if(current==null && text==seed)ReplySettings(LengthMode.AUTO,dateline=true) else null,
                    if(given==null && latest?.routes?.active==provider)null else checked?.route ?:provider)
            }
            key=""
            selectedRoute=null;confirmedHost=false
            openAgenda=false
            refresh()
            page=Page.CHAT
            if (original!=null && current!=null) info="Changes saved on this phone."
            checked?.let{if(it.confirmed)info=it.note else problem=it.note}
        }
    }
    fun clearKey()=runLocal {
        withContext(io) {
            db.clearKey()
            db.library().forEach { db.setAwake(it.id,false) }
        }
        key=""
        selectedRoute=null;confirmedHost=false
        refresh()
        info="Provider keys removed. Automatic letters paused."
    }
    fun switch(id:String) {
        if (sending) return
        app.reviewer.interrupt()
        runLocal {
            saveDraft?.cancel()
            val prior=book
            withContext(io) {
                if(prior!=null) db.putDraft(prior.id,draft)
                db.switch(id)
            }
            openAgenda=false
            refresh()
            page=Page.CHAT
        }
    }
    fun photo(uri:Uri)=runLocal {
        stopWaiting()
        try {photo=withContext(io){pictures.add(uri)}}
        catch (_:Exception){problem="Couldn’t read that image. Try another photo."}
    }
    private fun canDispatch()=(page==Page.CHAT || page==Page.GO) && !busy && !sending && playing==null && app.delayedTurn.value==null &&
        !app.voice.value.busy() &&
        !app.meeting.value.active && book?.pending==null

    fun submitText(){
        if(!canDispatch())return
        val b=book ?:return
        if(enclosing!=null){send();return}
        if(photo==null && b.queued.isEmpty() && app.allows(Module.BROWSER)){
            browserInvitation(draft)?.let{openBrowser(it.url,true);return}
        }
        if(photo==null && b.queued.isEmpty() && app.allows(Module.WORKSHOP)){
            workshopInvitation(draft)?.let{openWorkshop(it);return}
        }
        if(photo==null && b.queued.isEmpty() && app.allows(Module.CONSULT)){
            consultInvitation(draft)?.let{openConsult(it);return}
        }
        // A Go phrase opens the board and still goes to Tally as an ordinary letter. When it can't go now
        // (no key, parts waiting) the board opens and the words stay in the composer.
        if(photo==null && app.allows(Module.GO) && wantsGo(draft)){
            openGo(b.id);if(page==Page.GO && b.queued.isEmpty() && latest?.keySet==true)send();return
        }
        if(photo==null && b.queued.isEmpty() && app.allows(Module.RECORDS) && recordQuestion(draft)){
            openRecords();return
        }
        val mode=timing
        if(photo!=null || mode==MessageTiming.INSTANT || (b.queued.isEmpty() && requestedWeb(draft)!=null)){
            send()
            return
        }
        if(b.queued.size>=MAX_PARTS){info="Send these parts or edit them together first.";return}
        val text=draft
        if(text.isBlank())return
        if(latest?.keySet!=true){toSettings();problem="Enter a key to send a letter.";return}
        if(!b.queued.fits(text)){info="This letter is full. Send or edit the waiting parts first.";return}
        pauseDispatch()
        val version=pauseVersion
        saveDraft?.cancel()
        runLocal {
            // Keep the editor focused while the send action writes to disk.
            // New keystrokes belong only to the next part and cancel the timer.
            filing=b.queued+text
            draft=""
            var committed=false
            try {
                withContext(io){db.hold(b.id,b.queued,text);committed=true}
                refresh()
                jump++
                if(version==pauseVersion && page==Page.CHAT && book?.id==b.id && timing==mode && draft.isEmpty()) {
                    val delay=waitMillis(mode,text)
                    if(delay!=null && delay>0)sendAt=SystemClock.elapsedRealtime()+delay
                }
            } finally {
                if(!committed && book?.id==b.id) {
                    val restored=listOf(text).withDraft(draft).asLetter()
                    draft=restored
                    saveDraft?.cancel()
                    saveDraft=viewModelScope.launch(io){runCatching{db.putDraft(b.id,restored)}}
                }
                filing=null
            }
        }
    }

    fun dispatchIfDue(id:String,deadline:Long){
        if(deadline==0L || deadline!=sendAt || book?.id!=id || SystemClock.elapsedRealtime()<deadline)return
        pauseDispatch()
        if(canDispatch() && timing==MessageTiming.PAUSE && book?.queued?.isNotEmpty()==true &&
            draft.isEmpty() && photo==null && latest?.keySet==true)send()
    }

    fun editTogether(){
        if(!canDispatch())return
        val b=book ?:return
        if(b.queued.isEmpty())return
        pauseDispatch()
        saveDraft?.cancel()
        val current=draft
        runLocal{
            draft=withContext(io){db.resumeEditing(b.id,b.queued,current)}
            refresh()
        }
    }
    fun stopWaiting() {
        val b=book ?:return
        val e=b.resting?.takeIf{it.pause?.live==true} ?:return
        Delayed.cancel(app,e.id)
        viewModelScope.launch(io){
            if(runCatching{db.pauseReturn(b.id,e.id)}.getOrDefault(false))app.changed()
        }
    }
    fun answerNow(turn:String) {
        if(!canDispatch() || book?.resting?.id!=turn || book?.queued?.isNotEmpty()==true)return
        send(resumeTurn=turn)
    }
    fun send(retry:Boolean=false,resumeTurn:String?=null,selection:RecordSelection?=null,clip:BrowserQuote?=null) {
        if (busy || sending || app.delayedTurn.value!=null) return
        if(clip==null && selection==null && resumeTurn==null && sendEnclosed(retry))return
        pauseDispatch()
        val b=book ?: return
        if(latest?.keySet!=true) { toSettings();problem="Enter a key to send a letter.";return }
        val resume=resumeTurn!=null
        val prev=if(resume)b.resting?.takeIf{it.id==resumeTurn} ?:return else b.pending
        if(!resume && retry!=(prev!=null))return
        val waiting=b.queued
        val extra=draft
        if(waiting.isNotEmpty() && (!canDispatch() || photo!=null || retry))return
        val text=prev?.user ?: if(waiting.isEmpty())extra else waiting.withDraft(extra).asLetter()
        if(text.length>MAX_LETTER){info="A complete letter can be up to 100,000 characters.";return}
        val attachment=if(retry || resume) prev?.photo else photo
        if(retry && prev?.browserTurn==true){problem="Review a fresh browser passage before sharing.";return}
        if(retry && !prev?.recordRefs.isNullOrEmpty()){
            problem="Edit this question and review the selected records again before sharing."
            return
        }
        if((selection!=null || clip!=null) && ((retry && clip !is EnclosureQuote) || resume || attachment!=null || waiting.isNotEmpty()))return
        val access=app.webAccess(b.id)
        val explicit=if(clip==null && selection==null && attachment==null && !resume && !app.switches.plain)requestedWeb(text) else null
        explicit?.blocked(access,latest?.routes?.saved?.any{it.host==ModelHost.DEEPSEEK}==true)?.let{
            problem=it
            return
        }
        if (text.isBlank() && attachment==null) return
        if (attachment!=null && !app.allows(Module.PHOTO)) {problem="Photo input is off. Edit the message to send just its text.";return}
        val api=Transport(app.client)
        transport=api
        val id=prev?.id ?: UUID.randomUUID().toString()
        val saved=if(retry || resume) draft else ""
        sending=true
        reply=""
        problem=null
        saveDraft?.cancel()
        viewModelScope.launch {
            var started=false
            var finished=false
            try {
                val prepared=withContext(io) {
                    val secret=db.account() ?: throw RequestIssue("Replace the API key in settings.")
                    if(resume){
                        if(!db.claimAnswer(b.id,id,false,System.currentTimeMillis(),saved))
                            throw RequestIssue("This turn has already moved on.")
                        Delayed.cancel(app,id)
                    }else{
                        if(selection!=null){
                            if(!app.allows(Module.RECORDS) || b.id!=db.currentId() || b.id!=selection.book ||
                                secret.route!=selection.provider)
                                throw RequestIssue("The connection changed. Review the records again.")
                            selection.verify(app.records.shelf(b.id,app.allows(Module.SCHEDULE)))
                        }
                        if(clip!=null && (clip.book!=db.currentId() || clip.book!=b.id || secret.route!=clip.provider ||
                            !app.allows(clip.module)))throw RequestIssue("Browser access or the profile changed. Review the page again.")
                        db.begin(b.id,id,text,retry,saved,attachment,waiting,extra,selection?.refs.orEmpty(),clip!=null && clip !is EnclosureQuote,
                            (clip as? EnclosureQuote)?.keep(app,id,retry).orEmpty())
                        b.resting?.let{Delayed.cancel(app,it.id)}
                    }
                    secret
                }
                started=true
                if(!retry && !resume) { draft=""; photo=null;app.writingIn=null;if(clip is EnclosureQuote)enclose.staged=null }
                refresh()
                jump++
                val record=requireNotNull(book)
                val web=if(clip==null && selection==null && explicit==null && attachment==null && !resume && canCheckSearch(text,access)){
                    reviewStage="Checking whether to search…"
                    withContext(Dispatchers.IO){api.judgeSearch(app,record.id,text,prepared)}.also{reviewStage=""}
                }else explicit
                if(api.stopped)throw RequestIssue("Reply stopped.")
                if(!retry && !resume && attachment==null && clip==null && selection==null && web==null && app.allows(Module.TURNS) && record.replies.chooseTurn){
                    val pause=when(turnPath(record,text,later=app.allows(Module.LATER))) {
                        TurnPath.NORMAL ->null
                        TurnPath.REQUESTED_QUIET -> Pause(Move.QUIET,Basis.REQUEST,System.currentTimeMillis())
                        TurnPath.ASK -> {
                            reviewStage="Considering your message…"
                            val picker=TurnTaking(app)
                            chooser=picker
                            val choice=withContext(Dispatchers.IO){picker.choose(record,text,prepared)}
                            chooser=null
                            reviewStage=""
                            choice
                        }
                    }
                    if(api.stopped)throw RequestIssue("Reply stopped.")
                    if(pause!=null && app.allows(Module.TURNS) && withContext(io){db.rest(b.id,id,pause)}){
                        finished=true
                        if(pause.live){
                            if(!app.allows(Module.TURNS) || runCatching{Delayed.schedule(app,b.id,id,pause.due,pause.move==Move.LATER)}.isFailure)
                                withContext(io){db.pauseReturn(b.id,id)}
                        }
                        return@launch
                    }
                }
                if(api.stopped)throw RequestIssue("Reply stopped.")
                val speaker=if(latest?.typed==true && app.allows(Module.OUTPUT)) runCatching {
                    withContext(io){db.serviceKey("deepgram")}?.let{
                        LiveSpeaker(app,it,record.replies,web!=null || selection!=null || clip!=null).also{ s->live=s;playing=id }
                    }
                }.getOrNull() else null
                if(web!=null)reviewStage=if(web.fetch)"Reading the page…" else "Searching the web…"
                val request=withContext(Dispatchers.IO) {
                    val f=conversation(record,text,app.allows(Module.MEMORY),jpeg=attachment?.let(pictures::encoded),lane=app.historyLane)
                    if(clip!=null)clip.attach(f)
                    else if(selection!=null)f.withRecords(selection.items)
                    else app.webTurn(record.id,f,text,web,explicit==null,api)
                }
                if(web!=null || selection!=null || clip!=null)reviewStage="Writing from sources…"
                api.progress={label->
                    viewModelScope.launch(Dispatchers.Main.immediate){
                        if(transport===api && reply.isEmpty() &&
                            (reviewStage.isBlank() || reviewStage.startsWith("Thinking") || reviewStage=="Writing from sources…"))
                            reviewStage=label
                    }
                }
                val result=withContext(Dispatchers.IO) {
                    ReplyFeed{if(transport===api)reply=it}.use{feed->
                        app.reviewer.deliver(record,id,request,api,prepared,false,{stage->
                            viewModelScope.launch(Dispatchers.Main.immediate){if(transport===api)reviewStage=stage}
                        }) { part ->
                            speaker?.write(part)
                            feed.add(part)
                        }
                    }
                }
                speaker?.end()
                reply=result.text
                if(api.stopped) throw RequestIssue("Reply stopped.")
                withContext(io) {
                    db.finish(b.id,id,true,result.text,result.frame.recalled,result.note,result.frame.recordingRefs,result.frame.webRefs)
                    finished=true
                    result.observe?.invoke()
                    if(clip==null && selection==null && app.allows(Module.FIRST) && db.awake(b.id)) runCatching { Wakes.consider(app,b.id,db.latest(b.id),System.currentTimeMillis()) }
                }
                if(speaker!=null)viewModelScope.launch {
                    val heard=withContext(Dispatchers.IO){speaker.waitForAudio()}
                    if (live===speaker) {
                        if(!heard)info="Audio was interrupted. The full written reply is on your tape."
                        playing=null; live=null
                    }
                }
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                val reason=if(api.stopped) "Reply stopped." else when(e) {
                    is RequestIssue -> e.human
                    is SocketTimeoutException -> "The connection timed out. Your letter is saved."
                    is IOException -> "Couldn’t reach your AI provider. Your letter is saved."
                    else -> "Couldn’t finish the exchange. Please try again."
                }
                if(started && !finished) {
                    runCatching { withContext(io) { db.finish(b.id,id,false,reason) } }
                } else problem=reason
            } finally {
                if(!finished)stopReading()
                runCatching { refresh() }.onFailure { problem="Unable to refresh this thread. Reopen Tally." }
                refreshWidgets(app)
                reply=""
                reviewStage=""
                api.progress=null
                transport=null
                chooser=null
                sending=false
            }
        }
    }
    fun stop() {
        if(sending)app.reviewer.interrupt()
        chooser?.cancel()
        stopReading()
        transport?.stop()
    }

    fun editFailed() {
        if(sending) return
        val b=book ?: return
        val pending=b.pending ?:return
        runLocal {
            // Answer now keeps the draft and a photo waiting in the box. If that answer failed, they stay.
            val restored=setAsideDraft(pending.user,draft)
            withContext(io) { db.aside(b.id,pending.id,restored) }
            draft=restored
            photo=pending.photo.takeIf {app.allows(Module.PHOTO)} ?:photo
            // The failed letter's enclosure comes back to the message box with its words (Enclosures.kt).
            restoreEnclosure(pending)
            refresh()
        }
    }
    fun enable(on:Boolean) {
        val id=book?.id ?: return
        runLocal {
            withContext(io) {
                db.setAwake(id,on)
                if(on) Wakes.install(app)
                else {
                    WorkManager.getInstance(app).cancelUniqueWork("plan-$id")
                    db.agenda(id).filter{it.state=="paused"}.forEach { Wakes.cancel(app,it.id) }
                }
            }
            refresh()
        }
    }
    fun addPlan(topic:String,mode:String,time:Long?) {
        val id=book?.id ?:return
        runLocal {
            val target=invitation?.source?.id.orEmpty()
            val p=Plan.manual(id,topic,time,mode).copy(source=target)
            val added=withContext(io) {
                val ok=db.add(p)
                if(ok && time!=null) { Wakes.install(app); Wakes.schedule(app,p) }
                ok
            }
            if(!added){ problem="Check Write first and make sure this letter is still available and unscheduled.";return@runLocal }
            invitation=null
            memoryTarget=null
            refresh()
            page=Page.AGENDA
        }
    }
    fun closeItem(p:Plan) = runLocal {
        withContext(io) {
            db.closePlan(p,if(p.mode=="todo") "done" else "cancelled")
            Wakes.cancel(app,p.id)
        }
        refresh()
    }
    fun verify()=runLocal {
        // A failed check says so. It isn't a change that couldn't be saved.
        withContext(io) {runCatching{db.checkChain()}}.onSuccess{info="Verified $it linked entries."}.onFailure{
            problem=it.message?.takeIf{m->m.startsWith("Tape verification failed")} ?:"Couldn’t read the tape. Reopen Tally to try again."
        }
    }
    fun preview()=runLocal {
        val b=book ?: return@runLocal
        inspectFrom=page
        val next=b.pending?.user ?: if(b.queued.isEmpty())draft else b.queued.withDraft(draft).asLetter()
        if(previewEnclosed(b,next))return@runLocal
        val web=if((b.pending?.photo ?:photo)==null && !app.switches.plain)requestedWeb(next) else null
        val access=app.webAccess(b.id)
        val hasWebKey=latest?.routes?.saved?.any{it.host==ModelHost.DEEPSEEK}==true
        val f=withContext(io){
            val base=conversation(b,next.ifBlank{"…"},app.allows(Module.MEMORY),jpeg=if((b.pending?.photo ?:photo)!=null)"preview" else null,lane=app.historyLane)
            if(web==null)app.recordingContext(b.id,base).withWebAwareness(next,access,hasWebKey) else base
        }
        previewReasons=f.recalled
        inspect=withContext(io) {
            val decision=chooseStyle(b,f,if(app.allows(Module.STYLE))b.replies.length else LengthMode.ORIGINAL,
                longMemory=app.allows(Module.MEMORY))
            buildString {
                append("Provider · ").append(latest?.routes?.active?.host?.label.orEmpty()).append("\n")
                if(web!=null){
                    val blocker=web.blocked(access,hasWebKey)
                    if(blocker!=null)append("\n").append(blocker).append("\n")
                    else append("\nDeepSeek · ").append(web.verb).append("\n").append(web.term)
                        .append("\nWeb excerpts and a search status note are added only when you send.\n")
                }else if(canCheckSearch(next,access))append("\nOn send, this question may go to "+(if(access.jev)"JEV, " else "")+"your model and DeepSeek for a search.\n")
                if(f.webInstruction.isNotEmpty())append("\n").append(f.webInstruction).append("\n")
                append("\nSystem prompt\n\n").append(f.prompt)
                f.pairs.forEach {
                    if(!it.outgoing) append("\n\nYou\n\n").append(it.onWire())
                    append("\n\nReply\n\n").append(it.answer)
                }
                if(next.isNotBlank() && f.withCue(decision.pace.cue)!=f)append("\n\nOne-turn cue\n\n").append(decision.pace.cue)
                val stamp=f.dated(b,b.replies.dateline && app.allows(Module.DATELINE)).dateline
                if(next.isNotBlank() && stamp.isNotEmpty())append("\n\nDate line\n\n").append(stamp)
                if(next.isNotBlank())app.boardPreview(b,f).let{if(it.isNotEmpty())append("\n\nGo board\n\n").append(it)}
                if(f.archiveNote.isNotEmpty())append("\n\nFrom your recordings\n\n").append(f.archiveNote)
                if(next.isNotBlank())append("\n\nYour next message\n\n").append(f.fresh)
                else if(b.resting!=null && f.fresh.endsWith("\n\n…"))append("\n\nUnanswered text for your next message\n\n").append(f.fresh.removeSuffix("\n\n…"))
                if(f.jpeg!=null)append("\n\nOne selected photo")
            }
        }
        page=Page.INSPECT
    }
    override fun onCleared() {
        stopReading()
        stop()
        super.onCleared()
    }
}
