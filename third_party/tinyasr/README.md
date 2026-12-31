# TinyASR

On-device speech recognition, built here into `libicodeasr.so` (`app/src/main/cpp/icode_asr.c`).

- Upstream: <https://github.com/dkaraush/tinyasr>, commit `c2e03f26442ab2e4b9e14c3919a85eede2f86d84`
- Licence: Apache-2.0 (`LICENSE`)
- Taken: `src/`, `include/`, `Cargo.toml` and `LICENSE`, unchanged. `Cargo.lock` is ours: the library depends on nothing.

The sources are copied, not a submodule: upstream's repository is 2 GB, these files are 1 MB. To take a
newer version, replace those files by the ones of the new commit and write its id here.

The language models are not here. Each is downloaded on the phone when the user asks for it, pinned by
its SHA-256 in `domain/voice/TinyAsrModels.kt`.
