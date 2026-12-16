package org.wholemachine.tally

import kotlinx.serialization.json.*

// JEV can return a box even when nothing matches. The separate presence
// question is required before drawing a box (the same principle as Reflex).
data class Region(val x:Float,val y:Float,val right:Float,val bottom:Float,val presence:Float=1f){
    fun valid()=x in 0f..1f && y in 0f..1f && right in 0f..1f && bottom in 0f..1f &&
        right>x && bottom>y && presence in .70f..1f
}
fun region(response:JsonObject):Region? {
    val answers=response["answers"]?.jsonObject ?: return null
    fun JsonObject.number(name:String) = this[name]?.jsonPrimitive?.floatOrNull ?: Float.NaN
    val p=answers["found"]?.jsonObject?.number("noul") ?: return null
    if(p !in .70f..1f)return null
    val node=answers["location"]?.jsonObject ?: return null
    val v=node.number("confidence")
    if("confidence" in node && v !in .50f..1f)return null
    val box=node["box"]?.jsonObject ?:return null
    val l=box.number("left");val t=box.number("top")
    val r=box.number("right");val b=box.number("bottom")
    return Region(l,t,r,b,p).takeIf{it.valid()}
}
