# Notices

## Yogurt

Skyr ports the features and philosophy of [Yogurt](https://github.com/FrigadeHQ/yogurt) to Android. The prompts, text
handling and model catalog in these files are translated from Yogurt's TypeScript, at commit
`d72d90fa4ba75573581201e95e543ed1907bcae4`:

| Skyr | Yogurt |
| --- | --- |
| `core/.../notes/NotesPrompts.kt`, `NotesText.kt`, `NotesWriter.kt` | `app/src/main/notes/enhance.ts` |
| `core/.../ask/AskPrompt.kt` | `app/src/main/library/prompt.ts`, `library/chunks.ts`, `askAbout.ts` |
| `core/.../ask/Filters.kt`, `Kind.kt`, `Vectors.kt`, `Retrieve.kt`, `Indexer.kt`, `Library.kt`, `Words.kt` | `app/src/main/library/filters.ts`, `kind.ts`, `vectors.ts`, `retrieve.ts`, `indexer.ts`, `embedder.ts`, `store.ts` (at commit `369c79c295c8ca611496ebf3a8320fe5c3fb6e55`) |
| `core/.../voices/Voices.kt`, `Cluster.kt` | `app/src/main/voices/run.ts`, `cluster.ts`, `floor.ts`, `assign.ts`, `index.ts` (at commit `369c79c…`) |
| `core/.../ask/Citations.kt`, `MeetingAsk.kt`, `Asker.kt` | `app/src/shared/citations.ts`, `answerPreamble.ts`, `app/src/main/chat.ts`, `library/conversations.ts` (at commit `369c79c…`) |
| `core/.../audio/WavWriter.kt` (`isCanonical`) | `app/src/main/companion/phoneImport.ts` (`phoneWavOk`) |
| `core/src/main/resources/catalog.json` | `catalog/catalog.json` |

Skyr is not affiliated with Frigade, and does not use the Yogurt name or brand.

Yogurt's license:

```
MIT License

Copyright (c) 2026 Frigade

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## whisper.cpp

The speech engines (`speech/`) are [whisper.cpp](https://github.com/ggml-org/whisper.cpp) and its ggml library, built
from source from the git submodule `third_party/whisper.cpp`, pinned to v1.9.5
(`d1be6fde11ac6e0407606b4e42fe72d34add8037`), the version Yogurt ships. Its license, which also covers ggml:

```
MIT License

Copyright (c) 2023-2026 The ggml authors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## llama.cpp

The notes engine (`llm/`) is [llama.cpp](https://github.com/ggml-org/llama.cpp) and its ggml library, built from
source from the git submodule `third_party/llama.cpp`, pinned to release b13005
(`0a069810e605f3d5486bfea489164dba46647614`). Its license is the same MIT license as whisper.cpp's above, with the
same notice: Copyright (c) 2023-2026 The ggml authors.

The chat formats, sampling settings and the removal of control tags in `core/.../engine/ChatFormat.kt` and
`ControlText.kt` follow Yogurt's `app/src/engine/llm.ts`, `sampling.ts` and `control.ts` (MIT, notice above), and the
formats node-llama-cpp writes for it.

## sherpa-onnx and ONNX Runtime

Voices are told apart (`app/.../voices/LocalVoices.kt`) with [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)
1.13.8, Copyright (c) 2022-2026 Xiaomi Corporation, under the Apache License 2.0
(https://www.apache.org/licenses/LICENSE-2.0), and the [ONNX Runtime](https://github.com/microsoft/onnxruntime) it
contains, Copyright (c) Microsoft Corporation, under the MIT license. Unlike whisper.cpp and llama.cpp they are not
built here: the build fetches sherpa-onnx's release AAR from GitHub and checks its SHA-256 (`app/build.gradle.kts`).
Only the 64-bit ARM JNI library and ONNX Runtime go into the app; Skyr's code doesn't change them.

`core/.../voices/SymmetricEigen.kt` is JAMA's symmetric eigendecomposition (tred2, tql2), public domain (MathWorks and
NIST).

## Models

Skyr ships no model. On first use it downloads, after asking, the files listed in `core/src/main/resources/catalog.json`,
each under its own license; the About screen lists them, with the attribution their license asks for:

- Parakeet TDT 0.6B v3 by NVIDIA, CC BY 4.0 — https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3
- Whisper (OpenAI), MIT, GGML conversions by the whisper.cpp project
- Gemma 4 E2B / E4B (Google), Apache 2.0
- Qwen3 1.7B (Alibaba Qwen), Apache 2.0
- Ministral 3 3B Instruct (Mistral AI), Apache 2.0 — https://huggingface.co/mistralai/Ministral-3-3B-Instruct-2512-GGUF
- LFM3 1.7B (Liquid AI), LFM Open License v1.0 —
  https://huggingface.co/LiquidAI/LFM3-1.7B-GGUF/blob/cd0c74c575b5c416f3011b5b4c298077f26ca8c2/LICENSE. Commercial use
  is licensed only to an organization with less than US$10 million in annual revenue (qualified non-profits are exempt
  for non-commercial or research use). Skyr doesn't distribute the file: the phone downloads it, unchanged, from Liquid
  AI's repository, and the About screen and the model's card in Settings say so before it is used.
- EmbeddingGemma 300M (Google), Gemma Terms of Use
- TitaNet Large by NVIDIA, CC BY 4.0 — https://huggingface.co/nvidia/speakerverification_en_titanet_large, as the ONNX
  file converted by the sherpa-onnx project

## Document templates

`core/src/main/resources/library-templates.json`, the template library (meetings, projects, sales, work on site), is
adapted from "Professional Document Generator" v1.0, a package of French document templates provided by C-Cure: an
original work, in the spirit of PLAUD's template library, that contains none of PLAUD's templates. Skyr keeps 21 of its
36 templates, those it didn't already have, simplified for the phone's models (two tables at most, fewer columns), with
its writing rules on decisions, dates and opinions.

## C-Cure Systems logo

`app/src/main/res/drawable-nodpi/pdf_logo_default.png`, the default logo on shared PDFs, belongs to C-Cure Systems and
is not covered by the MIT license above. It can be changed or removed in the app's settings; forks should replace it.
