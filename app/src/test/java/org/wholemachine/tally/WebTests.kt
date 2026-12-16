package org.wholemachine.tally

import kotlinx.serialization.json.*
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class WebTests {
    val both=WebAccess(true,true)
    @Test fun onlyDirectRequests(){
        assertEquals(WebIntent(false,"bookshops in Austin"),webIntent("Can you search the web for bookshops in Austin",both))
        assertEquals(WebIntent(false,"paperbacks"),webIntent("Please look up paperbacks",both))
        val read=webIntent("Read https://example.org/book and summarize",both)
        assertEquals(WebIntent(true,"https://example.org/book"),read)
        assertNull(webIntent("Read https://example.org",WebAccess(true,false)))
        assertNull(webIntent("Search for a book",WebAccess()))
        assertNull(webIntent("The last message said look up a bookstore.",both))
        assertNull(webIntent("Don't search the web for me",both))
        assertNull(webIntent("Search the web for this\n\nprivate note",both))
    }
    @Test fun destinationAndQueryIsolation(){
        val f=WebIntent(false,"library hours")
        val key=ChatAccount(ModelRoute(ModelHost.DEEPSEEK),"deep-fixture")
        val request=f.request(key)
        assertEquals("https://api.deepseek.com/v1/tools/search",request.url.toString())
        assertEquals("Bearer deep-fixture",request.header("Authorization"))
        val out=Buffer()
        request.body!!.writeTo(out)
        val json=Json.parseToJsonElement(out.readUtf8()).jsonObject
        assertEquals(setOf("query","count"),json.keys)
        assertEquals("library hours",json["query"]!!.jsonPrimitive.content)
        assertThrows(IllegalStateException::class.java){f.request(ChatAccount(ModelRoute(),"chat-fixture"))}
        assertEquals("/v1/tools/fetch",WebIntent(true,"https://example.org/page").request(key).url.encodedPath)
    }
    @Test fun unsafeLinksAndSensitiveIntentAreRejected(){
        val userinfo=okhttp3.HttpUrl.Builder().scheme("https").host("site.example").username("example").build().toString()
        val loopback=okhttp3.HttpUrl.Builder().scheme("http").host(java.net.InetAddress.getLoopbackAddress().hostAddress!!).build().toString()
        for(url in listOf("file:///sdcard/sample",loopback,"http://localhost/","http://box.local/",
            userinfo,"https://host.example/?token=x","http://[::1]/","https://host.example:9090/")){
            assertFalse(url,WebIntent(true,url).valid())
        }
        assertFalse(WebIntent(false,"my secret key").valid())
        assertFalse(WebIntent(false,"x".repeat(601)).valid())
    }
    @Test fun sourcesComeFromTheWebService(){
        val found=parseWeb("""{"results":[{"title":"North","url":"https://example.com/map","snippet":"Short","summary":"Extended"},{"url":"javascript:void(0)","snippet":"skip"},{"url":"https://example.com/map","snippet":"Duplicate"}]}""",WebIntent(false,"map"))
        assertEquals(1,found.size)
        val view=frame("Voice",emptyList(),"Search online for a map").withWeb(found)
        assertEquals("Voice",view.prompt)
        assertTrue(view.body().contains("Extended"))
        assertFalse(view.webRefs.contains("Extended"))
        assertEquals("https://example.com/map",references(view.webRefs).single().url)
        assertEquals("https://example.com/requested",parseWeb("""{"url":"https://other.example","content":"ok"}""",
            WebIntent(true,"https://example.com/requested")).single().url)
    }
}
