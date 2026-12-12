"""Find secrets without printing them.

  python scan_secrets.py            staged changes (for a pre-commit hook)
  python scan_secrets.py <ref>...   every commit reachable from the refs
  python scan_secrets.py --all      every commit reachable from any ref
Exit code 1 means something was found.
"""
import re
import subprocess
import sys

PATTERNS = {
    "Google API key": rb"AIza[0-9A-Za-z_\-]{30,}",
    "MongoDB login": rb"mongodb(?:\+srv)?://(?!\$)[^\s\"'`<>/:]+:(?!\$)[^\s\"'`<>@]+@",
    "private key": rb"-----BEGIN (?:[A-Z]+ )*PRIVATE KEY-----",
    "GitHub token": rb"\b(?:gh[pousr]_[0-9A-Za-z]{30,}|github_pat_\w{30,})",
    "AWS key": rb"\bAKIA[0-9A-Z]{16}\b",
    "API key (sk-)": rb"\bsk-(?:ant-|proj-)?[A-Za-z0-9_\-]{24,}",
    "secret assignment": rb"(?m)^\s*(?:export\s+)?(?:JWT_SECRET|ML_INTERNAL_TOKEN|GEMINI_API_KEY|GOOGLE_API_KEY)\s*=\s*[\"']?(?!your|replace|change|example)[A-Za-z0-9+/_\-]{24,}",
}
BLOCKED = re.compile(r"(^|/)(\.env(\.(?!example$)[^/]*)?|credentials[^/]*\.json|service-account[^/]*\.json)$"
                     r"|\.(pem|p12|pfx|jks|edf|bundle|gpg)$|(^|/)uploads/|^SleepSense-Audit/")


def git(*args):
    return subprocess.run(["git", *args], capture_output=True, check=True).stdout


def check(path, data, where, found):
    if BLOCKED.search(path):
        found.add((where, path, "blocked file"))
    for name, pattern in PATTERNS.items():
        for match in re.finditer(pattern, data):
            line = data.count(b"\n", 0, match.start()) + 1
            found.add((where, f"{path}:{line}", name))


def main(args):
    found = set()
    if args:
        seen = set()
        for commit in git("rev-list", *args).decode().split():
            for entry in filter(None, git("ls-tree", "-r", "-z", commit).split(b"\0")):
                meta, path = entry.split(b"\t", 1)
                _, kind, oid = meta.split()
                if kind == b"blob" and (oid, path) not in seen:
                    seen.add((oid, path))
                    check(path.decode(), git("cat-file", "blob", oid.decode()), commit[:7], found)
    else:
        names = git("diff", "--cached", "--name-only", "--diff-filter=ACMR", "-z")
        for path in filter(None, names.decode().split("\0")):
            check(path, git("show", ":" + path), "staged", found)
    for where, path, name in sorted(found):
        print(f"{where}  {path}  {name}")
    print("Blocked: remove the items above." if found else "No secrets found.")
    return bool(found)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
