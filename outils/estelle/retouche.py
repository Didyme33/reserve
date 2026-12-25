"""Écrit les retouches d'Estelle (assets/retouches) et son entrée au catalogue.

usage : retouche.py <originaux : onnx/french de stephvax/pocket-tts-onnx> <paquet adapté par adapte.py et voix.py>
Chaque retouche est appliquée et comparée au paquet avant d'être écrite. Format : voir store/Patch.kt.
"""
import hashlib, json, os, struct, sys, zlib
import onnx

S, P = sys.argv[1:3]
R = os.path.join(os.path.dirname(__file__), "../../app/src/main/assets/")
ID = "pocket-fr-estelle"
URL = "https://huggingface.co/stephvax/pocket-tts-onnx/resolve/2e4b52667ad0a0f45de61b0bf5065d320c0bdb28/onnx/french/"
FILES = [  # rôle, fichier du paquet, original (None : tout est dans l'APK)
    ("lm-main", "lm_main.int8.onnx", "flow_lm_main_int8.onnx"),
    ("lm-flow", "lm_flow.onnx", "flow_lm_flow.onnx"),
    ("decoder", "decoder.onnx", "mimi_decoder.onnx"),
    ("text-conditioner", "text_conditioner.onnx", "text_conditioner.onnx"),
    ("encoder", "estelle.onnx", None),
    ("vocab", "vocab.json", None),
    ("token-scores", "token_scores.json", None),
]
sha = lambda b: hashlib.sha256(b).hexdigest()
op = lambda fresh, start, n: struct.pack(">IQQ", len(fresh), start, n) + fresh


def diff(a, b, path):
    """Les poids du modèle sont copiés de l'original ; le reste est neuf."""
    ops, pos, after_a, after_b = [], 0, 0, 0
    for t in onnx.load(path).graph.initializer:
        r = t.raw_data
        if len(r) < 512: continue
        j, i = b.find(r, after_b), a.find(r, after_a)
        if i < 0: i = a.find(r)
        if i < 0 or j < 0: continue
        ops.append(op(b[pos:j], i, len(r)))
        pos = after_b = j + len(r); after_a = i + len(r)
    return b"".join(ops) + op(b[pos:], 0, 0)


def rebuild(a, d):
    out, k = bytearray(), 0
    while k < len(d):
        n, i, c = struct.unpack_from(">IQQ", d, k); k += 20
        out += d[k:k + n]; k += n; out += a[i:i + c]
    return bytes(out)


files = []
for role, name, src in FILES:
    b = open(os.path.join(P, name), "rb").read()
    a = open(os.path.join(S, src), "rb").read() if src else b""
    f = {"role": role, "path": name, "size": len(b), "sha256": sha(b), "url": URL + src if src else ""}
    if a != b:
        d = diff(a, b, os.path.join(P, name)) if src else op(b, 0, 0)
        assert rebuild(a, d) == b, name
        asset = f"retouches/{ID}/{name}.retouche"
        os.makedirs(os.path.dirname(R + asset), exist_ok=True)
        open(R + asset, "wb").write(zlib.compress(d, 9))
        f["adapt"] = {"asset": asset, **({"size": len(a), "sha256": sha(a)} if src else {})}
    files.append(f)
spec = {"id": ID, "name": "Estelle · Kyutai", "kind": "tts", "engine": "pocket", "languages": ["fr"],
        "forcedLanguage": True, "streaming": False, "sizeBytes": sum(f["size"] for f in files), "files": files}
cat = [m for m in json.load(open(R + "catalog.json")) if m["id"] != ID]
at = max(i for i, m in enumerate(cat) if m["kind"] == "tts" and m["languages"] == ["fr"]) + 1
cat.insert(at, spec)
open(R + "catalog.json", "w").write(json.dumps(cat, ensure_ascii=False, indent=1))
print(spec["sizeBytes"], "octets")
