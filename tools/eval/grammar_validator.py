"""Validate text through the pinned llama.cpp grammar sampler, without inference."""

from contextlib import contextmanager
import ctypes as c
import math
import os

from common import CACHE, ROOT, model_configs, read


class ModelParams(c.Structure):
    # llama_model_params from llama.cpp b8225 include/llama.h (Windows x64).
    _fields_ = [(key, c.c_void_p) for key in ("devices", "buft_overrides")] + [
        (key, c.c_int32) for key in ("gpu_layers", "split_mode", "main_gpu")] + [
        (key, c.c_void_p) for key in ("tensor_split", "progress", "user_data", "kv_overrides")] + [
        (key, c.c_bool) for key in ("vocab_only", "mmap", "direct_io", "mlock", "check",
                                   "extra_bufts", "no_host", "no_alloc")]


class Token(c.Structure):
    _fields_ = [("id", c.c_int32), ("logit", c.c_float), ("p", c.c_float)]


class Candidates(c.Structure):
    _fields_ = [("data", c.POINTER(Token)), ("size", c.c_size_t),
                ("selected", c.c_int64), ("sorted", c.c_bool)]


@contextmanager
def validator():
    build = read(ROOT / "models.json")["llamaCpp"]
    if build != "b8225":
        raise ValueError("Update ModelParams for the validator's new llama.cpp ABI")
    dll_dir = CACHE / f"llama-{build}"
    pointer, integer, string = c.c_void_p, c.c_int32, c.c_char_p
    with os.add_dll_directory(str(dll_dir)):
        dll = c.CDLL(str(dll_dir / "llama.dll"))
        ggml = c.CDLL(str(dll_dir / "ggml.dll"))
        ggml.ggml_backend_load.argtypes = [string]
        ggml.ggml_backend_load.restype = pointer
        ggml.ggml_backend_load(os.fsencode(dll_dir / "ggml-cpu-x64.dll"))

        def bind(name, result, *args):
            fn = getattr(dll, "llama_" + name)
            fn.restype, fn.argtypes = result, args
            return fn

        bind("backend_init", None)()
        params = bind("model_default_params", ModelParams)()
        params.vocab_only, params.gpu_layers = True, 0
        model_path = CACHE / model_configs()[1]["file"]
        model = bind("model_load_from_file", pointer, string, ModelParams)(os.fsencode(model_path), params)
        if not model:
            raise ValueError("Unable to load the validator vocabulary")
        vocab = bind("model_get_vocab", pointer, pointer)(model)
        eos = bind("vocab_eos", integer, pointer)(vocab)
        tokenize = bind("tokenize", integer, pointer, string, integer, c.POINTER(integer),
                        integer, c.c_bool, c.c_bool)
        init = bind("sampler_init_grammar", pointer, pointer, string, string)
        sample = bind("sampler_apply", None, pointer, c.POINTER(Candidates))
        accept = bind("sampler_accept", None, pointer, integer)
        free_sampler = bind("sampler_free", None, pointer)

        def check(grammar, text):
            data = text.encode("utf-8")
            ids = (integer * (len(data) + 8))()
            size = tokenize(vocab, data, len(data), ids, len(ids), False, False)
            sampler = init(vocab, grammar.encode("utf-8"), b"root")
            if not sampler or size < 0:
                raise ValueError("Failed to parse grammar or tokenize text")
            try:
                for id_ in [*ids[:size], eos]:
                    token = Token(id_, 0, 0)
                    candidates = Candidates(c.pointer(token), 1, -1, False)
                    sample(sampler, c.byref(candidates))
                    if not math.isfinite(token.logit):
                        return False
                    if id_ != eos:
                        accept(sampler, id_)
                return True
            finally:
                free_sampler(sampler)

        try:
            yield check
        finally:
            bind("model_free", None, pointer)(model)
            bind("backend_free", None)()
