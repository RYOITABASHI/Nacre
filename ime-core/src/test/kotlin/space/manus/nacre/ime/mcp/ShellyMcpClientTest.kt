package space.manus.nacre.ime.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellyMcpClientTest {
    @Test
    fun phaseOneSurfaceContainsOnlyFixedReadTools() {
        assertEquals(
            setOf("device_status", "list_repos"),
            ShellyReadOperation.values().map { it.toolName }.toSet(),
        )
        val forbidden = setOf("run_command", "write_file", "run_agent", "get_run_result")
        assertTrue(ShellyReadOperation.values().none { it.toolName in forbidden })
    }

    @Test
    fun endpointRequiresHttpAndHost() {
        assertTrue(ShellyMcpClient.isAllowedEndpoint("http://127.0.0.1:8765/mcp"))
        assertTrue(ShellyMcpClient.isAllowedEndpoint("https://phone.example/mcp"))
        assertFalse(ShellyMcpClient.isAllowedEndpoint("http://192.0.2.1:8765/mcp"))
        assertFalse(ShellyMcpClient.isAllowedEndpoint("file:///data/token"))
        assertFalse(ShellyMcpClient.isAllowedEndpoint("not a url"))
    }

    @Test
    fun extractsOnlyTextContentAndCapsDisplay() {
        val result = ShellyMcpClient.parseToolText(
            """{"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"ok"},{"type":"image","data":"secret"}]}}""",
        )
        assertEquals(ShellyQueryResult.Success("ok"), result)
    }

    @Test
    fun toolErrorIsPresentedAsFailure() {
        val result = ShellyMcpClient.parseToolText(
            """{"jsonrpc":"2.0","id":1,"result":{"isError":true,"content":[{"type":"text","text":"disabled"}]}}""",
        )
        assertEquals(ShellyQueryResult.Failure("disabled"), result)
    }
}
