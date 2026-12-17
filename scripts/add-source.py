#!/usr/bin/env python3
"""Create an extension and isolated tests from a local template."""
import argparse
from pathlib import Path
from source_generator import LISTINGS, generate, summary


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--name", "-n", help="source name, e.g. NovelFull")
    parser.add_argument("--url", "-u", help="HTTP(S) base URL")
    parser.add_argument("--lang", "-l", help="language code, default en")
    parser.add_argument("--type", "-t", choices=sorted(LISTINGS))
    parser.add_argument("--nsfw", action="store_true", help="mark as NSFW")
    parser.add_argument("--description", default="")
    parser.add_argument("--output", type=Path, default=Path("sources"), help="directory containing language folders")
    parser.add_argument("--quick", "-q", action="store_true", help="run without prompts, default to HTML")
    args = parser.parse_args(argv)
    if args.quick and not (args.name and args.url):
        parser.error("--quick requires --name and --url")
    name = args.name or input("Source name: ").strip()
    url = args.url or input("Base URL: ").strip()
    lang = args.lang or ("en" if args.quick else input("Language [en]: ").strip() or "en")
    kind = args.type
    if not kind and not args.quick:
        choice = input("Template [1 Madara, 2 HTML, 3 JSON, default 2]: ").strip().lower()
        kind = {"1": "madara", "2": "html", "3": "json"}.get(choice, choice)
    nsfw = args.nsfw or (not args.quick and input("NSFW content? [y/N] ").strip().lower() in {"y", "yes"})
    try:
        summary(generate(args.output, name, url, lang, kind or "html", nsfw=nsfw, description=args.description))
    except (ValueError, OSError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
