package org.wholemachine.tally

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.widget.RemoteViews
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.*

// Lane: the lit window. Home-screen widget. Called from TallyApp.changed(); must be cheap.
// The cabin window is lit when the newest letter in the current profile arrived after its
// owner last looked at the chat. Smoke rises while something is on its way: a reply being
// written or waiting out a pause, a sealed Go move, a planned return in the agenda or an errand.
// Requests coalesce on one background thread, at most once every two seconds.
fun refreshWidgets(app:TallyApp){
    try{ LitLamp.request(app) }catch(_:Throwable){}
}

// The chat calls this as it comes on screen and as it leaves.
fun lookedAt(app:TallyApp,book:String){
    try{
        LitLamp.prefs(app).edit().putLong("seen/$book",System.currentTimeMillis()).apply()
        refreshWidgets(app)
    }catch(_:Throwable){}
}

data class WindowState(val letter:Boolean,val smoke:Boolean,val line:String,val name:String="Tally",val goBook:String?=null)

// Reads only small indexed rows. Never loads a whole book.
fun windowState(app:TallyApp,now:Long=System.currentTimeMillis()):WindowState{
    val tape=app.tape
    val book=tape.currentId() ?:return WindowState(false,false,"Open Tally to begin")
    val db=tape.readableDatabase
    fun text(sql:String,vararg args:String):String?=db.rawQuery(sql,args).use{c->if(c.moveToFirst() && !c.isNull(0))c.getString(0) else null}
    val name=text("SELECT v FROM local WHERE k=?","name/$book")?.trim()?.ifBlank{null} ?:"Tally"
    val newest=text("SELECT stamped_ms FROM tape WHERE book=? AND kind IN ('reply','outreach') ORDER BY seq DESC LIMIT 1",book)?.toLongOrNull() ?:0L
    // A profile never looked at with this version starts from its newest letter, so an old letter never lights the window.
    val prefs=LitLamp.prefs(app)
    val seen=prefs.getLong("seen/$book",-1L).let{if(it<0L){prefs.edit().putLong("seen/$book",newest).apply();newest}else it}
    val letter=newest>seen && app.visibleChat!=book
    val tail=db.rawQuery("SELECT turn_id,kind FROM tape WHERE book=? AND kind IN ('ask','retry','reply','failed','aside','outreach') ORDER BY seq DESC LIMIT 1",arrayOf(book)).use{c->
        if(c.moveToFirst())c.getString(0) to c.getString(1) else null}
    val pause=tail?.takeIf{it.second=="ask"}?.let{Pause.read(text("SELECT v FROM local WHERE k=?","turn/"+it.first))}
    // A return later than its grace (fifteen minutes, or twelve hours for a letter by post)
    // is never sent automatically, and a letter by post waits only while Letters by post is on.
    val resting=pause!=null && pause.live && app.allows(Module.TURNS) && now<=pause.due+pause.grace &&
        (pause.move!=Move.LATER || app.allows(Module.LATER))
    // A letter request is this reply only while an exchange is open here: another profile's errand,
    // a specialist's answer or a meeting call is not. Usage.kt asks for a refresh as one starts.
    val writing=resting || app.delayedTurn.value!=null ||
        ((tail?.second=="ask" || tail?.second=="retry") && lettersInFlight(now))
    val game=if(!app.allows(Module.GO))null else runCatching{
        db.rawQuery("SELECT id,revision,body FROM go_games WHERE book=? AND active=1 LIMIT 1",arrayOf(book)).use{c->
            if(c.moveToFirst())GoGame.read(book,c.getString(0),c.getInt(1),c.getString(2)) else null
        }?.let{g->runCatching{g.tick(now)}.getOrDefault(g)}
    }.getOrNull()
    // A paused reply waits for your Retry on the board, so it reads Your move too, not All quiet.
    val yourMove=when(game?.phase){GoPhase.YOURS,GoPhase.COUNT,GoPhase.FAILED->true;else->false}
    val moving=when(game?.phase){GoPhase.SEALED,GoPhase.ASKING,GoPhase.READY->true;else->false}
    val planned=app.allows(Module.SCHEDULE) && app.allows(Module.FIRST) &&
        text("SELECT 1 FROM agenda WHERE book=? AND mode='wake' AND state='open' LIMIT 1",book)!=null
    // An errand writes back like a Write first letter, while errands are on for this profile (ErrandWork.kt).
    val errand=app.allows(Module.ERRANDS) && text("SELECT v FROM local WHERE k=?","option/errands/$book")=="1" &&
        runCatching{text("SELECT 1 FROM errands WHERE book=? AND state IN ('planned','running','ready') LIMIT 1",book)}.getOrNull()!=null
    val line=when{
        letter->"A letter is waiting"
        yourMove->"Your move"
        writing->"$name is writing"
        moving->"A move is on its way"
        planned || errand->"$name plans to write"
        else->"All quiet"
    }
    // The tap opens the Go board only when the line reads Your move. A waiting letter opens Tally.
    return WindowState(letter,writing || moving || planned || errand,line,name,if(yourMove && !letter)book else null)
}

