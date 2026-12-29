#!/usr/bin/env python3
"""Builds the assets that let Shell Cam name subjects and scenes.

  pip install torch transformers litert-torch ai-edge-quantizer
  python tools/build_describer.py <folder of wkcn/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M> [--words]

--words refreshes the vocabulary only.

Only the image half of TinyCLIP ships with the app. The words in subjects.tsv, scenes.tsv and moods.tsv are
turned into vectors here, so adding a word means editing those files and running this again.
"""
import os, sys, tempfile
import numpy as np, torch
from tokenizers import Tokenizer
from transformers import CLIPModel

here = os.path.dirname(os.path.abspath(__file__))
assets = os.path.join(here, "../app/src/main/assets")
source = sys.argv[1]
model = CLIPModel.from_pretrained(source).eval()
tokenizer = Tokenizer.from_file(os.path.join(source, "tokenizer.json"))
END = 49407


def rows(name):
    with open(os.path.join(here, name), encoding="utf-8") as f:
        return [line.rstrip("\n").split("\t") for line in f if line.strip() and line[0] != "#"]


@torch.no_grad()
def embed(prompts, templates):
    total = 0
    for template in templates:
        ids = [tokenizer.encode(template.format(p)).ids for p in prompts]
        n = max(map(len, ids))
        x = torch.tensor([i + [END] * (n - len(i)) for i in ids])
        mask = torch.tensor([[1] * len(i) + [0] * (n - len(i)) for i in ids])
        v = model.text_projection(model.text_model(input_ids=x, attention_mask=mask).pooler_output)
        total = total + v / v.norm(dim=-1, keepdim=True)
    return (total / total.norm(dim=-1, keepdim=True)).numpy()


subjects, scenes, moods = rows("subjects.tsv"), rows("scenes.tsv"), rows("moods.tsv")
vectors = np.concatenate([
    embed([r[1] for r in subjects], ["a photo of {}.", "a close-up photo of {}.", "{}.", "a photo of {} in the scene."]),
    embed([r[0] for r in scenes], ["a photo of {}.", "a photo taken in {}.", "{}."]),
    embed([r[1] for r in moods], ["a photo of {}.", "{}."]),
])
# One signed byte per number: the app normalises each vector again when loading.
np.round(vectors / np.abs(vectors).max(1, keepdims=True) * 127).astype(np.int8).tofile(os.path.join(assets, "describer.bin"))
with open(os.path.join(assets, "describer.tsv"), "w", encoding="utf-8") as f:
    for group, _, en, it in subjects:
        f.write("\t".join(["subject", group, en, "", it, ""]) + "\n")
    for _, en, en_where, it, it_where in scenes:
        f.write("\t".join(["scene", "", en, en_where, it, it_where]) + "\n")
    for mood, prompt in moods:
        f.write("\t".join(["mood", mood, prompt, "", "", ""]) + "\n")


class Eye(torch.nn.Module):
    """RGB in 0..1, NHWC -> unit vector."""

    def __init__(self):
        super().__init__()
        self.model = model
        self.register_buffer("mean", torch.tensor([0.48145466, 0.4578275, 0.40821073]).view(1, 3, 1, 1))
        self.register_buffer("std", torch.tensor([0.26862954, 0.26130258, 0.27577711]).view(1, 3, 1, 1))

    def forward(self, image):
        x = (image.permute(0, 3, 1, 2) - self.mean) / self.std
        return self.model.visual_projection(self.model.vision_model(pixel_values=x).pooler_output)


if __name__ == "__main__" and "--words" not in sys.argv:
    import litert_torch
    from ai_edge_quantizer import quantizer, recipe

    with tempfile.TemporaryDirectory() as tmp:
        big = os.path.join(tmp, "float.tflite")
        litert_torch.convert(Eye().eval(), (torch.zeros(1, 224, 224, 3),)).export(big)
        q = quantizer.Quantizer(big)
        q.load_quantization_recipe(recipe.dynamic_wi8_afp32())
        q.quantize().export_model(os.path.join(assets, "describer.tflite"), overwrite=True)
