import re, shutil, json, zipfile, hashlib, subprocess, sys
from pathlib import Path
cache = Path("build/cache")
cache.mkdir(parents=True, exist_ok=True)
hf = "https://huggingface.co/KittenML/kitten-tts-2-nano/resolve/0843ae614780b04e4260c91b601e374c4b81250d/"
mini = "https://huggingface.co/KittenML/kitten-tts-2-mini/resolve/8e89ae2a718ee4bb893c67d67657e520e6112faf/"
maven = "https://repo.maven.apache.org/maven2/"
ort = maven + "com/microsoft/onnxruntime/"
lexicon = "misaki-0.9.4-py3-none-any.whl"
mini_urls = {
    "kitten_tts_2_mini.onnx": mini + "kitten_tts_2_mini.onnx",
    "mini_voices_en.npz": mini + "voices_en.npz",
    "mini_vocab.json": mini + "vocab.json",
}
urls = {
    **{name: "https://raw.githubusercontent.com/festvox/flite/v2.2/lang/cmulex/" + name
       for name in ("cmu_lts_model.c", "cmu_lts_model.h", "cmu_lts_rules.c")},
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
    if name == "desktop.jar" and "--test" not in sys.argv:
        continue
    path = cache / name
    if not path.exists():
        url = urls.get(name, hf + name)
        sources = [url]
        if url.startswith(maven):
            # Hosted runners can share a rate-limited Maven Central address.
            sources.append("https://maven-central.storage-download.googleapis.com/maven2/" + url[len(maven):])
        for source in sources:
            result = subprocess.run(["curl", "-fSL", "--retry", "3", "--remove-on-error",
                                     source, "-o", path])
            if result.returncode == 0:
                break
        result.check_returncode()
    if hashlib.sha256(path.read_bytes()).hexdigest() != digest:
        path.unlink()
        sys.exit("Checksum failed for " + name)
    if name.endswith(".aar"):
        zipfile.ZipFile(path).extractall("build/"+path.stem)
assets = Path("build/assets")
assets.mkdir(exist_ok=True)
vocab = json.loads((cache/"vocab.json").read_text())
mini_vocab = json.loads((cache/"mini_vocab.json").read_text())
assert vocab.items() <= mini_vocab.items()
models = [
    ("nano", "kitten_tts_2_nano_en.onnx", "voices_en.npz", "otis.bin"),
    ("mini", "kitten_tts_2_mini.onnx", "mini_voices_en.npz", "mini_otis.bin"),
]
for model, weights, voices, output in models:
    shutil.copyfile(cache/weights, assets/(model+".onnx"))
    with zipfile.ZipFile(cache/voices) as archive:
        voice = archive.read("otis.npy")
    assert len(voice)==128+510*256*4
    (assets/output).write_bytes(voice[128:])
words = json.loads((cache/"dict.json").read_text())
# Keep the vowel in "hand" without forcing stress. Kitten supplies ʌnd.
words["and"] = "ænd"
with zipfile.ZipFile(cache/lexicon) as z:
    for tier in ("gold", "silver"):
        extra = json.loads(z.read("misaki/data/us_"+tier+".json"))
        if tier == "gold":
            # Keep alternate readings under reserved keys. The plain entries
            # still reproduce the exact phrase boundaries of older recordings.
            for word, forms in extra.items():
                if not isinstance(forms, dict) or not re.fullmatch("[a-z]+", word):
                    continue
                if "VERB" in forms or "NOUN" in forms:
                    verb = forms.get("VERB", forms["DEFAULT"])
                    noun = forms.get("NOUN", forms["DEFAULT"])
                    if verb != noun:
                        words["@verb:"+word] = verb
                        words["@noun:"+word] = noun
                if "VBD" in forms:
                    words["@past:"+word] = forms["VBD"]
                    words["@base:"+word] = forms["DEFAULT"]
            for word in ("learned", "bass", "minute"):
                words["@adj:"+word] = extra[word]["ADJ"]
            words["@verb:close"] = extra["close"]["VERB"]
            words["@verb:lead"] = extra["lead"]
            # Misaki's weak forms depend on the following sound.
            words["@end:to"] = extra["to"]
            words["@weak:to"] = "tə"
            words["@vowel:to"] = "tʊ"
            words["@vowels"] = "AIOQWYaeiouɑɐɒæɔəɚɛɜɨɪɯøœʊʌᵊᵻ"
            for key, phones in words.items():
                if key.startswith("@") and (not phones or any(p not in vocab for p in phones)):
                    sys.exit("Invalid pronunciation for " + key)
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

# Compile Flite's English letter-to-sound decision trees. Only the compact
# lookup data ships on the phone. No native Flite library or C compiler.
def kitten_phone(phone):
    sounds = {
        "aa":"ɑ", "ae":"æ", "ah":"ʌ", "ao":"ɔ", "aw":"W", "ax":"ə",
        "ay":"I", "eh":"ɛ", "er":"ɜɹ", "ey":"A", "ih":"ɪ", "iy":"i",
        "ow":"O", "oy":"Y", "uh":"ʊ", "uw":"u", "ch":"ʧ", "dh":"ð",
        "g":"ɡ", "hh":"h", "jh":"ʤ", "ng":"ŋ", "r":"ɹ", "sh":"ʃ",
        "th":"θ", "y":"j", "zh":"ʒ",
    }
    if phone == "er0":
        return "əɹ"
    if phone[-1].isdigit():
        return ("ˈ" if phone.endswith("1") else "") + sounds[phone[:-1]]
    return sounds.get(phone, phone)

def compile_lts():
    import struct
    rules = (cache/"cmu_lts_rules.c").read_text()
    labels = re.findall(r'"([^"]+)"', rules.split("cmu_lts_phone_table")[1].split("};")[0])
    leaves = [b""]
    assert labels[0] == "epsilon"
    for label in labels[1:]:
        phones = "".join(kitten_phone(p) for p in label.split("-"))
        leaves.append(bytes(vocab[p] for p in phones))
    header = (cache/"cmu_lts_model.h").read_text()
    states = {key: int(lo,16) + 256*int(hi,16) for key,lo,hi in
              re.findall(r"#define (LTS_STATE_\w+) (0x\w+),(0x\w+)", header)}
    # 26 roots followed by six-byte nodes. Branches test one of the three
    # letters on either side. Leaves contain up to four output token IDs.
    data = bytearray(struct.pack(">26H", *(states["LTS_STATE_"+c+"_0"] for c in "abcdefghijklmnopqrstuvwxyz")))
    for line in (cache/"cmu_lts_model.c").read_text().splitlines():
        if not re.match(r"\s*\d+,", line):
            continue
        fields = [s.strip() for s in line.split(",")]
        feature = int(fields[0])
        if feature == 0:  # trailing sentinel
            break
        if feature == 255:
            ids = leaves[int(fields[1])]
            assert len(ids) <= 4
            data.extend(struct.pack(">BB4s", 0, len(ids), ids))
        else:
            assert 1 <= feature <= 6
            offset = feature - 4 if feature <= 3 else feature - 3
            data.extend(struct.pack(">bcHH", offset, fields[1][1].encode(), states[fields[2]], states[fields[3]]))
    assert len(data) == 52 + 6 * (max(states.values()) + 1)
    (assets/"lts.bin").write_bytes(data)

compile_lts()
