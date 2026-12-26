# Offline voice libraries (armeabi-v7a only)

- `sherpa-onnx-2.0.4-armeabi-v7a.aar` — sherpa-onnx v2.0.4 (Apache-2.0) from
  https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar,
  with the arm64-v8a, x86 and x86_64 native folders removed. Runs the Piper voice offline.
- `piper-phonemize-1.6.1-armeabi-v7a-en.aar` — piper-phonemize v1.6.1 (GPL-3.0, uses espeak-ng) from
  https://jitpack.io/com/github/csukuangfj/piper-phonemize/piper-phonemize/v1.6.1/,
  with other ABIs removed and only the English dictionary (`en_dict`) kept. Turns text into Piper sounds.

Voice: `app/src/main/assets/piper/en_US-lessac-low.onnx` + `tokens.txt` from
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-lessac-low-int8.tar.bz2
(see `MODEL_CARD` for the voice's dataset licence).
