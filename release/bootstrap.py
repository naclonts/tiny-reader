"""Owner-only Debian setup. Run with python3 -I on the owner's machine."""
import base64
import fcntl
import getpass
import hashlib
import json
import os
from pathlib import Path
import resource
import subprocess
import sys
import tempfile
import warnings

REPO = "naclonts/tiny-reader"
ENV = "android-signing"
API = f"repos/{REPO}/environments/{ENV}"
ORIGINAL = "7c271769beee54274eac3193c15a1f535e5891d3328ed37bdcc96d7eb03b75a7"
STORE, PASSWORD = "TINY_READER_KEYSTORE", "TINY_READER_PASSWORD"


def require(ok, reason):
    if not ok:
        raise SystemExit(reason)


def run(*args, data=b""):
    return subprocess.run(args, input=data, capture_output=True, check=True).stdout


def api(endpoint):
    return json.loads(run("gh", "api", "--hostname", "github.com", endpoint))


def names(endpoint):
    result = api(endpoint + "?per_page=100")
    require(result["total_count"] == len(result["secrets"]), "Too many secrets to verify.")
    return {s["name"]: s["updated_at"] for s in result["secrets"]
            if s["name"] in (STORE, PASSWORD)}


def access():
    require(api("user")["login"] == "naclonts" and api("repos/" + REPO)["permissions"]["admin"],
            "Use the naclonts GitHub administrator account.")
    env = api(API)
    reviewers = [r["reviewer"]["login"] for rule in env["protection_rules"]
                 if rule["type"] == "required_reviewers" for r in rule["reviewers"]]
    policies = api(API + "/deployment-branch-policies")
    require(reviewers == ["naclonts"] and env["can_admins_bypass"] is False
            and env["deployment_branch_policy"]["custom_branch_policies"]
            and policies["total_count"] == 2
            and {(p["type"], p["name"]) for p in policies["branch_policies"]}
            == {("branch", "main"), ("tag", "v*")}, "Check android-signing protections.")
    require(not names("repos/" + REPO + "/actions/secrets"), "Remove repository signing secrets first.")
    require(api(API + "/secrets/public-key")["key"], "Cannot read environment public key.")
    return names(API + "/secrets")


def private_directory(path):
    path = path.expanduser().resolve(strict=True)
    require(path.is_dir() and path.stat().st_uid == os.getuid()
            and not path.stat().st_mode & 0o077, "Use an owner-only directory (chmod 700).")
    for parent in (path, *path.parents):
        require(not (parent / ".git").exists(), "Choose storage outside Git repositories.")
    return path


def tool(path, password, *args):
    return run("keytool", *args, "-alias", "tinyreader", "-storetype", "PKCS12",
               "-keystore", str(path), "-storepass:file", "/dev/stdin", data=password + b"\n")


def fingerprint(path, password):
    cert = tool(path, password, "-exportcert")
    tool(path, password, "-certreq")  # Prove the private key works, discard CSR.
    return hashlib.sha256(cert).hexdigest()


def create(path, data):
    with os.fdopen(os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600), "wb") as stream:
        stream.write(data)
        stream.flush()
        os.fsync(stream.fileno())


