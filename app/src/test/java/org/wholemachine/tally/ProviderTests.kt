package org.wholemachine.tally

import org.junit.Test
import org.junit.Assert.*

class ProviderTests {
    @Test fun detectionIsAdvisory(){
        for((prefix,expected) in listOf("sk-ant-" to ModelHost.CLAUDE,"sk-proj-" to ModelHost.OPENAI,
            "sk-svcacct-" to ModelHost.OPENAI,"xai-" to ModelHost.GROK,"abl_" to ModelHost.REFUSELESS,
            "AIza" to ModelHost.GEMINI,"AQ." to ModelHost.GEMINI))assertEquals(expected,hintFor(prefix+"sample"))
        for(unknown in listOf("","sk-example","long-unlabelled-value"," abc def "))assertNull(hintFor(unknown))
    }
    @Test fun migrationAndIndependentKeys(){
        val old=Accounts.decode("example-secret")
        assertEquals(MODEL,old.current!!.route.model)
        assertEquals(PROVIDER,old.current!!.route.address())
        assertEquals("example-secret",old.current!!.key)
        val new=old.select(ModelRoute(ModelHost.DEEPSEEK),"deep-fixture")
        val back=Accounts.decode(new.encode())
        assertEquals("deep-fixture",back.current!!.key)
        assertEquals("example-secret",back.select(ModelRoute(),null).current!!.key)
        assertNull(back.without(ModelHost.DEEPSEEK).current)
        assertFalse(back.current.toString().contains("deep-fixture"))
        assertThrows(Exception::class.java){old.select(ModelRoute(ModelHost.OPENAI),null)}
        assertThrows(Exception::class.java){Accounts.decode("Tally connections 1\ncorrupt")}
    }
    // After the active connection is removed, Settings offers Refuseless as it was saved, not the default model.
    @Test fun aSavedChoiceSurvivesRemovingTheActiveConnection(){
        val mine=ModelRoute(model="glm-5.3-flash-abliterated",effort="high")
        val bank=Accounts().select(mine,"abl_fixture").select(ModelRoute(ModelHost.OPENAI),"sk-proj-fixed")
        assertEquals(ModelHost.OPENAI,bank.visible().offered().host)
        val left=bank.without(ModelHost.OPENAI).visible()
        assertNull(left.active)
        assertEquals(mine,left.offered())
        assertEquals(mine,bank.without(ModelHost.OPENAI).select(left.offered(),null).current!!.route)
        assertEquals(ModelRoute(),RouteList().offered())
        assertEquals(ModelRoute(),bank.without(ModelHost.REFUSELESS).without(ModelHost.OPENAI).visible().offered())
    }
    @Test fun aSavedKeyCannotTravel(){
        val a=ModelRoute(ModelHost.CUSTOM,"bot","https://a.example/v1")
        val bank=Accounts().select(a,"key-fixture")
        for(dest in listOf(a.copy(endpoint="https://b.example/v1"),a.copy(protocol=Wire.MESSAGES),a.copy(endpoint="https://a.example/other")))
            assertThrows(Exception::class.java){bank.select(dest,null)}
        assertNotNull(bank.select(a.copy(model="other"),null))
        val userinfo=a.base().newBuilder().username("example").build().toString()
        for(url in listOf("http://host.example", userinfo, "https://x.example?key=secret",
            "https://localhost/","https://[::1]/foo","https://example.net/a#b"))assertNotNull(a.copy(endpoint=url).issue())
        assertNotNull(ModelRoute(ModelHost.OPENAI,endpoint="https://fake.example").issue())
    }
    @Test fun azureNeedsDeploymentAndEndpoint(){
        val a=ModelRoute(ModelHost.AZURE,endpoint="https://east.openai.azure.com/")
        assertNotNull(a.issue())
        val valid=a.copy(model="my-deployment")
        assertNull(valid.issue())
        assertEquals("https://east.openai.azure.com/openai/v1/responses",valid.url("responses").toString())
        assertNotNull(valid.copy(endpoint="https://east.openai.azure.com.evil.example").issue())
        assertNotNull(valid.copy(model="../danger").issue())
        val r=valid.request("responses","azure-fixture").build()
        assertNull(r.header("Authorization"))
        assertEquals("azure-fixture",r.header("api-key"))
    }
}
