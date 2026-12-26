#!/usr/bin/env python3
"""Evaluates Clojure in this checkout's running REPL (`make repl` starts it) and
prints what it printed and returned: python3 server/repl_eval.py '(+ 1 2)', or the
code on stdin. Tests on fresh code and an empty server (server/dev/user.clj):
(t 'loretile.server.access-test), one of them: (t 'loretile.server.access-test/a-test).
After an edit, without a new server: (require 'loretile.server.trace :reload).
Exit code 1 on an error, and when `t` found a failure."""
import os, socket, sys

PORT = os.path.join(os.path.dirname(os.path.abspath(__file__)), ".nrepl-port")


def enc(x):
    if isinstance(x, dict):
        return b"d" + b"".join(enc(k) + enc(x[k]) for k in sorted(x)) + b"e"
    b = x.encode()
    return str(len(b)).encode() + b":" + b


def dec(f):
    c = f.read(1)
    if not c:
        raise EOFError("the REPL closed the connection")
    if c == b"i":
        return int(b"".join(iter(lambda: f.read(1), b"e")))
    if c in b"ld":
        xs = []
        while (x := dec(f)) is not None:
            xs.append(x)
        return xs if c == b"l" else dict(zip(xs[::2], xs[1::2]))
    if c == b"e":
        return None
    n = c + b"".join(iter(lambda: f.read(1), b":"))
    return f.read(int(n)).decode()


def main():
    code = sys.argv[1] if len(sys.argv) > 1 else sys.stdin.read()
    if not os.path.exists(PORT):
        sys.exit("no REPL here: run `make repl` in this checkout first")
    s = socket.create_connection(("127.0.0.1", int(open(PORT).read())))
    s.sendall(enc({"op": "eval", "code": code}))
    f, bad = s.makefile("rb"), False
    while True:
        m = dec(f)
        sys.stdout.write(m.get("out", "") + m.get("err", ""))
        if "value" in m:
            print("=>", m["value"])
            bad = bad or (m["value"] == "false" and code.lstrip().startswith("(t "))
        bad = bad or "eval-error" in m.get("status", [])
        if "done" in m.get("status", []):
            sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main()
