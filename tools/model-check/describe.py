"""For each model in models.txt: the repository's commit, the file's exact size and SHA-256, and what the GGUF says
about itself (architecture, context, start and end tokens, chat template). What catalog.json needs, read from the
file rather than from a web page. Run by .github/workflows/model-check.yml, which has the network. (Not inspect.py: that would hide Python's own inspect.)"""
import hashlib, json, os, sys, urllib.request
from gguf import GGUFReader

HERE = os.path.dirname(os.path.abspath(__file__))
DIR = os.environ.get("MODELS_DIR", "/tmp/models")


def commit(repo):
    with urllib.request.urlopen(f"https://huggingface.co/api/models/{repo}") as r:
        return json.load(r)["sha"]


def download(url, path):
    if os.path.exists(path):
        return
    tmp = path + ".part"
    urllib.request.urlretrieve(url, tmp)
    os.replace(tmp, path)


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            h.update(block)
    return h.hexdigest()


def field(reader, key):
    f = reader.fields.get(key)
    if f is None:
        return None
    value = f.parts[f.data[0]] if f.data else None
    if f.types and f.types[0].name == "STRING":
        return bytes(value).decode("utf-8", "replace")
    if f.types and f.types[0].name == "ARRAY":
        return f"<array of {len(f.data)}>"
    return value.tolist()[0] if hasattr(value, "tolist") else value


def token(reader, i):
    if i is None:
        return None
    f = reader.fields.get("tokenizer.ggml.tokens")
    return bytes(f.parts[f.data[int(i)]]).decode("utf-8", "replace") if f else None


def main():
    os.makedirs(DIR, exist_ok=True)
    for line in open(os.path.join(HERE, "models.txt")):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        repo, name = line.split()
        sha = commit(repo)
        url = f"https://huggingface.co/{repo}/resolve/{sha}/{name}"
        path = os.path.join(DIR, name)
        download(url, path)
        r = GGUFReader(path)
        arch = field(r, "general.architecture")
        bos, eos = field(r, "tokenizer.ggml.bos_token_id"), field(r, "tokenizer.ggml.eos_token_id")
        info = {
            "url": url,
            "bytes": os.path.getsize(path),
            "sha256": sha256(path),
            "architecture": arch,
            "name": field(r, "general.name"),
            "license": field(r, "general.license"),
            "context_length": field(r, f"{arch}.context_length"),
            "add_bos": field(r, "tokenizer.ggml.add_bos_token"),
            "bos": [bos, token(r, bos)],
            "eos": [eos, token(r, eos)],
        }
        print("MODEL " + json.dumps(info, ensure_ascii=False))
        print("TEMPLATE " + name + "\n" + (field(r, "tokenizer.chat_template") or "(none)") + "\nEND TEMPLATE")
        sys.stdout.flush()
        del r
        os.remove(path)  # the runner's disk doesn't hold them all; generate.py downloads again what it runs


if __name__ == "__main__":
    main()
