"""Local stdio adapter for the shared IReader checks. No arbitrary task, path or device inputs."""
import asyncio
from threading import Lock
from typing import Annotated, Any

from mcp.server.fastmcp import FastMCP
from mcp.server.fastmcp.exceptions import ToolError
from mcp.types import ToolAnnotations
from pydantic import Field

import maintenance as ops

Module = Annotated[str, Field(min_length=3, max_length=160, description="Module returned by list_sources, e.g. en/noveldex")]
Flavor = Annotated[str | None, Field(max_length=100, description="Exact flavor from source_info, e.g. wuxiabox-en")]
READ = ToolAnnotations(readOnlyHint=True, destructiveHint=False, idempotentHint=True, openWorldHint=False)
LOCAL = ToolAnnotations(readOnlyHint=False, destructiveHint=False, idempotentHint=True, openWorldHint=True)
LIVE = ToolAnnotations(readOnlyHint=False, destructiveHint=False, idempotentHint=False, openWorldHint=True)


def create_server(allow_live=False):
    server = FastMCP("IReader", log_level="WARNING", instructions=(
        "Use only on a trusted extensions checkout. Start with ireader_doctor and ireader_list_sources. "
        "Run ireader_prepare to refresh flavors. Use ireader_test_source to check one exact variant. "
        "Never infer website availability from offline checks."
    ))
    lock = Lock()

    async def call(fn, *args, **kwargs):
        # Keep Gradle output off stdout. The worker holds the lock through cancellation.
        def run():
            with lock:
                return fn(*args, **kwargs)
        try:
            return await asyncio.to_thread(run)
        except ops.HANDLED as error:
            raise ToolError(str(error)) from error

    @server.tool(annotations=READ)
    async def ireader_doctor() -> dict[str, Any]:
        """Check the JDK, Android SDK and version alignment with the optional sibling IReader checkout."""
        return await call(ops.diagnose, ops.ROOT)

    @server.tool(annotations=READ)
    async def ireader_list_sources(
        query: Annotated[str, Field(max_length=160, description="Name, module, ID, language or flavor substring")] = "",
        offset: Annotated[int, Field(ge=0)] = 0,
        limit: Annotated[int, Field(ge=1, le=100)] = 20,
    ) -> dict[str, Any]:
        """Search cached registrations. Follow nextOffset for more rows. Before prepare this lists modules."""
        return await call(ops.inventory, query, offset, limit)

    @server.tool(annotations=READ)
    async def ireader_source_info(module: Module) -> dict[str, Any]:
        """List registered flavors, package names and checked-in fixtures for one module."""
        return await call(ops.inventory, module=module, limit=100)

    @server.tool(annotations=LOCAL)
    async def ireader_prepare() -> dict[str, Any]:
        """Run Gradle to refresh registrations and the local verifier. May download build dependencies."""
        return {"ok": True, "targets": len(await call(ops.prepare))}

    @server.tool(annotations=LOCAL)
    async def ireader_build_source(module: Module, flavor: Flavor = None) -> dict[str, Any]:
        """Build a release APK and desktop JAR and check both with the JVM loaders. No site requests."""
        return await call(ops.check, module, flavor)

    @server.tool(annotations=LOCAL)
    async def ireader_test_source(module: Module, flavor: Flavor = None) -> dict[str, Any]:
        """Build and load one variant and run its offline tests. Reports absent fixtures explicitly."""
        return await call(ops.check, module, flavor, test=True)

    if allow_live:
        @server.tool(annotations=LIVE)
        async def ireader_live_source(
            module: Module, flavor: Flavor = None, query: Annotated[str | None, Field(max_length=512)] = None,
        ) -> dict[str, Any]:
            """Contact one public site for a smoke test only when the user requested a live check."""
            return await call(ops.check, module, flavor, test=True, live=True, query=query)

    return server


def serve(allow_live=False):
    create_server(allow_live).run(transport="stdio")
