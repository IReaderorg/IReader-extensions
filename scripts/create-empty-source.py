#!/usr/bin/env python3
"""Keep the original positional CLI for creating an HTML extension."""
import argparse
from pathlib import Path
from source_generator import generate, summary


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("name")
    parser.add_argument("url")
    parser.add_argument("lang")
    parser.add_argument("--nsfw", action="store_true")
    parser.add_argument("--output", type=Path, default=Path("sources"))
    parser.add_argument("--description", default="")
    args = parser.parse_args(argv)
    try:
        summary(generate(args.output, args.name, args.url, args.lang, "html", nsfw=args.nsfw,
                         description=args.description or f"Read novels from {args.name}", readme=True))
    except (ValueError, OSError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
