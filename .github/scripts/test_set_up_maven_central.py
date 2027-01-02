"""Tests set-up-maven-central.sh in a real terminal. test-release.sh starts it.

GitHub, Maven Central and the key server are stand-ins on this computer, and the folder of the key is a temporary one.
Needs gpg, curl, jq, zip and unzip.
"""

import base64
import json
import os
import pty
import re
import select
import shutil
import subprocess
import sys
import tempfile
import termios
import threading
import time
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from urllib.parse import parse_qs

SCRIPT = Path(__file__).with_name("set-up-maven-central.sh")
ADDRESS = "test@example.com"
NAME = f"guardian-java-sdk releases <{ADDRESS}>"
TOKEN = ("name-of-the-token", "password-of-the-token")
NEW_TOKEN = ("name-of-the-new-token", "password-of-the-new-token")
PASSWORD = 'a "long" pass\\word $HOME'
SECONDS = 120
YEAR = 365 * 24 * 60 * 60

USERNAME_QUESTION = "Paste its username: "
TOKEN_QUESTION = "Paste its password: "
NEW_PASSWORD = "  Password: "
AGAIN = "The same again: "
OLD_PASSWORD = "Its password: "
PUBLISH = "Publish it? Type yes: "

# Answers like the real one, and refuses everything that the script has no reason to call.
GH = '''#!{python}
import json, os, subprocess, sys
from pathlib import Path

state = Path(os.environ["TEST_GITHUB"])
arguments = sys.argv[1:]
with (state / "calls").open("a") as calls:
    calls.write(json.dumps(arguments) + "\\n")
environment = state / "environment.json"
rules = state / "rules.json"
path = "repos/Prottay-Ray/guardian-java-sdk/environments/maven-central"


def show(text):
    query = arguments[arguments.index("--jq") + 1]
    sys.exit(subprocess.run(["jq", "--raw-output", query], input=text, text=True).returncode)


if arguments[:2] == ["api", "user"]:
    show(json.dumps({{"login": (state / "login").read_text()}}))
elif arguments[:2] == ["api", path]:
    if not environment.exists():
        print('{{"message":"Not Found","status":"404"}}')
        sys.exit("gh: Not Found (HTTP 404)")
    show(environment.read_text())
elif arguments[:2] == ["api", path + "/deployment-branch-policies"]:
    show(rules.read_text())
elif arguments == ["api", "--method", "PUT", path, "--silent",
                   "-F", "deployment_branch_policy[protected_branches]=false",
                   "-F", "deployment_branch_policy[custom_branch_policies]=true"]:
    environment.write_text('{{"deployment_branch_policy":{{"protected_branches":false,"custom_branch_policies":true}}}}')
    rules.write_text('{{"branch_policies":[]}}')
elif arguments == ["api", "--method", "POST", path + "/deployment-branch-policies", "--silent",
                   "-f", "name=v*", "-f", "type=tag"]:
    rules.write_text('{{"branch_policies":[{{"name":"v*","type":"tag"}}]}}')
elif arguments[:2] == ["secret", "set"] and arguments[3:] == ["--env", "maven-central",
                                                              "--repo", "Prottay-Ray/guardian-java-sdk"]:
    (state / "secrets" / arguments[2]).write_text(sys.stdin.read())
else:
    sys.exit(f"The stand-in for gh does not know {{arguments}}")
'''


class Servers(BaseHTTPRequestHandler):
    """Maven Central and the key server."""

    tokens = {TOKEN, NEW_TOKEN}
    published: list[str] = []

    def do_GET(self):
        token = base64.b64decode(self.headers["Authorization"].removeprefix("Bearer ")).decode()
        right = self.path.startswith("/api/v1/publisher/published?namespace=io.github.prottay-ray&")
        self.answer(200 if right and tuple(token.split(":", 1)) in self.tokens else 401)

    def do_POST(self):
        body = self.rfile.read(int(self.headers["Content-Length"])).decode()
        self.published.append(parse_qs(body)["keytext"][0])
        self.answer(200)

    def answer(self, code):
        self.send_response(code)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def log_message(self, *_):
        pass


