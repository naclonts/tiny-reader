"""Exercise the static APK page with a real browser and damaged transfers."""
import hashlib
import shutil
from collections import Counter
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Thread
from urllib.parse import urlsplit

from playwright.sync_api import sync_playwright

BUILD = Path(__file__).resolve().parents[1] / 'build'
SITE = BUILD / 'download'


def check(page, url):
    page.goto(url)
    hashes = page.evaluate('hashes')
    attempts = Counter()
    offline = True

    def intercept(route):
        part = Path(urlsplit(route.request.url).path).stem
        attempts[part] += 1
        if part == hashes[1] and attempts[part] == 1:
            return route.fulfill(body=b'truncated')
        if part == hashes[3] and attempts[part] == 1:
            data = (SITE / 'parts' / (part + '.bin')).read_bytes()
            return route.fulfill(body=bytes([data[0] ^ 1]) + data[1:])
        if offline and part == hashes[0]:
            return route.abort()
        return route.continue_()

    page.route('**/parts/*', intercept)
    page.click('#start')
    page.get_by_role('button', name='Resume download').wait_for()
    assert not page.is_visible('#save')
    assert attempts[hashes[1]] == attempts[hashes[3]] == 2
    assert attempts[hashes[0]] > 1

    offline = False
    page.reload()
    page.click('#start')
    page.wait_for_selector('#save')
    assert attempts[hashes[2]] == 1  # reused from browser storage
    with page.expect_download() as saved:
        page.click('#save')
    assert saved.value.suggested_filename.endswith('-verified.apk')
    assert digest(saved.value.path()) == digest(BUILD / 'TinyReader.apk')


def digest(path):
    result = hashlib.sha256()
    with path.open('rb') as stream:
        while chunk := stream.read(1024 * 1024):
            result.update(chunk)
    return result.digest()


if __name__ == '__main__':
    handler = partial(SimpleHTTPRequestHandler, directory=str(SITE))
    with ThreadingHTTPServer(('127.0.0.1', 0), handler) as server, sync_playwright() as p:
        Thread(target=server.serve_forever, daemon=True).start()
        try:
            browser = p.chromium.launch(executable_path=shutil.which('chromium'))
            check(browser.new_page(is_mobile=True, viewport={'width': 390, 'height': 844}),
                  f'http://127.0.0.1:{server.server_port}/')
            browser.close()
            print('Recovered interrupted download and matched the signed APK.')
        finally:
            server.shutdown()
