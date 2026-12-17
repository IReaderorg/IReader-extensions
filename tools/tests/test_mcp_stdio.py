"""Exercise the actual stdio protocol without configuring Gradle or contacting websites."""
from datetime import timedelta
from importlib.util import find_spec
from pathlib import Path
import sys
import unittest

TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS))


@unittest.skipUnless(find_spec("mcp"), "optional MCP SDK is not installed")
class StdioTest(unittest.IsolatedAsyncioTestCase):
    async def test_discovery_pagination_and_validation(self):
        from mcp import ClientSession, StdioServerParameters
        from mcp.client.stdio import stdio_client

        server = StdioServerParameters(command=sys.executable, args=["-B", str(TOOLS / "ireader.py"), "mcp"])
        async with stdio_client(server) as streams, ClientSession(
            *streams, read_timeout_seconds=timedelta(seconds=60)
        ) as client:
            await client.initialize()
            tools = {tool.name: tool for tool in (await client.list_tools()).tools}
            self.assertEqual({"ireader_doctor", "ireader_prepare", "ireader_list_sources", "ireader_source_info",
                              "ireader_build_source", "ireader_test_source"}, set(tools))
            self.assertTrue(tools["ireader_list_sources"].annotations.readOnlyHint)
            self.assertFalse(tools["ireader_build_source"].annotations.readOnlyHint)
            page = await client.call_tool("ireader_list_sources", {"limit": 1})
            self.assertFalse(page.isError)
            self.assertEqual(1, len(page.structuredContent["items"]))
            self.assertEqual(1, page.structuredContent["nextOffset"])
            module = page.structuredContent["items"][0]["module"]
            info = await client.call_tool("ireader_source_info", {"module": module})
            self.assertEqual(module, info.structuredContent["items"][0]["module"])
            for tool, params in [("ireader_list_sources", {"limit": 101}),
                                 ("ireader_build_source", {"module": "../outside"}),
                                 ("ireader_test_source", {"module": module, "flavor": "x;task"})]:
                result = await client.call_tool(tool, params)
                self.assertTrue(result.isError, tool)

    async def test_live_tool_requires_explicit_option(self):
        from ireader_mcp import create_server
        tools = {item.name: item for item in await create_server(allow_live=True).list_tools()}
        self.assertTrue(tools["ireader_live_source"].annotations.openWorldHint)
        self.assertNotIn("serial", tools["ireader_test_source"].inputSchema["properties"])


if __name__ == "__main__":
    unittest.main()
