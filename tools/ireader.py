"""Run IReader extension checks on a trusted local checkout."""
import argparse
import json
from pathlib import Path
import sys

sys.dont_write_bytecode = True
import maintenance as ops


def parser():
    cli = argparse.ArgumentParser(description=__doc__)
    commands = cli.add_subparsers(dest="command", required=True)
    doctor = commands.add_parser("doctor", help="check JDK, Android SDK and dependency versions")
    doctor.add_argument("--app", type=Path, help="main app checkout (default sibling IReader, if present)")
    commands.add_parser("prepare", help="refresh registered flavors and the JVM loader")
    inventory = commands.add_parser("list", help="list local modules or prepared source flavors")
    inventory.add_argument("query", nargs="?", default="")
    inventory.add_argument("--offset", type=int, default=0)
    inventory.add_argument("--limit", type=int, default=30)
    info = commands.add_parser("info", help="show flavors and fixture files for a module")
    info.add_argument("module")

    for name, summary in [("build", "build and check an APK and JVM JAR"),
                          ("test", "build, check loaders and run one flavor's tests")]:
        check = commands.add_parser(name, help=summary)
        check.add_argument("module", help="exact module, e.g. en/noveldex")
        check.add_argument("--flavor", help="exact registered flavor, required if there are several")
        check.add_argument("--serial", help="also check the APK on the specified Android device")
        if name == "test":
            check.add_argument("--live", action="store_true", help="also request one site, on Android if --serial is set")
            check.add_argument("--query", help="title to search for with --live")
            check.add_argument("--browser", action="store_true", help="enable WebView for a live Android run")
    catalog = commands.add_parser("check-catalog", help="verify all APK and JAR pairs in a trusted local catalog")
    catalog.add_argument("directory", type=Path)
    catalog.add_argument("--serial", help="also check on the selected Android device")
    commands.add_parser("server", help="start Source Lab locally").add_argument("--port", type=int, default=8080)
    mcp = commands.add_parser("mcp", help="run a local stdio MCP server (optional dependency)")
    mcp.add_argument("--allow-live", action="store_true", help="offer the optional live source tool")
    return cli


def execute(args):
    match args.command:
        case "doctor":
            return ops.diagnose(ops.ROOT, args.app)
        case "prepare":
            return {"ok": True, "targets": len(ops.prepare())}
        case "list":
            return ops.inventory(args.query, args.offset, args.limit)
        case "info":
            return ops.inventory(module=args.module, limit=100)
        case "check-catalog":
            ops.prepare()
            return ops.verify_catalog(args.directory, args.serial)
        case "build":
            return ops.check(args.module, args.flavor, serial=args.serial)
        case "test":
            if args.browser and not (args.serial and args.live):
                raise ValueError("--browser requires --live and --serial.")
            if args.live and args.serial:
                return ops.android(args.module, args.flavor, args.serial, browser=args.browser, query=args.query)
            return ops.check(args.module, args.flavor, test=True, live=args.live, query=args.query, serial=args.serial)


def main(argv=None):
    args = parser().parse_args(argv)
    try:
        if hasattr(args, "serial") and args.serial is not None and not args.serial.strip():
            raise ValueError("--serial must name a device.")
        if args.command == "server":
            return ops.serve(args.port)
        if args.command == "mcp":
            try:
                from ireader_mcp import serve
            except ImportError as error:
                raise ops.CheckError("Install the optional dependencies with python -m pip install -r tools/requirements-mcp.txt") from error
            serve(allow_live=args.allow_live)
            return 0
        result = execute(args)
        print(json.dumps(result, indent=2))
        return 0 if result["ok"] else 1
    except ops.HANDLED as error:
        print(json.dumps({"ok": False, "error": str(error)}), file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        return 130


if __name__ == "__main__":
    sys.exit(main())
