"""Build the static download page from the signed APK and sample audio."""
import hashlib
import json
import shutil
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / 'build'
OUT = BUILD / 'download'
CHUNK = 2 * 1024 * 1024


def main():
    version = ET.parse(ROOT / 'AndroidManifest.xml').getroot().attrib[
        '{http://schemas.android.com/apk/res/android}versionName']
    apk = BUILD / 'TinyReader.apk'
    size = apk.stat().st_size
    if not size:
        raise ValueError('Empty APK')
    digest = hashlib.sha256()
    hashes = []
    parts = OUT / 'parts'
    parts.mkdir(parents=True, exist_ok=True)
    with apk.open('rb') as stream:
        while block := stream.read(CHUNK):
            digest.update(block)
            name = hashlib.sha256(block).hexdigest()
            hashes.append(name)
            (parts / (name + '.bin')).write_bytes(block)

    shutil.copyfile(ROOT / 'docs/tiny-reader.png', OUT / 'reader.png')
    shutil.copyfile(ROOT / 'docs/night.png', OUT / 'night.png')
    for model, sample in [('nano', 'otis'), ('mini', 'mini')]:
        shutil.copyfile(BUILD / (sample + '.wav'), OUT / (model + '.wav'))

    page = Path(__file__).with_name('index.html').read_text(encoding='utf-8')
    page = page.replace('@VERSION@', version).replace('@SHA@', digest.hexdigest())
    page = page.replace('@MB@', str(round(size / 1_000_000)))
    page = page.replace('@MANIFEST@', json.dumps(dict(size=size, chunk=CHUNK, hashes=hashes)))
    (OUT / 'index.html').write_text(page, encoding='utf-8')
    print(f'{OUT} · {size} bytes · {len(hashes)} parts · {digest.hexdigest()}')


if __name__ == '__main__':
    main()