def provision(root, backup, password, source=None):
    key = root / "tiny-reader.p12"
    marker = root / "certificate.sha256"
    second = backup / key.name
    require(root.stat().st_dev != backup.stat().st_dev, "Mount separate encrypted backup media.")
    existing = access()
    if not key.exists():
        require(not existing and not marker.exists() and not any(root.glob("*.receipt")), "Restore the existing identity before continuing.")
        if source:
            require(fingerprint(source, password) == ORIGINAL, "Unexpected recovery certificate.")
            require(not second.exists() or second.read_bytes() == source.read_bytes(),
                    "Backup contains a different key.")
            create(key, source.read_bytes())
        else:
            require(not os.path.lexists(second), "Existing backup found. Stop and recover it.")
            require(len(password) >= 20 and all(33 <= c <= 126 for c in password),
                    "Choose 20+ printable ASCII characters without spaces.")
            # Never let keytool open a pre-existing keystore for modification.
            with tempfile.TemporaryDirectory(dir=root) as tmp:
                fresh = Path(tmp) / key.name
                tool(fresh, password, "-genkeypair", "-keyalg", "RSA", "-keysize", "4096",
                     "-validity", "18263", "-dname", "CN=Tiny Reader Android Release")
                create(key, fresh.read_bytes())
        create(marker, fingerprint(key, password).encode())
    require(not key.is_symlink() and key.is_file() and key.stat().st_uid == os.getuid()
            and not key.stat().st_mode & 0o077 and not marker.is_symlink() and marker.is_file(),
            "Unrecognized local key. Keep it intact and inspect privately.")
    pin = fingerprint(key, password)
    require(marker.read_text() == pin and (not source or pin == ORIGINAL),
            "Local identity changed. Stop and inspect the backups.")
    if not second.exists():
        create(second, key.read_bytes())
    require(not second.is_symlink() and second.read_bytes() == key.read_bytes()
            and fingerprint(second, password) == pin, "Backup verification failed.")
    if source:
        require(fingerprint(source, password) == pin, "Recovery file does not match.")
    for name in (STORE, PASSWORD):
        receipt = root / (name + ".receipt")
        if name in existing:
            require(receipt.is_file() and receipt.read_text() == pin + " " + existing[name],
                    "Unrecognized GitHub secret. Stop and inspect before retrying.")
        else:
            require(not receipt.exists(), "Previously uploaded secret missing. Check owner recovery steps.")
    print("Public certificate SHA-256:", pin)
    require(input("Backup verified. Password saved separately? Type UPLOAD to continue: ") == "UPLOAD",
            "Stopped before upload. Re-run with the same directories.")
    require(access() == existing, "Remote configuration changed during setup.")
    for name, value in [(STORE, base64.b64encode(key.read_bytes())), (PASSWORD, password)]:
        receipt = root / (name + ".receipt")
        if name in existing:
            continue
        run("gh", "secret", "set", name, "--repo", REPO, "--env", ENV, data=value)
        existing[name] = names(API + "/secrets")[name]
        create(receipt, (pin + " " + existing[name]).encode())
    require(names(API + "/secrets") == existing, "Could not verify both secret names.")
    print("Both secret names verified. Share only the public fingerprint for review. Do not tag yet.")


def main():
    require(os.getuid() != 0 and sys.stdin.isatty(), "Run as yourself in a private terminal.")
    os.umask(0o077)
    resource.setrlimit(resource.RLIMIT_CORE, (0, 0))
    warnings.simplefilter("error", getpass.GetPassWarning)
    os.environ["GH_HOST"] = "github.com"
    os.environ.pop("GH_DEBUG", None)
    run("keytool", "-help")
    if subprocess.run(["gh", "auth", "status", "--hostname", "github.com"], capture_output=True).returncode:
        subprocess.run(["gh", "auth", "login", "--hostname", "github.com", "--web",
                        "--git-protocol", "https"], check=True)
    access()
    root = Path.home() / ".tiny-reader-signing"
    require(not root.is_symlink(), "Refusing a linked signing directory.")
    root.mkdir(exist_ok=True)
    root = private_directory(root)
    lock = os.open(root, os.O_RDONLY)
    fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    location = input("Owner-only folder on a separate encrypted backup drive: ").strip()
    require(location, "Backup directory required.")
    backup = private_directory(Path(location))
    source = None
    if not (root / "tiny-reader.p12").exists():
        choice = input("Enter original v0.20 .p12 path, or type RESET for a one-time incompatible key: ")
        require(choice, "No choice made.")
        if choice != "RESET":
            source = Path(choice).expanduser().resolve(strict=True)
    password = getpass.getpass("Keystore password from your password manager: ").encode()
    require(password and password == getpass.getpass("Repeat password: ").encode(),
            "Passwords must match and cannot be empty.")
    provision(root, backup, password, source)


if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError as error:
        sys.exit(f"{error.cmd[0]} failed. Check authentication, permissions or password. Keep existing files.")
    except (OSError, KeyError, ValueError, TypeError, EOFError, KeyboardInterrupt, getpass.GetPassWarning):
        sys.exit("Setup incomplete. Check prerequisites and keep all existing files for recovery.")
