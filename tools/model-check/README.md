# Model check

Checks the notes models from CI, which can reach Hugging Face (`.github/workflows/model-check.yml`):

- `describe.py`: for each model in `models.txt`, the repository's commit, the file's exact size and SHA-256, and what
  the GGUF says about itself (architecture, context, start and end tokens, chat template). What `catalog.json` needs.
- `generate.py`: llama.cpp (the pinned submodule, Skyr's own version) writes each model's notes of `reunion.txt`, a
  made-up twelve-minute meeting in French whose facts are known, from the prompts in `prompts/`: Skyr's own prompt,
  chat format and sampling for that model, made from `NotesWriter` and `ChatFormat`. It prints the notes and how fast
  each model read and wrote, to compare them on one meeting.
