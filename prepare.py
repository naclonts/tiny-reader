import re, shutil, json, zipfile, hashlib, subprocess, sys
from pathlib import Path
cache = Path("build/cache")
cache.mkdir(parents=True, exist_ok=True)
hf = "https://huggingface.co/KittenML/kitten-tts-2-nano/resolve/0843ae614780b04e4260c91b601e374c4b81250d/"
mini = "https://huggingface.co/KittenML/kitten-tts-2-mini/resolve/8e89ae2a718ee4bb893c67d67657e520e6112faf/"
maven = "https://repo.maven.apache.org/maven2/"
ort = maven + "com/microsoft/onnxruntime/"
lexicon = "misaki-0.9.4-py3-none-any.whl"
include_mini = "--with-mini" in sys.argv
mini_urls = {
    "kitten_tts_2_mini.onnx": mini + "kitten_tts_2_mini.onnx",
    "mini_voices_en.npz": mini + "voices_en.npz",
    "mini_vocab.json": mini + "vocab.json",
}
urls = {
    **mini_urls,
    lexicon: "https://files.pythonhosted.org/packages/82/ec/0ee4110ddb54278b8f21c40a140370ae8f687036c4edf578316602697c56/" + lexicon,
    "dict.json": hf + "g2p/cmu_misaki_us.json",
    "jsoup.jar": maven + "org/jsoup/jsoup/1.18.3/jsoup-1.18.3.jar",
    "pdf.aar": maven + "com/tom-roush/pdfbox-android/2.0.27.0/pdfbox-android-2.0.27.0.aar",
    "ort.aar": ort + "onnxruntime-android/1.23.2/onnxruntime-android-1.23.2.aar",
    "desktop.jar": ort + "onnxruntime/1.23.2/onnxruntime-1.23.2.jar",
}
for line in Path("checksums").read_text().splitlines():
    digest, name = line.split()
    if name in mini_urls and not include_mini:
        continue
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
vocab = json.loads((cache/"vocab.json").read_text())
models = [("nano", "kitten_tts_2_nano_en.onnx", "voices_en.npz", "otis.bin")]
if include_mini:
    mini_vocab = json.loads((cache/"mini_vocab.json").read_text())
    assert vocab.items() <= mini_vocab.items()
    models.append(("mini", "kitten_tts_2_mini.onnx", "mini_voices_en.npz", "mini_otis.bin"))
else:
    # A previous build may have staged the optional model.
    for name in ("mini.onnx", "mini_otis.bin"):
        (assets/name).unlink(missing_ok=True)
for model, weights, voices, output in models:
    shutil.copyfile(cache/weights, assets/(model+".onnx"))
    with zipfile.ZipFile(cache/voices) as archive:
        voice = archive.read("otis.npy")
    assert len(voice)==128+510*256*4
    (assets/output).write_bytes(voice[128:])
words = json.loads((cache/"dict.json").read_text())
with zipfile.ZipFile(cache/lexicon) as z:
    for tier in ("gold", "silver"):
        extra = json.loads(z.read("misaki/data/us_"+tier+".json"))
        for word, phones in extra.items():
            key = word.lower()
            if (key not in words and re.fullmatch("[a-z]+(?:'[a-z]+)*", key)
                    and isinstance(phones, str) and phones and all(p in vocab for p in phones)):
                words[key] = phones
with (assets/"words.bin").open("wb") as f:
    for word, phones in words.items():
        key = word.encode()
        ids = bytes(vocab[p] for p in phones if p in vocab)
        if key and ids:
            f.write(bytes([len(key),len(ids)]) + key + ids)
letters = "A bi si di i ɛf ʤi Aʧ I ʤA kA ɛl ɛm ɛn O pi kju ɑɹ ɛs ti ju vi dʌbəɫju ɛks wI zi"
with (assets/"words.bin").open("ab") as f:
    for i, phones in enumerate(letters.replace("ɫ","l").replace("ʤ","dʒ").split()):
        ids = bytes(vocab[p] for p in phones)
        f.write(bytes([2,len(ids),64,97+i])+ids)
