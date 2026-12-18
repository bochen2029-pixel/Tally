package org.wholemachine.tally

import java.time.Instant
import java.time.ZoneId
import java.util.Locale

const val GO_COLS="ABCDEFGHJKLMNOPQRST"
const val PASS=-1
const val GO_WINDOW=72L*3600_000
const val KOMI=6.5
fun sideOf(ply:Int)=if(ply%2==0)'B' else 'W'
fun stoneName(c:Char)=if(c=='B')"Black" else "White"
fun vertex(p:Int,n:Int)=if(p==PASS)"Pass" else GO_COLS[p%n].toString()+(n-p/n)
fun vertexPoint(value:String,n:Int):Int?{
    val s=value.trim().uppercase(Locale.ROOT)
    if(s=="PASS")return PASS
    if(!s.matches(Regex("[A-HJ-T][1-9][0-9]?")))return null
    val x=GO_COLS.indexOf(s.first())
    val y=n-s.drop(1).toInt()
    return if(x in 0 until n && y in 0 until n)y*n+x else null
}
data class StoneMove(val point:Int,val note:String="",val at:Long=0)
data class Chain(val members:Set<Int>,val liberties:Set<Int>)
data class GoArea(val black:Int,val white:Int,val owner:String){
    val delta get()=black-white-KOMI
    val result get()=(if(delta>0)"B+" else "W+")+kotlin.math.abs(delta)
    val caption get()=(if(delta>0)"Black" else "White")+" wins by "+kotlin.math.abs(delta)
}
class GoIllegal(val why:String):IllegalArgumentException(why)

// Index zero is the upper left, as in SGF. Only the coordinate label counts from below.
class GoGrid(val n:Int){
    init{require(n in listOf(9,13,19))}
    var cells=".".repeat(n*n)
        private set
    var ply=0
        private set
    val numbers=IntArray(n*n)
    val side get()=sideOf(ply)
    private val seen=hashSetOf(cells)
    var byBlack=0
        private set
    var byWhite=0
        private set
    private val near=Array(n*n){p->buildList{
        if(p>=n)add(p-n)
        if(p<n*(n-1))add(p+n)
        if(p%n!=0)add(p-1)
        if(p%n!=n-1)add(p+1)
    }}
    fun chain(p:Int,map:CharSequence=cells):Chain{
        val members=linkedSetOf(p)
        val libs=mutableSetOf<Int>()
        val todo=ArrayDeque<Int>()
        todo.add(p)
        while(todo.isNotEmpty()){
            for(q in near[todo.removeFirst()]){
                if(map[q]==map[p]){
                    if(members.add(q))todo.addLast(q)
                }else if(map[q]=='.')libs+=q
            }
        }
        return Chain(members,libs)
    }
    private fun next(p:Int):String{
        if(p !in cells.indices)throw GoIllegal("Choose an intersection.")
        if(cells[p]!='.')throw GoIllegal("There’s already a stone there.")
        val map=StringBuilder(cells)
        map[p]=side
        for(q in near[p]){
            if(map[q]=='.' || map[q]==side)continue
            val other=chain(q,map)
            if(other.liberties.isEmpty())for(v in other.members)map[v]='.'
        }
        if(chain(p,map).liberties.isEmpty())throw GoIllegal("That group would have no liberties.")
        val key=map.toString()
        if(key in seen)throw GoIllegal("Superko. That would repeat an earlier board.")
        return key
    }
    fun issue(p:Int):String?=if(p==PASS)null else try{next(p);null}catch(e:GoIllegal){e.why}
    fun play(p:Int){
        if(p!=PASS){
            val map=next(p)
            var taken=0
            for(i in cells.indices)if(cells[i]!='.' && map[i]=='.'){numbers[i]=0;taken++}
            if(side=='B')byBlack+=taken else byWhite+=taken
            cells=map
            seen+=map
            numbers[p]=ply+1
        }
        ply++
    }
    fun replay(moves:List<StoneMove>,count:Int=moves.size):GoGrid=apply{
        for(i in 0 until count)play(moves[i].point)
    }
    fun area(dead:Set<Int> = emptySet()):GoArea{
        val map=StringBuilder(cells)
        for(p in dead)if(p in cells.indices)map[p]='.'
        val owned=StringBuilder(map)
        val visited=BooleanArray(map.length)
        for(p in map.indices)if(map[p]=='.' && !visited[p]){
            val region=chain(p,map).members
            val borders=mutableSetOf<Char>()
            for(q in region){
                visited[q]=true
                for(v in near[q])if(map[v]!='.')borders+=map[v]
            }
            if(borders.size==1)for(q in region)owned[q]=borders.first()
        }
        return GoArea(owned.count{it=='B'},owned.count{it=='W'},owned.toString())
    }
    fun libertyReport():String=buildString {
        val seen=mutableSetOf<Int>()
        for(p in cells.indices)if(cells[p]!='.' && p !in seen){
            val g=chain(p)
            seen+=g.members
            append(cells[p]).append(" ").append(vertex(p,n)).append("=").append(g.liberties.size)
            if(g.liberties.size<=2)append(g.liberties.joinToString(",","(",")"){vertex(it,n)})
            append(" ")
        }
    }
}

private val goRequest=Regex("""(?i)^(?:(?:hey|hi)[ ,]+(?:tally|tali|talley)[,!. ]+)?(?:tally[, ]+)?(?:please[, ]+)?(?:(?:let'?s|let us|can we|shall we|want to|i want to|i'd like to|could we|would you like to)[ ,]+)?(?:(?:go[ ,]+)?play (?:a (?:game|round) of )?(?:correspondence )?go(?: (?:with me|together|again|now))?|(?:resume|continue|open|show|bring up|pull up) (?:our |my |the )?(?:game of go|go(?: game| board)?))(?:,? please)?[.!?]*$""")
fun wantsGo(raw:String)=raw.length in 6..150 && !raw.contains('\n') &&
    goRequest.matches(raw.trim().replace('’','\'').replace(Regex("""\s+""")," "))