class Computer:
    """A home folder and the programs of somebody who sets up Maven Central."""

    def __init__(self, work: Path, port: int):
        self.work = work
        self.github = work / "github"
        self.gpg_home = work / "home" / ".gnupg-guardian"
        self.programs = work / "programs"
        for folder in (self.github / "secrets", work / "home", work / "tmp", self.programs):
            folder.mkdir(parents=True)
        (self.github / "login").write_text("Prottay-Ray")
        self.calls = self.github / "calls"
        self.program("gh", GH.format(python=sys.executable))
        # The real ones, but everything that a list of processes would show is kept.
        for name in ("gpg", "curl"):
            self.program(name, f'#!/bin/sh\nprintf "{name} %s\\n" "$*" >>"$TEST_GITHUB/calls"\n'
                               f'exec "{shutil.which(name)}" "$@"\n')
        self.variables = {
            **{name: value for name, value in os.environ.items() if not name.startswith(("GUARDIAN_", "CENTRAL_", "GH_"))},
            "HOME": str(work / "home"),
            "TMPDIR": str(work / "tmp"),
            "PATH": f"{self.programs}{os.pathsep}{os.environ['PATH']}",
            "TEST_GITHUB": str(self.github),
            "CENTRAL_URL": f"http://127.0.0.1:{port}",
            "KEY_SERVER": f"hkp://127.0.0.1:{port}",
        }
        self.variables.pop("GNUPGHOME", None)

    def program(self, name: str, text: str) -> None:
        (self.programs / name).write_text(text)
        (self.programs / name).chmod(0o755)

    def run(self, arguments: list[str], answers: list[tuple[str, str]], code: int = 0, **variables: str) -> str:
        """Starts the script, waits for each question and answers it. Returns what the screen showed."""
        self.calls.write_text("")
        screen = Terminal([str(SCRIPT), *arguments], {**self.variables, **variables})
        for question, answer in answers:
            screen.answer(question, answer, hidden=question != PUBLISH)
        shown = screen.finish(code)
        self.find_leaks(shown, [answer for question, answer in answers if question != PUBLISH])
        return shown

    def find_leaks(self, shown: str, secrets: list[str]) -> None:
        private = "PRIVATE KEY"
        for secret in [*secrets, private]:
            assert secret not in shown, f"The screen shows a secret:\n{shown}"
            assert secret not in self.calls.read_text(), "A list of processes would show a secret"
            for file in (self.work / "home").rglob("*"):
                # The certificate for revoking a key is no secret key, and gpg writes it by itself.
                assert not file.is_file() or secret.encode() not in file.read_bytes(), f"{file} contains a secret"
        assert not list((self.work / "tmp").iterdir()), "Temporary files were left"

    def secrets(self) -> dict[str, str]:
        return {file.name: file.read_text() for file in (self.github / "secrets").iterdir()}

    def gpg(self, *arguments: str, text: str | None = None) -> str:
        command = ["gpg", "--homedir", str(self.gpg_home), "--batch", "--quiet", *arguments]
        return subprocess.run(command, input=text, text=True, check=True, capture_output=True).stdout

    def keys(self) -> list[list[str]]:
        """The lines that gpg lists for the key: its data, its fingerprint and its names."""
        return [line.split(":") for line in self.gpg("--list-secret-keys", "--with-colons").splitlines()]

    def fingerprints(self) -> list[str]:
        return [line[9] for line in self.keys() if line[0] == "fpr"]

    def create_old_key(self) -> None:
        """A key that ended years ago."""
        self.gpg_home.mkdir(mode=0o700)
        self.gpg("--faked-system-time", "20200101T000000", "--pinentry-mode", "loopback", "--passphrase", PASSWORD,
                 "--quick-generate-key", NAME, "rsa3072", "sign", "1d")

    def stop_gpg(self) -> None:
        if self.gpg_home.exists():
            subprocess.run(["gpgconf", "--homedir", str(self.gpg_home), "--kill", "all"], check=False)