// One widget, resizable from 2×2 to 4×2 and beyond. The scene is drawn for the size the launcher reports.
fun litWindowViews(app:TallyApp,state:WindowState,widthDp:Int,heightDp:Int,hour:Float=localDate(System.currentTimeMillis()).let{it.hour+it.minute/60f}):RemoteViews{
    val views=RemoteViews(app.packageName,R.layout.lit_window)
    val w=widthDp.coerceIn(40,2000)
    val h=heightDp.coerceIn(40,2000)
    // Two pixels per dp at most keeps the bitmap well under a megabyte. The ImageView scales it.
    val scale=minOf(app.resources.displayMetrics.density,2f,640f/maxOf(w,h))
    views.setImageViewBitmap(R.id.lit_scene,litWindowScene((w*scale).roundToInt(),(h*scale).roundToInt(),hour,state.letter,state.smoke,scale))
    views.setContentDescription(R.id.lit_scene,listOfNotNull("Cabin by the lake",
        if(state.letter)"the window is lit" else "the window is dark",if(state.smoke)"smoke from the chimney" else null).joinToString(", "))
    views.setTextViewText(R.id.lit_line,state.line)
    val go=state.goBook
    val open=Intent(app,MainActivity::class.java)
    if(go!=null)open.putExtra("go_book",go).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    else open.setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    views.setOnClickPendingIntent(R.id.lit_root,PendingIntent.getActivity(app,if(go!=null)1 else 0,open,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    return views
}

class LitWindow:AppWidgetProvider(){
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray){
        LitLamp.placed=true
        LitLamp.now(this,context,ids)
    }
    override fun onAppWidgetOptionsChanged(context:Context,manager:AppWidgetManager,id:Int,options:Bundle){
        LitLamp.now(this,context,intArrayOf(id))
    }
    override fun onEnabled(context:Context){LitLamp.placed=true}
    override fun onDeleted(context:Context,ids:IntArray){LitLamp.forget(ids)}
    override fun onDisabled(context:Context){LitLamp.placed=false;LitLamp.forget(null)}
}

private object LitLamp {
    // Null until the first request in this process asks the launcher service once.
    @Volatile var placed:Boolean?=null
    private val queued=AtomicBoolean(false)
    @Volatile private var last=0L
    private val shown=ConcurrentHashMap<Int,String>()
    private val handler by lazy{ Handler(HandlerThread("lit-window",Process.THREAD_PRIORITY_BACKGROUND).apply{start()}.looper) }
    fun prefs(context:Context)=context.getSharedPreferences("lit-window",Context.MODE_PRIVATE)
    private fun component(context:Context)=ComponentName(context,LitWindow::class.java)
    private fun ids(context:Context):IntArray=try{
        AppWidgetManager.getInstance(context)?.getAppWidgetIds(component(context)) ?:IntArray(0)
    }catch(_:Throwable){IntArray(0)}

    fun request(app:TallyApp){
        val known=placed ?:ids(app).isNotEmpty().also{placed=it}
        if(!known || !queued.compareAndSet(false,true))return
        val wait=(last+2000L-SystemClock.uptimeMillis()).coerceIn(0L,2000L)
        if(!handler.postDelayed({
            queued.set(false)
            last=SystemClock.uptimeMillis()
            paint(app,null,false)
        },wait))queued.set(false)
    }
    // Launcher callbacks draw at once, off the main thread, and keep the receiver alive until done.
    fun now(receiver:BroadcastReceiver,context:Context,ids:IntArray){
        val app=context.applicationContext as? TallyApp ?:return
        val result=try{receiver.goAsync()}catch(_:Throwable){null}
        val posted=try{
            handler.post{ try{paint(app,ids,true)}finally{try{result?.finish()}catch(_:Throwable){}} }
        }catch(_:Throwable){false}
        if(!posted)try{result?.finish()}catch(_:Throwable){}
    }
    fun forget(ids:IntArray?){ if(ids==null)shown.clear() else ids.forEach{shown.remove(it)} }
    private fun paint(app:TallyApp,only:IntArray?,force:Boolean){
        try{
            val manager=AppWidgetManager.getInstance(app) ?:return
            val targets=only ?:manager.getAppWidgetIds(component(app)).also{placed=it.isNotEmpty()}
            if(targets.isEmpty())return
            val state=try{windowState(app)}catch(_:Throwable){WindowState(false,false,"Tally")}
            val local=localDate(System.currentTimeMillis())
            val hour=local.hour+local.minute/60f
            val quarter=local.hour*4+local.minute/15
            for(id in targets)try{
                val o=manager.getAppWidgetOptions(id)
                // Portrait size: the narrowest width and the tallest height the launcher reports.
                val w=o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf{it in 40..2000} ?:110
                val h=o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf{it in 40..2000} ?:110
                val key="$state|$quarter|$w|$h"
                if(!force && shown[id]==key)continue
                manager.updateAppWidget(id,litWindowViews(app,state,w,h,hour))
                shown[id]=key
            }catch(_:Throwable){}
        }catch(_:Throwable){}
    }
}

private fun tone(a:Float,rgb:Int)=((a*255f).roundToInt().coerceIn(0,255) shl 24) or (rgb and 0xFFFFFF)

// The cabin on the lake from the letterhead, redrawn with android.graphics for the home screen.
// Light follows the local hour like Landscape: a six-to-six day, the moon after dark.
// The bottom band stays dark at every hour so the text line reads in day and night.
fun litWindowScene(width:Int,height:Int,hour:Float,lit:Boolean,smoke:Boolean,density:Float=1f):Bitmap{
    val bitmap=Bitmap.createBitmap(width.coerceIn(16,2048),height.coerceIn(16,2048),Bitmap.Config.ARGB_8888)
    val c=Canvas(bitmap)
    val w=bitmap.width.toFloat()
    val h=bitmap.height.toFloat()
    val d=density.coerceIn(.5f,4f)
    val hr=((hour%24f)+24f)%24f
    val night=hr<6f || hr>=18f
    val noon=hr in 9f..15f
    val travel=((hr+18f)%12f)/12f
    val sun=if(night)0xFFE8C0 else if(noon)0xF3B24B else 0xE97544
    val sky=if(night)0x14263B else if(noon)0xCEE5E5 else 0xF3EBD9
    val low=if(night)0x69879C else if(noon)0xFFF2CE else 0xF4CF9F
    val ridge=if(night)0x41665C else 0xA5BAA9
    val valley=if(night)0x2D5048 else 0x4F786A
    val near=if(night)0x192F2B else 0x19463D
    val dark=if(night)0x0C1515 else 0x0F312D
    val cloud=if(night)0x759083 else 0xFFF6DB
    val p=Paint(Paint.ANTI_ALIAS_FLAG)
    fun fill(rgb:Int,a:Float=1f)=p.apply{reset();isAntiAlias=true;style=Paint.Style.FILL;color=tone(a,rgb)}
    fun stroke(rgb:Int,a:Float,width:Float)=p.apply{reset();isAntiAlias=true;style=Paint.Style.STROKE;strokeWidth=width;strokeCap=Paint.Cap.ROUND;color=tone(a,rgb)}
    fun shape(rgb:Int,build:Path.()->Unit)=c.drawPath(Path().apply(build),fill(rgb))
    fun hill(rgb:Int,build:Path.()->Unit)=shape(rgb){build();lineTo(w+2f,h+2f);lineTo(-2f,h+2f);close()}
    fun glow(x:Float,y:Float,r:Float,rgb:Int,a:Float){
        p.reset();p.isAntiAlias=true
        p.shader=RadialGradient(x,y,r,tone(a,rgb),tone(0f,rgb),Shader.TileMode.CLAMP)
        c.drawCircle(x,y,r,p)
        p.shader=null
    }
    fun pine(x:Float,base:Float,size:Float,rgb:Int){
        if(size<1f)return
        c.drawLine(x,base,x,base-size,stroke(rgb,1f,maxOf(.8f,size*.035f)))
        fill(rgb)
        for(k in 0..5){
            val q=k/6f
            val top=base-size+size*q*.73f
            val side=size*(.064f+q*.132f)
            c.drawPath(Path().apply{moveTo(x,top);lineTo(x-side,top+size*.27f);lineTo(x+side,top+size*.27f);close()},p)
        }
    }
    // The bank along the bottom carries the text line, about forty dp at most.
    val band=minOf(h*.42f,40f*d)
    val shore=h-band
    val lake=maxOf(shore-maxOf(h*.14f,12f*d),h*.25f)
    val deep=shore-lake
    // The sky and far hills keep the letterhead's 360 by 91 drawing above the water.
    fun x(v:Float)=v/360f*w
    fun y(v:Float)=v/91f*lake
    val unit=lake/91f
    p.shader=LinearGradient(0f,0f,0f,lake,tone(1f,sky),tone(1f,low),Shader.TileMode.CLAMP)
    c.drawRect(0f,0f,w,h,p)
    p.shader=null
    val px=x(62f+travel*246f)
    val py=y(74f-43f*sin(PI.toFloat()*travel))
    val r=minOf(w,h)*(if(night).055f else .08f)
    if(night)for(i in 0..34){
        val sx=x(((41*i+13)%350+5).toFloat())
        val sy=y(((83*i+7*i*i)%53+4).toFloat())
        if(abs(sx-px)<r*1.8f && abs(sy-py)<r*1.8f)continue
        c.drawCircle(sx,sy,(if(i%4==0)1.1f else .7f)*d,fill(sun,if(i%3==0).85f else .45f))
    }
    glow(px,py,r*(if(night)2.6f else 2.1f),sun,if(night).22f else .2f)
    c.drawCircle(px,py,r,fill(sun))
    if(!night){
        for((cx,cy) in listOf(185f to 38f,270f to 51f,47f to 65f,138f to 56f,291f to 46f))
            c.drawLine(x(cx),y(cy),x(cx+39f),y(cy),stroke(cloud,.65f,1.1f*d))
        val s=1.15f*d
        for((bx,by) in listOf(88f to 24f,108f to 17f,121f to 30f)){
            val ex=x(bx)
            val ey=y(by)
            c.drawPath(Path().apply{moveTo(ex-5*s,ey-2*s);quadTo(ex-2*s,ey-3*s,ex,ey+s);quadTo(ex+3*s,ey-3*s,ex+6*s,ey-2*s)},stroke(dark,1f,1.2f*d))
        }
    }
    hill(ridge){
        moveTo(-2f,y(76f));cubicTo(x(36f),y(78f),x(66f),y(45f),x(105f),y(66f))
        cubicTo(x(130f),y(76f),x(138f),y(60f),x(165f),y(63f));cubicTo(x(211f),y(69f),x(225f),y(92f),x(266f),y(76f))
        cubicTo(x(304f),y(56f),x(330f),y(80f),w+2f,y(62f))
    }
    hill(valley){
        moveTo(-2f,y(58f));cubicTo(x(65f),y(60f),x(87f),y(93f),x(145f),y(92f))
        cubicTo(x(235f),y(95f),x(241f),y(78f),x(282f),y(73f));cubicTo(x(314f),y(72f),x(341f),y(50f),w+2f,y(49f))
    }
    // Water, ripples and the light of the sun or moon on it.
    c.drawRect(-1f,lake,w+1f,h+1f,fill(cloud,.84f))
    for(i in 0..40){
        val sx=x((i*73%350).toFloat())
        val sy=lake+deep*(.1f+.8f*((i*19%37)/37f))
        c.drawLine(sx,sy,sx+x((8+i%35).toFloat())*.6f,sy,stroke(ridge,.5f,.8f*d))
    }
    for(i in 0..5){
        val sy=lake+deep*(.1f+i*.15f)
        val half=r*(.9f+i*.2f)
        c.drawLine(px-half,sy,px+half*.75f,sy,stroke(sun,.6f,1.1f*d))
    }
    // The far shore: a wooded point on the left, a stand of pines on the right.
    val reach=x(150f)
    val point=lake+deep*.7f
    shape(near){
        moveTo(-2f,y(80f));cubicTo(x(50f),y(81f),x(84f),lake+deep*.45f,reach,point)
        cubicTo(reach+x(26f),lake+deep*.85f,reach+x(40f),shore,reach+x(48f),shore+band*.3f)
        lineTo(reach+x(48f),h+2f);lineTo(-2f,h+2f);close()
    }
    for(i in 0..24){
        val sx=x(i*6f)
        if(sx>reach)break
        pine(sx,y(80f)+(point-y(80f))*(sx/reach)+3f*d,(9f+(19*i)%32)*(1f-sx/(reach*1.3f))*unit,near)
    }
    shape(near){
        moveTo(x(292f),lake+deep*.14f);quadTo(x(300f),lake-1f*d,x(318f),lake-1.5f*d)
        lineTo(w+2f,lake-2f*d);lineTo(w+2f,lake+deep*.14f);close()
    }
    for(i in 0..12)pine(x(300f+i*5f),lake+deep*.1f,(10f+(i*13%15)+i)*unit*.9f,near)
    // The near bank, the cabin and its pines.
    val size=minOf(h*.33f,w*.36f)
    val u=size/26f
    val home=w*.6f
    val ground=shore-2f*d
    val left=home-17f*u
    val right=home+17f*u
    shape(dark){
        moveTo(-2f,shore+band*.14f);cubicTo(w*.18f,shore+band*.12f,left-8f*u,ground+.5f*d,left,ground)
        lineTo(right,ground);cubicTo(right+10f*u,ground+.5f*d,w*.9f,shore+band*.06f,w+2f,shore+band*.1f)
        lineTo(w+2f,h+2f);lineTo(-2f,h+2f);close()
    }
    for(i in 0..4)pine(x(5f+9f*i),shore+band*.22f+i*d,(58f-(i*17%30))*unit*.85f,dark)
    val ox=home-12.5f*u
    pine(home-25.5f*u,ground+2.5f*d,size*1.19f,dark)
    pine(home+23.5f*u,ground+1.5f*d,size*.88f,dark)
    c.drawRect(ox,ground-15f*u,ox+25f*u,ground,fill(cloud))
    c.drawRect(ox+17f*u,ground-15f*u,ox+25f*u,ground,fill(dark))
    c.drawPath(Path().apply{moveTo(ox-4f*u,ground-13f*u);lineTo(ox+4f*u,ground-22f*u);lineTo(ox+22f*u,ground-22f*u);lineTo(ox+29f*u,ground-13f*u);close()},fill(dark))
    c.drawRect(ox+4f*u,ground-10f*u,ox+8f*u,ground,fill(dark))
    c.drawRect(ox+14f*u,ground-26f*u,ox+17f*u,ground-18f*u,fill(dark))
    // The window: warm when a letter is waiting, dark otherwise.
    val wl=ox+9.5f*u
    val wt=ground-10.5f*u
    val ws=5f*u
    c.drawRect(wl-.6f*u,wt-.6f*u,wl+ws+.6f*u,wt+ws+.6f*u,fill(dark))
    if(lit){
        c.drawRect(wl,wt,wl+ws,wt+ws,fill(0xFFC261))
        c.drawRect(wl+ws*.2f,wt+ws*.2f,wl+ws*.8f,wt+ws*.8f,fill(0xFFE6A8,.75f))
    }else c.drawRect(wl,wt,wl+ws,wt+ws,fill(if(night)0x1E2C29 else 0x2E4A43))
    val bars=if(lit)0x8A4A1C else cloud
    c.drawLine(wl+ws/2f,wt,wl+ws/2f,wt+ws,stroke(bars,.6f,.45f*u))
    c.drawLine(wl,wt+ws/2f,wl+ws,wt+ws/2f,stroke(bars,.6f,.45f*u))
    if(smoke){
        val sx=ox+15.5f*u
        val sy=ground-26f*u
        val puff=if(night)0xC9D3CF else 0x7F8B86
        for(i in 0..4)c.drawCircle(sx+u*(i*1.7f+sin(i*1.3f)*1.1f),sy-u*(2.4f+i*3.5f),u*(1.3f+i*.7f),fill(puff,.5f-i*.08f))
    }
    if(lit){
        glow(wl+ws/2f,wt+ws/2f,9f*u,0xFFC86B,if(night).5f else .3f)
        c.drawOval(RectF(wl-4f*u,ground-.6f*u,wl+ws+6f*u,ground+2.2f*u),fill(0xFFB45A,if(night).2f else .1f))
    }
    // Rounded corners, cleared with antialiasing.
    val round=minOf(18f*d,minOf(w,h)*.18f)
    val corners=Path().apply{
        fillType=Path.FillType.EVEN_ODD
        addRect(-1f,-1f,w+1f,h+1f,Path.Direction.CW)
        addRoundRect(RectF(0f,0f,w,h),round,round,Path.Direction.CW)
    }
    p.reset();p.isAntiAlias=true;p.xfermode=PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    c.drawPath(corners,p)
    p.xfermode=null
    return bitmap
}
