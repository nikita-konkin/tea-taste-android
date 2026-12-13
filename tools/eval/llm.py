from contextlib import contextmanager
import hashlib
import json
import os
import socket
import subprocess
import tempfile
import time
import urllib.error
import urllib.request

from common import CACHE, ROOT, SYSTEM, read

OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def elapsed(start):
    return (time.perf_counter() - start) * 1000


class Llama:
    def __init__(self, base, cache, model, device, build):
        self.url = base
        self.cache = cache
        self.model = model
        self.device = device
        self.build = build
        self.system = (ROOT / SYSTEM).read_text(encoding="utf-8").strip()

    def request(self, endpoint, payload=None, timeout=120):
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8") if payload is not None else None
        req = urllib.request.Request(self.url + endpoint, data=data,
                                     headers={"Content-Type": "application/json"})
        try:
            with OPENER.open(req, timeout=timeout) as response:
                return json.load(response)
        except urllib.error.HTTPError as error:
            raise RuntimeError(f"{endpoint}: {error.code} {error.read().decode('utf-8', 'replace')}") from error

    def tokenize(self, content, special=True):
        return self.request("/tokenize", dict(content=content, add_special=special,
                                              parse_special=special))["tokens"]

    def chat(self, user):
        messages = [dict(role="system", content=self.system), dict(role="user", content=user)]
        prompt = self.request("/apply-template", {"messages": messages})["prompt"]
        return self.tokenize(prompt)

    def slot(self, action, filename=None):
        return self.request(f"/slots/0?action={action}", {"filename": filename} if filename else {})

    def complete(self, tokens, grammar=None, limit=0, reuse=False):
        return self.request("/completion", dict(prompt=tokens, grammar=grammar or "",
                                               n_predict=limit, cache_prompt=reuse, id_slot=0,
                                               temperature=0, seed=1))

    def prepare_prefix(self):
        self.cache.mkdir(parents=True, exist_ok=True)
        left, right = self.chat("A"), self.chat("兮")
        length = next((i for i, pair in enumerate(zip(left, right)) if pair[0] != pair[1]),
                      min(len(left), len(right)))
        self.prefix = left[:length]
        if length < 2:
            raise ValueError("No shared system prefix found")
        props = self.request("/props")
        identity = [self.model["sha256"], self.build, props.get("chat_template"),
                    {"enable_thinking": False}, self.model["contextSize"], self.model["threads"],
                    self.device, self.prefix]
        self.filename = hashlib.sha256(json.dumps(identity).encode()).hexdigest() + ".bin"
        self.ensure_prefix()
        try:
            self.restore_prefix()
        except RuntimeError:
            (self.cache / self.filename).unlink(missing_ok=True)
            self.ensure_prefix()
            self.restore_prefix()
        return dict(systemTokens=len(self.tokenize(self.system, False)), prefixTokens=length)

    def ensure_prefix(self):
        if (self.cache / self.filename).is_file():
            return
        self.slot("erase")
        self.complete(self.prefix, reuse=True)
        saved, _ = self.save_prefix()
        if saved != len(self.prefix):
            raise RuntimeError(f"Expected {len(self.prefix)} saved prefix tokens, got {saved}")

    def save_prefix(self):
        staged = self.filename + ".part"
        result = self.slot("save", staged)
        if result["n_saved"] == len(self.prefix):
            (self.cache / staged).replace(self.cache / self.filename)
        return result["n_saved"], result["timings"]["save_ms"]

    def restore_prefix(self):
        result = self.slot("restore", self.filename)
        if result["n_restored"] != len(self.prefix):
            raise RuntimeError("Saved slot contains the wrong prefix length")
        return result

    def measure_prefix(self, reps):
        rows = []
        for _ in range(reps):
            self.slot("erase")
            start = time.perf_counter()
            computed = self.complete(self.prefix, reuse=True)
            recompute = elapsed(start)
            self.slot("erase")
            start = time.perf_counter()
            restored = self.restore_prefix()
            restore = elapsed(start)
            rows.append(dict(recomputeMs=recompute, restoreMs=restore,
                             prefillMs=computed["timings"]["prompt_ms"],
                             restoreNativeMs=restored["timings"]["restore_ms"]))
        return rows

    def extract(self, kind, user, grammar, use_prefix):
        tokens = self.chat(user)
        if len(tokens) + self.model["maxTokens"][kind] > self.model["contextSize"]:
            raise ValueError("Prompt plus generation budget exceeds the 4096-token context")
        self.slot("erase")
        start = time.perf_counter()
        state = "off"
        if use_prefix and tokens[:len(self.prefix)] == self.prefix:
            try:
                self.restore_prefix()
                state = "hit"
            except RuntimeError:
                (self.cache / self.filename).unlink(missing_ok=True)
                self.ensure_prefix()
                self.slot("erase")
                state = "miss"
        elif use_prefix:
            state = "miss"
        result = self.complete(tokens, grammar, self.model["maxTokens"][kind], reuse=state == "hit")
        timing = result["timings"]
        # Report an actual reuse rather than a successful restore that didn't help this call.
        if state == "hit" and timing["prompt_n"] >= len(tokens):
            state = "miss"
        return dict(text=result["content"], prefillMs=timing["prompt_ms"],
                    generateMs=timing["predicted_ms"], totalMs=elapsed(start),
                    tokensIn=len(tokens), tokensOut=timing["predicted_n"], prefixCache=state,
                    error="Generation reached its limit" if result.get("stop_type") == "limit" else None)


@contextmanager
def server(model, device="Vulkan0"):
    build = read(ROOT / "models.json")["llamaCpp"]
    runtime = CACHE / f"llama-{build}" / "llama-server.exe"
    slot_cache = CACHE / "prefix"
    slot_cache.mkdir(exist_ok=True)
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        port = listener.getsockname()[1]
    args = [str(runtime), "-m", str(CACHE / model["file"]), "-c", str(model["contextSize"]),
            "-t", str(model["threads"]), "-tb", str(model["threads"]),
            "--host", "127.0.0.1", "--port", str(port), "-np", "1", "--slot-save-path",
            str(slot_cache), "--cache-ram", "0", "--jinja",
            "--chat-template-kwargs", '{"enable_thinking":false}',
            "--device", device, "-ngl", "0" if device == "none" else "99", "--fit", "off"]
    # Keep environment-defined llama.cpp options out of the benchmark.
    env = {key: value for key, value in os.environ.items()
           if not key.startswith(("LLAMA_ARG_", "LLAMA_CHAT_TEMPLATE_"))}
    api = Llama(f"http://127.0.0.1:{port}", slot_cache, model, device, build)
    with tempfile.TemporaryFile(mode="w+b", dir=CACHE) as log:
        start = time.perf_counter()
        process = subprocess.Popen(args, cwd=runtime.parent, stdout=log, stderr=log, env=env)
        try:
            for _ in range(600):
                if process.poll() is not None:
                    log.seek(0)
                    raise RuntimeError(log.read().decode("utf-8", "replace")[-7000:])
                try:
                    if api.request("/health", timeout=1)["status"] == "ok":
                        break
                except (urllib.error.URLError, TimeoutError, RuntimeError):
                    pass
                time.sleep(0.1)
            else:
                raise TimeoutError("Local llama-server did not become ready")
            yield api, elapsed(start)
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()
