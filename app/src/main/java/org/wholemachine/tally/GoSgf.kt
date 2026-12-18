package org.wholemachine.tally

// A single, even-game FF4 line. Never choose a variation, drop a handicap,
// or send an imported record to a model.
object GoSgf{
    private fun escape(s:String)=s.replace("\\","\\\\").replace("]","\\]")
    fun export(g:GoGame)=buildString{
        fun field(k:String,v:String){append(k).append("[").append(escape(v)).append("]")}
        append("(;GM[1]FF[4]CA[UTF-8]AP[Tally:0.14.1]RU[Chinese]KM[6.5]")
        field("SZ",g.n.toString());field("PB",g.black);field("PW",g.white)
        if(g.result.isNotEmpty())field("RE",g.result)
        g.moves.forEachIndexed{i,m->
            append("\n;")
            val s=if(m.point==PASS)"" else ""+('a'+m.point%g.n)+('a'+m.point/g.n)
            field(sideOf(i).toString(),s)
            if(m.note.isNotBlank())field("C",m.note)
        }
        if(g.dead.isNotEmpty()){
            append("\n;C[Groups marked dead for scoring]MA")
            for(p in g.dead.sorted())append("[").append('a'+p%g.n).append('a'+p/g.n).append("]")
        }
        append(")\n")
    }
    fun read(text:String,book:String):GoGame{
        require(text.length in 4..300000)
        val s=text.removePrefix("\uFEFF").trim()
        var index=0
        fun skip(){while(index<s.length && s[index].isWhitespace())index++}
        fun take(c:Char):Boolean{
            skip()
            if(s.getOrNull(index)!=c)return false
            index++
            return true
        }
        require(take('('))
        var root:Map<String,String>?=null
        val moves=mutableListOf<StoneMove>()
        var n=0
        var nodes=0
        while(take(';')){
            require(++nodes<=2400)
            val o=mutableMapOf<String,String>()
            skip()
            while(s.getOrNull(index) in 'A'..'Z'){
                val start=index
                while(s.getOrNull(index) in 'A'..'Z')index++
                val k=s.substring(start,index)
                require(k !in o && k !in listOf("AB","AW","AE","PL"))
                require(take('['))
                do{
                    val value=StringBuilder()
                    while(index<s.length && s[index]!=']'){
                        var ch=s[index++]
                        if(ch=='\\'){
                            require(index<s.length)
                            ch=s[index++]
                            if(ch=='\r' || ch=='\n'){
                                if(ch=='\r' && s.getOrNull(index)=='\n')index++
                                continue
                            }
                        }
                        value.append(ch)
                    }
                    require(take(']'))
                    if(k in listOf("B","W","SZ","KM","GM"))require(k !in o)
                    o[k]=value.toString()
                }while(take('['))
                skip()
            }
            if(root==null){
                root=o
                n=o["SZ"]?.toInt()?:19
                require(n in listOf(9,13,19) && (o["GM"]?:"1")=="1" && (o["HA"]?:"0")=="0")
                require("KM" !in o || o["KM"]?.toDoubleOrNull()==KOMI)
            }
            val side=sideOf(moves.size).toString()
            require(sideOf(moves.size+1).toString() !in o)
            val v=o[side]
            if(v!=null){
                val p=if(v.isEmpty() || v=="tt")PASS else{
                    require(v.length==2 && v.all{it-'a' in 0 until n})
                    v[0]-'a'+(v[1]-'a')*n
                }
                moves+=StoneMove(p,o["C"].orEmpty().take(2000))
                require(moves.size<=1200)
            }else if(moves.isNotEmpty() && "C" in o && "MA" !in o){
                // A node with marks and no move is the scoring note this app
                // writes on export. It is not something a player said.
                val m=moves.last()
                moves[moves.lastIndex]=m.copy(note=listOf(m.note,o["C"].orEmpty()).filter{it.isNotBlank()}.joinToString("\n").take(2000))
            }
        }
        require(take(')') && index==s.length)
        val props=requireNotNull(root)
        val game=GoGame(book,n,'B',phase=GoPhase.REVIEW,moves=moves,
            black=props["PB"]?.plain(50)?:"Black",white=props["PW"]?.plain(50)?:"White",result=props["RE"]?.plain(30).orEmpty())
        game.grid
        return game
    }
}
