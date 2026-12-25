"""Prépare Estelle (Pocket TTS français) pour sherpa-onnx.

usage : adapte.py <originaux : onnx/french de stephvax/pocket-tts-onnx> <estelle.wav, 24 kHz mono> <dossier de sortie>
estelle.wav : unmute-prod-website/developpeuse-3.wav de kyutai/tts-voices (CC0), ramené à 24 kHz.
Ensuite, retouche.py en tire ce que Réserve applique sur le téléphone.
"""
import json, os, shutil, sys, wave
import numpy as np, onnx, onnxruntime, sentencepiece
from onnx import TensorProto as T, helper as h, numpy_helper as nh

S, WAV, D = sys.argv[1:4]
os.makedirs(D, exist_ok=True)
src = lambda n: onnx.load(os.path.join(S, n))
out = lambda n: os.path.join(D, n)


def rename(g, old, new):
    for n in g.node:
        n.input[:] = [new if x == old else x for x in n.input]
        n.output[:] = [new if x == old else x for x in n.output]


def around(g, pre, post):
    nodes = list(g.node); del g.node[:]; g.node.extend(pre + nodes + post)


def half_inputs(g):
    """sherpa-onnx ne passe que du float32 : les états en float16 sont convertis à l'entrée…"""
    pre = []
    for i in g.input:
        if i.type.tensor_type.elem_type == T.FLOAT16:
            rename(g, i.name, i.name + "_h"); pre.append(h.make_node("Cast", [i.name], [i.name + "_h"], to=T.FLOAT16))
            i.type.tensor_type.elem_type = T.FLOAT
    return pre


def half_output(g, x):
    """… et à la sortie."""
    rename(g, x.name, x.name + "_h"); x.type.tensor_type.elem_type = T.FLOAT
    return h.make_node("Cast", [x.name + "_h"], [x.name], to=T.FLOAT)


# Modèle principal : états en float32, sorties de forme [1, n].
m = src("flow_lm_main_int8.onnx"); g = m.graph; pre, post = half_inputs(g), []
g.initializer.append(nh.from_array(np.array([1, -1], np.int64), "forme2"))
for x in g.output:
    if x.type.tensor_type.elem_type == T.FLOAT16: post.append(half_output(g, x))
    elif x.name in ("conditioning", "eos_logit"):
        rename(g, x.name, x.name + "_p"); post.append(h.make_node("Reshape", [x.name + "_p", "forme2"], [x.name]))
        x.CopyFrom(h.make_tensor_value_info(x.name, T.FLOAT, [1, 1024 if x.name == "conditioning" else 1]))
around(g, pre, post); onnx.save(m, out("lm_main.int8.onnx"))

# Flux : accepte c en [1, 1024].
m = src("flow_lm_flow.onnx"); g = m.graph; rename(g, "c", "c_p")
g.initializer.append(nh.from_array(np.array([1024], np.int64), "formec"))
around(g, [h.make_node("Reshape", ["c", "formec"], ["c_p"])], [])
[x for x in g.input if x.name == "c"][0].CopyFrom(h.make_tensor_value_info("c", T.FLOAT, [1, 1024])); onnx.save(m, out("lm_flow.onnx"))

# Décodeur : états en float32.
m = src("mimi_decoder.onnx"); g = m.graph; pre = half_inputs(g)
around(g, pre, [half_output(g, x) for x in g.output if x.type.tensor_type.elem_type == T.FLOAT16]); onnx.save(m, out("decoder.onnx"))

shutil.copy(os.path.join(S, "text_conditioner.onnx"), out("text_conditioner.onnx"))

# La voix : l'encodeur est remplacé par l'empreinte d'Estelle, qui ne dépend plus du son donné (pas de copie de voix).
w = wave.open(WAV); assert w.getframerate() == 24000 and w.getnchannels() == 1
a = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float32)[:24000 * 13] / 32768
e = onnxruntime.InferenceSession(os.path.join(S, "mimi_encoder.onnx"))
e = e.run(None, {e.get_inputs()[0].name: a[None, None]})[0]
e = np.concatenate([np.load(os.path.join(S, "bos_before_voice.npy")).astype(np.float32).reshape(1, 1, 1024), e], axis=1)
g = h.make_graph([h.make_node("Identity", ["estelle"], ["latents_with_bos"])], "estelle",
                 [h.make_tensor_value_info("audio", T.FLOAT, [1, 1, None])],
                 [h.make_tensor_value_info("latents_with_bos", T.FLOAT, list(e.shape))], [nh.from_array(e, "estelle")])
m = h.make_model(g, opset_imports=[h.make_opsetid("", 17)]); m.ir_version = 8; onnx.checker.check_model(m); onnx.save(m, out("estelle.onnx"))

# Vocabulaire et scores, tirés de tokenizer.model.
sp = sentencepiece.SentencePieceProcessor(model_file=os.path.join(S, "tokenizer.model"))
ids = range(sp.get_piece_size())
json.dump({sp.id_to_piece(i): i for i in ids}, open(out("vocab.json"), "w"), ensure_ascii=False)
json.dump({sp.id_to_piece(i): sp.get_score(i) for i in ids}, open(out("token_scores.json"), "w"), ensure_ascii=False)
