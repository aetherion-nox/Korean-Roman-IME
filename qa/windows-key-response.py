"""Compare live desktop broker replies in isolated profiles on a Windows runner.

Run from the workflow root after both installDist builds and LookupLatency.
Measures client request to complete broker response, without TSF or painting.
"""
import concurrent.futures
import math
from pathlib import Path
import shutil
import socket
import statistics
import struct
import subprocess
import tempfile
import time

WORDS = "hanguk hada hua jingji computer coffee sigan han zhongguo ga gim de ap-ag seoul hana kankoku".split()
INPUTS = [word[:i] for word in WORDS for i in range(1, len(word) + 1)]
INPUTS += [word[:i] for word in ("hanguk", "coffee", "jingji") for i in range(len(word)-1, 0, -1)]


def field(data):
    return struct.pack("!I", len(data)) + data


def request(port, token, text, operation):
    frame = (struct.pack("!I", 1) + field(token) + struct.pack("!I", operation)
             + field(text.encode("utf8")) + struct.pack("!iI", -1, 0))
    with socket.create_connection(("127.0.0.1", port), timeout=10) as client:
        client.sendall(frame)
        data = bytearray()
        while chunk := client.recv(8192):
            data.extend(chunk)
        end = time.perf_counter_ns()
        protocol, length = struct.unpack_from("!II", data)
        assert protocol == 1 and struct.unpack_from("!I", data, 12 + length)[0] == 0
        return bytes(data), end


def run(build):
    bench = Path("bench").resolve()
    with tempfile.TemporaryDirectory() as tmp, concurrent.futures.ThreadPoolExecutor(2) as pool:
        root = Path(tmp)
        directory = root / "dictionaries" / "dictionary-37407272-a5cb-4736-9b1c-706e0bb9ab42"
        directory.mkdir(parents=True)
        (directory.parent / "active").write_text(directory.name)
        shutil.copyfile(bench / "lookup.db", directory / "index.db")
        process = subprocess.Popen(["java", "-Xmx384m", "-Djava.util.prefs.userRoot=" + tmp,
                                    "-cp", build + "/desktop/build/install/desktop/lib/*",
                                    "io.github.aetherionnox.koreanroman.desktop.Main", tmp, str(bench / "assets")])
        try:
            endpoint = root / "engine.endpoint"
            for _ in range(400):
                if endpoint.exists():
                    break
                assert process.poll() is None
                time.sleep(.05)
            port, token, *_ = endpoint.read_bytes().split()
            time.sleep(10)
            replies = []
            for phase in ("first", "repeat"):
                preview, complete = [], []
                for text in INPUTS * (1 if phase == "first" else 3):
                    start = time.perf_counter_ns()
                    a, b = [pool.submit(request, int(port), token, text, op) for op in (4, 1)]
                    pre, t1 = a.result()
                    full, t2 = b.result()
                    preview.append((min(t1, t2) - start) / 1e6)
                    complete.append((t2 - start) / 1e6)
                    replies.append((pre, full))
                for stage, samples in (("first reply", preview), ("complete", complete)):
                    print("Broker", build, phase, stage, len(samples), "median %.3f p95 %.3f ms" %
                          (statistics.median(samples), sorted(samples)[math.ceil(.95 * len(samples)) - 1]))
            assert any(len(full) > len(pre) for pre, full in replies)
            return replies
        finally:
            process.terminate()
            process.wait(timeout=15)


if __name__ == "__main__":
    if run("baseline") != run("candidate"):
        raise AssertionError("Preview or full broker responses changed")
    print("Broker replies match byte for byte")
