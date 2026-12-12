# Model check

Checks the notes models from CI, which can reach Hugging Face (`.github/workflows/model-check.yml`):

- `describe.py`: for each model in `models.txt`, the repository's commit, the file's exact size and SHA-256, and what
  the GGUF says about itself (architecture, context, start and end tokens, chat template). What `catalog.json` needs.
- `generate.py`: llama.cpp (the pinned submodule, Skyr's own version) writes each model's notes of two made-up meetings
  in French whose facts are known: `reunion.txt` (eight minutes, three named people, a budget, dates and a condition)
  and `prospect.txt` (a sales call recorded by "You", with a number changed on the way, a personal call to leave out
  and a competitor's price). The prompts in `prompts/` are Skyr's own prompt, chat format and sampling for each model,
  made from `NotesWriter` and `ChatFormat`; LFM3 also runs the short prompt of the small models. It prints the notes
  and how fast each model read and wrote, to compare them.
