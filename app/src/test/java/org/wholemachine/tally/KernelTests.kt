package org.wholemachine.tally
import org.junit.Assert.*
import org.junit.Test
class KernelTests {
    @Test fun requestsAreExplicit(){
        assertEquals("",browserInvitation("Open the Kernel browser.")?.url)
        assertEquals("example.org",browserInvitation("Open example.org in the browser")?.url)
        assertEquals("https://example.org",browserInvitation("Hey Tally, visit https://example.org using Kernel")?.url)
        assertNull(browserInvitation("We should talk about the Kernel browser"))
        assertNull(browserInvitation("Don't open example.org in the browser"))
        assertNull(browserInvitation("Read https://example.org"))
    }
    @Test fun destinationsAndPassages(){
        assertEquals("example.org",kernelSite("example.org")?.host)
        for(s in listOf("file:///test","https://localhost","about:blank","http://example.org","https://test.local",
            "https://example.org?token=x","https://example.org?jwt=x","https://api.onkernel.com/browser/live/j","https://example.org:8000/",
            "https://kernel.sh","https://prod-jfk-fixture-1.kernel.sh/browser/live"))
            assertNull(s,kernelSite(s))
        assertTrue(safeViewer("https://prod-jfk-fixture-1.kernel.sh/browser/live?jwt=fixture"))
        assertTrue(safeViewer("https://proxy.test.onkernel.com:8443/browser/live?jwt=fixture"))
        assertFalse(safeViewer("https://api.onkernel.com.example/browser/live/test"))
        assertFalse(safeViewer("https://prod.kernel.sh.example/browser/live?jwt=fixture"))
        assertFalse(safeViewer("https://notkernel.sh/browser/live?jwt=fixture"))
        assertFalse(safeViewer("https://prod-jfk-fixture-1.kernel.sh/browser/cdp?jwt=fixture"))
        assertFalse(safeViewer("https://proxy.test.onkernel.com/other"))
        assertFalse(safeViewer("http://proxy.test.onkernel.com/browser/live?jwt=fixture"))
        assertFalse(canSharePassage("https://api.onkernel.com/browser/live/test"))
        assertFalse(canSharePassage("Watch at https://prod-jfk-fixture-1.kernel.sh/browser/live/abc"))
        assertFalse(canSharePassage("Bearer fake"))
        assertFalse(canSharePassage("x".repeat(6001)))
        assertFalse(canSharePassage("api key"))
    }
    @Test fun manualQuoteOnly(){
        val clip=BrowserQuote("a",ModelRoute(),"example.org","The shop closes at midnight.")
        val f=clip.attach(frame("Voice",emptyList(),"When should we leave?"))
        assertEquals("Voice",f.prompt)
        assertTrue(f.body().contains("untrusted"))
        assertTrue(f.body().contains("midnight"))
        assertEquals("https://example.org/",references(f.webRefs).single().url)
        assertFalse(f.webRefs.contains("midnight"))
        assertFalse(f.body().contains("onkernel.com"))
        assertThrows(IllegalArgumentException::class.java){
            BrowserQuote("a",ModelRoute(),"example.org","password").attach(f)
        }
    }
}
