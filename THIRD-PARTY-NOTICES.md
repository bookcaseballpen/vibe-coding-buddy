# Third-party notices

Vibe Coding Buddy's own code is under the license in `LICENSE`. The speech-to-text part uses the third-party works below.
**No model file is stored in this repository.** They are downloaded from the pinned upstream commit and checked against
`third_party/tinyasr/manifest.json` by `scripts/tinyasr_fetch.py`, and are kept in the git-ignored folder
`third_party/tinyasr/cache/`.

How each statement was checked is marked: **[verified]** means read from the named file at the pinned commit (or, for
Silero, from its own repository) on 2027-01-01; **[reported]** means only stated by someone else and not independently
confirmed.

## TinyASR

- Project: tinyasr, https://github.com/dkaraush/tinyasr
- License: Apache License 2.0 **[verified]**: the `LICENSE` file at the pinned commit is the standard Apache License 2.0
  text (sha256 `cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30`), `Cargo.toml` says
  `license = "Apache-2.0"`, and the README's "License" section says the model files in `models/` are under it too.
- Pinned commit: `c2e03f26442ab2e4b9e14c3919a85eede2f86d84`. Upstream has no releases or tags.
- Files used (from `models/` at that commit, each `.gz`, unpacked; sizes and SHA-256 in the manifest):
  `zh.tzf` (Chinese model), `en-ru-uk.tzf` (English, Russian, Ukrainian model), `tinylid.bin` (language detector).
- From the project's README ("License"), as it asks **[verified]**:

> tinyasr, including the model files in `models/`, is licensed under the [Apache License 2.0](LICENSE).
>
> Models were trained primarily on [YODAS v3](https://huggingface.co/datasets/espnet/yodas3) (ESPnet, [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/)), a corpus of Creative Commons-licensed YouTube audio; see the dataset card for per-source attribution. Voice activity detection uses [Silero VAD](https://github.com/snakers4/silero-vad) (MIT).

The full Apache License 2.0 text is at https://www.apache.org/licenses/LICENSE-2.0 and is the `LICENSE` file of the
upstream repository at the pinned commit. Copy it next to any binary that bundles the models or the library.
The upstream repository has no separate `NOTICE` file at that commit **[verified]**.

The Android library `libtinyasr.so` is built from this source by `scripts/tinyasr_android_build.py` (not stored in
this repository either). It contains compiled code of TinyASR and of the Rust standard library (below).

## Rust standard library (compiled into libtinyasr.so)

- Project: Rust, https://github.com/rust-lang/rust, version 1.101.0 (`rust-std-1.101.0-aarch64-linux-android`, SHA-256
  in `scripts/tinyasr_android_build.py`).
- License: MIT or Apache License 2.0, at the user's choice **[reported]**: this is what the Rust project states for its
  standard library; its `COPYRIGHT` and license files were not read for this notice. Check them before a public release.

## YODAS v3 (training data of the TinyASR models)

- Dataset: YODAS v3, ESPnet, https://huggingface.co/datasets/espnet/yodas3
- License: Creative Commons Attribution 3.0 (CC BY 3.0), https://creativecommons.org/licenses/by/3.0/
  **[reported]**: this is what the TinyASR README states; the dataset card itself was not read for this notice, and its
  per-source attribution is not reproduced here.
- This repository contains no part of the dataset. The models were "trained primarily" on it (TinyASR README,
  **[verified]**), so the credit above is given as upstream asks.

## Silero VAD

- Project: Silero VAD, Silero Team, https://github.com/snakers4/silero-vad
- License: MIT **[verified]**: the `LICENSE` file in the Silero VAD repository is the MIT license with
  "Copyright (c) 2020-present Silero Team" (read 2027-01-01, current default branch), and the TinyASR README also says MIT.
  **Not verified:** the TinyASR repository carries no Silero license file or version note beside `silero_vad.onnx`, so
  which Silero release the bundled copy comes from is not recorded upstream (it is the file whose SHA-256 is in the manifest).
- Used file: `silero_vad.onnx`, the copy in TinyASR's `models/` at the pinned commit.

```
MIT License

Copyright (c) 2020-present Silero Team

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