class Terminal:
    def __init__(self, command: list[str], variables: dict[str, str]):
        self.shown = ""
        self.seen = 0
        self.end = time.monotonic() + SECONDS
        self.process, self.terminal = pty.fork()
        if self.process == 0:
            os.execvpe(command[0], command, variables)

    def read(self) -> bool:
        """Whether there can be more."""
        if time.monotonic() > self.end:
            raise AssertionError(f"The script did not go on. The screen shows:\n{self.shown}")
        if not select.select([self.terminal], [], [], 0.1)[0]:
            return True
        try:
            text = os.read(self.terminal, 65536)
        except OSError:  # Linux says so when the script has ended.
            return False
        self.shown += text.decode(errors="replace")
        return bool(text)

    def answer(self, question: str, text: str, hidden: bool) -> None:
        while question not in self.shown[self.seen:]:
            assert self.read(), f'The script ended before it asked "{question}":\n{self.shown}'
        self.seen = self.shown.index(question, self.seen) + len(question)
        # Bash shows the question before it hides the answer.
        while hidden and termios.tcgetattr(self.terminal)[3] & termios.ECHO:
            assert time.monotonic() < self.end, f'The answer to "{question}" would be visible'
            time.sleep(0.01)
        os.write(self.terminal, f"{text}\n".encode())

    def finish(self, expected: int) -> str:
        while self.read():
            pass
        os.close(self.terminal)
        code = os.waitstatus_to_exitcode(os.waitpid(self.process, 0)[1])
        assert code == expected, f"Expected code {expected}, but got {code} and:\n{self.shown}"
        return self.shown.replace("\r\n", "\n")


def token(values: tuple[str, str]) -> list[tuple[str, str]]:
    return [(USERNAME_QUESTION, values[0]), (TOKEN_QUESTION, values[1])]


def changes(computer: Computer) -> list[str]:
    return [line for line in computer.calls.read_text().splitlines() if '"PUT"' in line or '"POST"' in line]


def check_private_key(computer: Computer) -> None:
    """What GitHub got must be able to sign, with the password that it got."""
    secrets = computer.secrets()
    assert secrets["GUARDIAN_SIGNING_PASSWORD"] == PASSWORD
    variables = {**computer.variables, **secrets, "CENTRAL_USERNAME": "-", "CENTRAL_PASSWORD": "-"}
    subprocess.run([SCRIPT.with_name("check-secrets.sh")], env=variables, check=True, capture_output=True)


def test_new_key(computer: Computer) -> None:
    shown = computer.run([ADDRESS], [
        *token(("wrong", "wrong-password-of-a-token")),
        *token(TOKEN),
        (NEW_PASSWORD, "too-short"), (AGAIN, "too-short"),
        (NEW_PASSWORD, PASSWORD), (AGAIN, "another password"),
        (NEW_PASSWORD, PASSWORD), (AGAIN, PASSWORD),
        (PUBLISH, "yes"),
    ])
    assert "Maven Central refused it (answer 401)" in shown
    assert "at least 16 characters" in shown
    assert "They are different" in shown
    assert len(changes(computer)) == 2, "The environment and its rule are missing"
    secrets = computer.secrets()
    assert (secrets["CENTRAL_USERNAME"], secrets["CENTRAL_PASSWORD"]) == TOKEN
    check_private_key(computer)
    lines = computer.keys()
    assert [line[0] for line in lines if line[0] in ("sec", "ssb", "uid")] == ["sec", "uid"], "One key, without subkeys"
    main = lines[0]
    assert main[2:4] == ["4096", "1"], "No RSA key with 4096 bits"
    assert abs(int(main[6]) - int(main[5]) - 3 * YEAR) < 7 * 24 * 60 * 60, "The key is not good for three years"
    assert [line[9] for line in lines if line[0] == "uid"] == [NAME]
    assert len(Servers.published) == 1 and "PUBLIC KEY" in Servers.published[0]


def test_second_start(computer: Computer) -> None:
    before = computer.fingerprints()
    published = len(Servers.published)
    shown = computer.run([ADDRESS], [
        *token(TOKEN), (OLD_PASSWORD, "not the password of it"), (OLD_PASSWORD, PASSWORD), (PUBLISH, "no")])
    assert "This is not the password of the key" in shown
    assert "three more years" not in shown
    assert "Not published" in shown
    assert computer.fingerprints() == before, "There is another key"
    assert not changes(computer), "It changed the environment again"
    assert len(Servers.published) == published, "It published the key without a yes"
    check_private_key(computer)


