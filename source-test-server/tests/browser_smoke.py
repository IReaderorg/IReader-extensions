"""Exercise the tester in headless Chromium without contacting any source websites."""
import argparse
import os
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

from playwright.sync_api import expect, sync_playwright

PORT = int(os.environ.get("IREADER_TEST_PORT", "18193"))
ORIGIN = f"http://127.0.0.1:{PORT}"
ID = "9007199254740993"
OTHER = "9007199254740995"
BOOK = "/title?next=A+B&lang=فارسی#1"
CHAPTER = "/read/one?token=a+b&section=1"
TITLE = "The <b>Silent</b> Library"
PAYLOAD = '<img src=x onerror="window.injected=true">'


def entry(name, lang, module, sid, loaded):
    target = {"key": module, "name": name, "lang": lang, "version": "2.4", "registeredId": sid}
    return {"target": target, "built": loaded, "sourceId": sid if loaded else None,
            "task": ":extensions:individual:" + module.rsplit("/", 1)[0].replace("/", ":") +
                    ":assemble" + lang.title() + "Debug", "error": None}


class Fixture:
    def __init__(self, assets):
        self.assets = assets
        self.targets = [entry("Inkstone", "en", "en/inkstone/en", ID, True),
                        entry("حكايات", "ar", "ar/hikayat/ar", OTHER, False)]
        self.jobs = []
        self.unexpected = []
        self.pages = []
        self.calls = []
        self.logs = [{"tag": "Fixture", "level": "Info", "message": PAYLOAD, "timestamp": "10:02:00"}]
        self.limited = False

    def route(self, route):
        url = urlsplit(route.request.url)
        path = url.path
        if not route.request.url.startswith(ORIGIN + "/"):
            self.unexpected.append(url.netloc)
            route.abort()
        elif path.startswith("/api/"):
            self.calls.append((route.request.method, path))
            value = self.endpoint(path[5:], parse_qs(url.query))
            route.fulfill(status=200, json=value)
        elif self.assets:
            name = path.removeprefix("/assets/") if path.startswith("/assets/") else "index.html"
            if Path(name).name != name:
                raise AssertionError(name)
            route.fulfill(path=self.assets / name, content_type={
                ".js": "text/javascript", ".css": "text/css", ".html": "text/html", ".svg": "image/svg+xml"
            }[Path(name).suffix] + "; charset=utf-8")
        else:
            route.continue_()

    def endpoint(self, path, query):
        if path == "targets":
            return self.targets
        if path == "sources":
            return [{"id": item["sourceId"], "lang": item["target"]["lang"], "name": item["target"]["name"],
                     "baseUrl": "https://example.org", "listings": ["Latest", "Popular"],
                     "filters": [{"name": "Title", "type": "Title"}]}
                    for item in self.targets if item["sourceId"]]
        if path.startswith("watch/"):
            return {"watching": path.endswith("start")}
        if path == "builds":
            return self.jobs
        if path.startswith("build/"):
            assert query["target"] == ["ar/hikayat/ar"]
            job = {"id": "job1", "target": "ar/hikayat/ar", "state": "queued", "message": "Waiting"}
            self.jobs = [job]
            return job
        if path == "builds/job1/cancel":
            self.jobs[0].update(state="cancelled", message="Build cancelled")
            return {"message": "Cancellation requested"}
        if path == "logs/clear":
            self.logs = []
            return {"message": "Cleared"}
        if path == "logs":
            return self.logs
        if path == "reload":
            return {"total": 1, "failures": []}
        if path.startswith("reload/"):
            return {"message": "Reloaded"}
        if not path.startswith(f"sources/{ID}/"):
            self.unexpected.append(path)
            return {}
        op = path.split("/")[-1]
        if op == "test":
            steps = ["Browse", "Search", "Details", "Chapters", "Content"]
            results = [{"success": True, "message": name, "status": "passed", "data": note, "timing": ms}
                       for name, note, ms in zip(steps, ["12 books", "2 results", TITLE, "2 chapters", "45 characters"],
                                                 [135, 88, 35, 78, 92])]
            if self.limited:
                results[0].update(success=False, status="rate_limited", data="HTTP 429")
                for test in results[1:]:
                    test.update(success=False, status="skipped", data="Skipped")
            return {"source": "Inkstone", "tests": results}
        if op == "search":
            page = int(query["page"][0])
            self.pages.append((page, query.get("q", [""])[0]))
            return {"results": [{"title": TITLE, "key": BOOK, "author": "A. Writer"}],
                    "hasNextPage": page == 1, "timing": 42}
        if op == "details":
            assert query["url"] == [BOOK]
            return {"url": BOOK, "manga": {"key": BOOK, "title": TITLE, "description": PAYLOAD}, "timing": 34}
        if op == "chapters":
            assert query["url"] == [BOOK]
            return {"chapters": [{"name": "First chapter", "key": CHAPTER},
                                {"name": "Second chapter", "key": "chapter2"}], "url": BOOK, "timing": 19}
        if op == "content":
            assert query["url"][0] in {CHAPTER, "chapter2"}
            return {"content": {"content": ["An entire page of text.", "في مكتبة المدينة", PAYLOAD],
                                "images": [], "embeddedImages": 0}, "timing": 55}
        self.unexpected.append(path)
        return {}


