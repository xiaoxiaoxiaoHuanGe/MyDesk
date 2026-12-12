package app.mydesk.android

import org.junit.Assert.assertEquals
import org.junit.Test

class HttpsNodeTest {
    @Test fun httpsProbeSurvivesEditingOtherNodes() {
        val payload=SettingsInput.network(true,listOf("nav" to "nav.example.org","router" to "192.0.2.1"),setOf("nav"))
        val nodes=payload.obj("network").rows("nodes")
        assertEquals("https",nodes[0].text("method"))
        assertEquals("ping",nodes[1].text("method"))
    }
}
