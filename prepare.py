import json, zipfile, hashlib, subprocess, sys
from pathlib import Path
cache = Path("build/cache")
cache.mkdir(parents=True, exist_ok=True)
hf = "https://huggingface.co/KittenML/kitten-tts-2-nano/resolve/0843ae614780b04e4260c91b601e374c4b81250d/"
maven = "https://repo.maven.apache.org/maven2/"
ort = maven + "com/microsoft/onnxruntime/"
urls = {
    "dict.json": hf + "g2p/cmu_misaki_us.json",
    "jsoup.jar": maven + "org/jsoup/jsoup/1.18.3/jsoup-1.18.3.jar",
    "pdf.aar": maven + "com/tom-roush/pdfbox-android/2.0.27.0/pdfbox-android-2.0.27.0.aar",
    "ort.aar": ort + "onnxruntime-android/1.23.2/onnxruntime-android-1.23.2.aar",
    "desktop.jar": ort + "onnxruntime/1.23.2/onnxruntime-1.23.2.jar",
}
for line in Path("checksums").read_text().splitlines():
    digest, name = line.split()
    if name == "desktop.jar" and "--test" not in sys.argv:
        continue
    path = cache / name
    if not path.exists():
        subprocess.run(["curl","-fSL","--retry","3",urls.get(name,hf+name),"-o",path],check=True)
    if hashlib.sha256(path.read_bytes()).hexdigest() != digest:
        path.unlink()
        sys.exit("Checksum failed for " + name)
    if name.endswith(".aar"):
        zipfile.ZipFile(path).extractall("build/"+path.stem)
assets = Path("build/assets")
assets.mkdir(exist_ok=True)
(assets/"nano.onnx").write_bytes((cache/"kitten_tts_2_nano_en.onnx").read_bytes())
voice = zipfile.ZipFile(cache/"voices_en.npz").read("otis.npy")
assert len(voice)==128+510*256*4
(assets/"otis.bin").write_bytes(voice[128:])
vocab = json.loads((cache/"vocab.json").read_text())
with (assets/"words.bin").open("wb") as f:
    for word, phones in json.loads((cache/"dict.json").read_text()).items():
        key = word.encode()
        ids = bytes(vocab[p] for p in phones if p in vocab)
        if key and ids:
            f.write(bytes([len(key),len(ids)]) + key + ids)
letters = "A bi si di i ɛf ʤi Aʧ I ʤA kA ɛl ɛm ɛn O pi kju ɑɹ ɛs ti ju vi dʌbəɫju ɛks wI zi"
with (assets/"words.bin").open("ab") as f:
    for i, phones in enumerate(letters.replace("ɫ","l").replace("ʤ","dʒ").split()):
        ids = bytes(vocab[p] for p in phones)
        f.write(bytes([2,len(ids),64,97+i])+ids)