def exercise(page, fixture, screens):
    def click(label):
        page.get_by_role("button", name=label, exact=True).click()

    def snapshot(label):
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), label
        if screens:
            page.screenshot(animations="disabled", path=screens / f"{label}.png")

    page.goto(ORIGIN, wait_until="networkidle")
    expect(page.locator("#name")).to_have_text("Inkstone")
    expect(page.locator("#facts")).to_contain_text(ID)
    assert not any(path.startswith("/api/sources/") for _, path in fixture.calls)
    snapshot("desktop")
    click("Run checks")
    expect(page.locator("#summary")).to_have_text("5 / 5 passed")
    snapshot("results")
    fixture.limited = True
    click("Run checks")
    expect(page.locator("#steps")).to_contain_text("Rate limited")
    page.get_by_label("Filter sources").fill("zzz")
    click("Clear filters")
    page.get_by_label("Language", exact=True).select_option("ar")
    page.locator("#sources button").click()
    expect(page.locator("#name")).to_have_text("حكايات")
    click("Build & load")
    click("Cancel build")
    expect(page.locator("#job")).to_contain_text("Build cancelled")
    page.locator("#lang").select_option("")
    page.locator("#sources button").first.click()
    click("Browse")
    page.get_by_label("Book title", exact=True).fill("story + book")
    click("Search")
    expect(page.locator(".pager")).to_contain_text("Page 1")
    click("Search")
    expect(page.locator(".pager")).to_contain_text("Page 1")
    click("Next")
    expect(page.locator(".pager")).to_contain_text("Page 2")
    assert fixture.pages == [(1, "story + book"), (1, "story + book"), (2, "story + book")]
    page.get_by_text(TITLE, exact=True).click()
    expect(page.locator(".description")).to_contain_text(PAYLOAD)
    page.get_by_label("Filter chapters").fill("First")
    click("First chapter")
    expect(page.locator(".reader")).to_contain_text("في مكتبة المدينة")
    click("Next")
    expect(page.locator(".reader h2")).to_have_text("Second chapter")
    snapshot("reader")
    page.go_back()
    expect(page.locator(".reader h2")).to_have_text("First chapter")
    count = sum(path.endswith("/content") for _, path in fixture.calls)
    click("Rescan sources")
    expect(page.locator("#notice")).to_contain_text("loaded")
    expect(page.locator(".reader h2")).to_have_text("First chapter")
    assert count == sum(path.endswith("/content") for _, path in fixture.calls)
    click("Logs")
    expect(page.locator("#entries")).to_contain_text(PAYLOAD)
    click("Clear")
    expect(page.locator("#entries")).to_contain_text("No messages")
    click("Checks")
    click("Switch theme")
    page.set_viewport_size({"width": 390, "height": 844})
    snapshot("phone-dark")
    click("Switch theme")
    click("Choose source")
    snapshot("picker")
    page.keyboard.press("Escape")
    expect(page.locator("#picker")).not_to_be_visible()
    page.set_viewport_size({"width": 320, "height": 720})
    snapshot("narrow")
    assert not page.evaluate("Boolean(window.injected)")
    assert not fixture.unexpected, fixture.unexpected
    print("Offline checks, cancellation, filtering, pagination, reader navigation, logs and layouts passed.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--assets", type=Path, default=Path(__file__).resolve().parents[1] / "src/main/resources/web")
    parser.add_argument("--screens", type=Path)
    parser.add_argument("--channel", help="Use an installed browser, e.g. chrome or msedge")
    args = parser.parse_args()
    if args.screens:
        args.screens.mkdir(parents=True, exist_ok=True)
    fixture = Fixture(None if "IREADER_TEST_PORT" in os.environ else args.assets)
    errors = []
    with sync_playwright() as pw:
        browser = pw.chromium.launch(headless=True, channel=args.channel)
        try:
            page = browser.new_page(viewport={"width": 1360, "height": 890}, color_scheme="light")
            page.set_default_timeout(8000)
            page.on("pageerror", lambda error: errors.append(str(error)))
            page.route("**/*", fixture.route)
            exercise(page, fixture, args.screens)
            assert not errors, errors
        finally:
            browser.close()


if __name__ == "__main__":
    main()