def test_new_token(computer: Computer) -> None:
    before = computer.secrets()
    computer.run(["--token"], token(NEW_TOKEN))
    username, password = NEW_TOKEN
    assert computer.secrets() == {**before, "CENTRAL_USERNAME": username, "CENTRAL_PASSWORD": password}
    assert not re.search("^gpg ", computer.calls.read_text(), re.MULTILINE), "A new token needs no key"


def test_key_server_fails(computer: Computer) -> None:
    shown = computer.run(["--key", ADDRESS], [(OLD_PASSWORD, PASSWORD), (PUBLISH, "yes")], code=1,
                         KEY_SERVER="hkp://127.0.0.1:1")
    assert "The key server did not take the key" in shown


def test_revoked_key(computer: Computer) -> None:
    old = computer.fingerprints()
    certificate = (computer.gpg_home / "openpgp-revocs.d" / f"{old[0]}.rev").read_text()
    computer.gpg("--import", text=certificate.replace(":-----BEGIN", "-----BEGIN"))
    shown = computer.run(["--key", ADDRESS], [(NEW_PASSWORD, PASSWORD), (AGAIN, PASSWORD), (PUBLISH, "yes")])
    assert "so this creates one" in shown
    assert len(computer.fingerprints()) == 2
    check_private_key(computer)


def test_old_key(computer: Computer) -> None:
    computer.create_old_key()
    before = computer.fingerprints()
    published = len(Servers.published)
    shown = computer.run(["--key", ADDRESS], [(OLD_PASSWORD, PASSWORD), (PUBLISH, "yes")])
    assert "three more years" in shown
    assert computer.fingerprints() == before, "There is another key"
    assert int(computer.keys()[0][6]) > time.time() + 2.9 * YEAR
    assert set(computer.secrets()) == {"GUARDIAN_SIGNING_KEY", "GUARDIAN_SIGNING_PASSWORD"}
    assert len(Servers.published) == published + 1
    check_private_key(computer)


def test_refusals(computer: Computer) -> None:
    for arguments in ([], ["no-address"], ["--key"], ["--key", "Name <a@example.com>"], [ADDRESS, "more"]):
        assert "Usage:" in computer.run(arguments, [], code=1)
    (computer.github / "environment.json").write_text('{"deployment_branch_policy":{"custom_branch_policies":true}}')
    (computer.github / "rules.json").write_text(
        json.dumps({"branch_policies": [{"name": "v*", "type": "tag"}, {"name": "main", "type": "branch"}]}))
    assert "its rules are: tag v*, branch main." in computer.run(["--token"], [], code=1)
    (computer.github / "login").write_text("somebody")
    assert "Sign in to GitHub as Prottay-Ray" in computer.run(["--token"], [], code=1)
    without_terminal = subprocess.run([SCRIPT, "--token"], env=computer.variables, stdin=subprocess.DEVNULL,
                                      capture_output=True, text=True, check=False)
    assert without_terminal.returncode == 1 and "Start this in a terminal" in without_terminal.stderr
    assert not computer.secrets()


@contextmanager
def new_computer(port: int):
    # Short, because gpg cannot work in a folder with a long name.
    work = Path(tempfile.mkdtemp(prefix="guardian-set-up.", dir="/tmp"))
    computer = Computer(work, port)
    try:
        yield computer
    finally:
        computer.stop_gpg()
        shutil.rmtree(work, ignore_errors=True)


def main() -> None:
    servers = HTTPServer(("127.0.0.1", 0), Servers)
    threading.Thread(target=servers.serve_forever, daemon=True).start()
    # Those in one row share a computer, and need what the one before them left.
    for tests in (
        [test_new_key, test_second_start, test_new_token, test_key_server_fails, test_revoked_key],
        [test_old_key],
        [test_refusals],
    ):
        with new_computer(servers.server_port) as computer:
            for test in tests:
                test(computer)
                print(f"As expected: {test.__name__}", flush=True)
    print("The set-up of Maven Central works")


if __name__ == "__main__":
    main()
