# Vendored TinyASR

This directory contains the pure-Rust speech recognition engine from
[`dkaraush/tinyasr`](https://github.com/dkaraush/tinyasr) pinned at commit
`c2e03f26442ab2e4b9e14c3919a85eede2f86d84` (`v0.1.0`), licensed under the
Apache License 2.0 (see [`LICENSE`](LICENSE)).

Only the library source (`Cargo.toml`, `LICENSE`, `include/`, and `src/`) is
vendored here — zero external Rust crates are required. The SyncMe Android JNI
bridge lives in [`jni/tinyasr_jni.c`](jni/tinyasr_jni.c).

Pre-trained bilingual Persian/English (`en-fa`) INT4 models from
[`TelegramMessenger/TinyASR`](https://huggingface.co/TelegramMessenger/TinyASR)
(also Apache-2.0) are **not** committed to Git; they are downloaded, verified
by pinned byte size and SHA-256 checksum, and bundled into APK assets at build
time via `tools/tinyasr/fetch-models.py`.
