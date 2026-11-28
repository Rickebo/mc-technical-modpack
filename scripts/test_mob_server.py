"""Start Mob Utils in a dedicated SERVER JVM, then stop it through a PTY console."""
import argparse
import errno
import os
from pathlib import Path
import pty
import selectors
import signal
import subprocess
import time


def smoke(module, timeout):
    module = module.resolve()
    (module / "run").mkdir(exist_ok=True)
    (module / "run/eula.txt").write_text("eula=true\n")
    log_path = module / "build/server-smoke.log"
    log_path.parent.mkdir(exist_ok=True)
    master, slave = pty.openpty()
    process = subprocess.Popen(["./gradlew", "--no-daemon", "runServer", "--args=--nogui", "--console=plain"],
                               cwd=module, stdin=slave, stdout=slave, stderr=slave, start_new_session=True)
    os.close(slave)
    started = False
    output = ""
    deadline = time.monotonic() + timeout
    selector = selectors.DefaultSelector()
    selector.register(master, selectors.EVENT_READ)
    try:
        with log_path.open("w") as log:
            while time.monotonic() < deadline:
                events = selector.select(0.5)
                if events:
                    try:
                        data = os.read(master, 65536)
                    except OSError as exc:
                        if exc.errno != errno.EIO:
                            raise
                        break
                    if not data:
                        break
                    text = data.decode("utf-8", errors="replace")
                    log.write(text)
                    log.flush()
                    output += text
                    if not started and "Done (" in output:
                        started = True
                        os.write(master, b"stop\n")
                elif process.poll() is not None:
                    break
            else:
                raise TimeoutError("Dedicated server did not start and stop before the timeout")
        code = process.wait(timeout=30)
        if code != 0 or not started or "mob_utils" not in output:
            raise RuntimeError(f"Dedicated server smoke failed (exit {code}); see {log_path}")
        print(f"Mob Utils dedicated SERVER startup/stop passed; log: {log_path}")
    finally:
        if process.poll() is None:
            os.killpg(process.pid, signal.SIGKILL)
            process.wait()
        selector.close()
        os.close(master)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--module", type=Path, default=Path("mods/mob-utils"))
    parser.add_argument("--timeout", type=int, default=300)
    args = parser.parse_args()
    smoke(args.module, args.timeout)
