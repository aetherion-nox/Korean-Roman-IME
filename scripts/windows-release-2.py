"""One-time, gated Windows 2.0.0 release. Run from the verified artifact directory."""
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import time

REPO = os.environ["GITHUB_REPOSITORY"]
SHA = os.environ["GITHUB_SHA"]
TAG = "windows-v2.0.0"
TITLE = "Windows v2.0.0"
WHEN = datetime(2026, 12, 16, 3, 35, tzinfo=timezone.utc).timestamp()
INSTALLER = "Korean-Roman-IME-Windows-v2.0.0-x64-Setup.exe"
FILES = [INSTALLER, INSTALLER + ".sha256", "Korean-Roman-IME-Windows-v2.0.0-native-source.zip",
         "libIME2-LICENSE.txt", "SHA256SUMS.txt"]
OLD = {
    476167008: "windows-v1.2.1",
    479512735: "windows-v1.2.2-beta.1",
    480049743: "windows-v1.2.2-beta.2",
    482685890: "windows-v1.2.2-beta.3",
}


def require(ok, reason):
    if not ok:
        raise RuntimeError(reason)


def api(path, **changes):
    args = ["gh", "api", f"repos/{REPO}/{path}"]
    if changes:
        args += ["--method", "PATCH", "--input", "-"]
    return json.loads(subprocess.check_output(args, input=json.dumps(changes) if changes else None, text=True))


def checksum(filename):
    with open(filename, "rb") as stream:
        return "sha256:" + hashlib.file_digest(stream, "sha256").hexdigest()


def verify_assets(release):
    uploaded = {a["name"]: a["digest"] for a in release["assets"] if a["state"] == "uploaded"}
    require(uploaded == {f: checksum(f) for f in FILES}, "Release files do not match the verified build")
    require(release["target_commitish"] == SHA and release["name"] == TITLE, "Unexpected release target")


def current():
    matches = [r for r in api("releases?per_page=100") if r["tag_name"] == TAG or r["name"] == TITLE]
    require(len(matches) <= 1, "Ambiguous release")
    return matches[0] if matches else None


def stage():
    release = current()
    if not release:
        subprocess.run(["gh", "release", "create", TAG, "--repo", REPO, "--target", SHA,
                        "--draft", "--title", TITLE, "--notes-file", "../docs/windows-v2.0.0.md",
                        *FILES], check=True)
        release = current()
    verify_assets(release)
    print("Verified release", release["id"], "draft", release["draft"])


def check_live(release):
    verify_assets(release)
    require(release["tag_name"] == TAG and not release["draft"] and not release["prerelease"],
            "Expected a public stable release")
    require(api(f"git/ref/tags/{TAG}")["object"]["sha"] == SHA, "Unexpected tag target")


def publish():
    release = current()
    verify_assets(release)
    if release["draft"]:
        print("Waiting until 2026-12-16 11:35:00 Asia/Shanghai")
        time.sleep(max(0, WHEN - time.time() - 15))
        require(api("git/ref/heads/release/windows-v2.0.0")["object"]["sha"] == SHA, "Superseded build")
        release = api(f"releases/{release['id']}")
        verify_assets(release)
        require(release["draft"], "Draft changed")
        while time.time() < WHEN:
            time.sleep(max(0, WHEN - time.time()))
        release = api(f"releases/{release['id']}", draft=False, prerelease=False,
                      make_latest="false", tag_name=TAG, target_commitish=SHA)
    print("Published", release["html_url"], release["published_at"])
    check_live(release)
    url = next(a["browser_download_url"] for a in release["assets"] if a["name"] == INSTALLER)
    subprocess.run(["curl", "-fsSL", "--retry", "8", "--retry-all-errors", "--retry-delay", "8",
                    "--max-time", "180", "-o", "public-installer.exe", url], check=True)
    require(checksum("public-installer.exe") == checksum(INSTALLER), "Public installer checksum mismatch")
    print("Verified public installer", checksum(INSTALLER))


def archive():
    check_live(current())
    for release_id, tag in OLD.items():
        path = f"releases/{release_id}"
        old = api(path)
        if old["draft"]:
            continue
        require(old["tag_name"] == tag, "Unexpected old tag")
        ref = f"git/ref/tags/{tag}"
        target = api(ref)["object"]["sha"]
        assets = {a["id"]: a["digest"] for a in old["assets"]}
        api(path, draft=True)
        saved = api(path)
        require(saved["draft"] and {a["id"]: a["digest"] for a in saved["assets"]} == assets,
                "Draft or assets not verified")
        require(api(ref)["object"]["sha"] == target, "Old tag changed")
        print("Archived", tag, "with", len(assets), "assets")


if __name__ == "__main__":
    require(REPO == "aetherion-nox/Korean-Roman-IME", "Wrong repository")
    require(time.time() < WHEN + 86400, "Expired release job")
    {"stage": stage, "publish": publish, "archive": archive}[sys.argv[1]]()
