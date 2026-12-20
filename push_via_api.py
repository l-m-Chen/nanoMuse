#!/usr/bin/env python3
"""Push local HEAD content to the fork's main via the GitHub Git Data API.

Usage: push_via_api.py <base-remote-sha> <file1> <file2> ...
Diffs nothing — just uploads the listed files on top of the remote base.
"""
import base64, json, subprocess, sys

REPO = "l-m-Chen/nanoMuse"
BRANCH = "main"

def gh(*args, input_file=None):
    cmd = ["gh", "api", *args]
    if input_file:
        cmd += ["--input", input_file]
    r = subprocess.run(cmd, capture_output=True, text=True)
    if r.returncode != 0:
        sys.stderr.write("gh failed: %s\n%s\n" % (" ".join(args)[:120], r.stderr[:600]))
        sys.exit(1)
    return json.loads(r.stdout) if r.stdout.strip() else {}

def main():
    base_sha = sys.argv[1]
    files = sys.argv[2:]
    print("remote base", base_sha[:8], "files", len(files))

    base_commit = gh(f"repos/{REPO}/git/commits/{base_sha}")
    base_tree = base_commit["tree"]["sha"]

    entries = []
    for path in files:
        data = open("/var/minis/workspace/nanoMuse/" + path, "rb").read()
        with open("/tmp/blob_payload.json", "w") as f:
            json.dump({"content": base64.b64encode(data).decode(), "encoding": "base64"}, f)
        blob = gh(f"repos/{REPO}/git/blobs", input_file="/tmp/blob_payload.json")
        entries.append({"path": path, "mode": "100644", "type": "blob", "sha": blob["sha"]})
        print("blob", path.split("/")[-1], blob["sha"][:8])

    with open("/tmp/tree_payload.json", "w") as f:
        json.dump({"base_tree": base_tree, "tree": entries}, f)
    new_tree = gh(f"repos/{REPO}/git/trees", input_file="/tmp/tree_payload.json")
    print("tree", new_tree["sha"][:8])

    msg = subprocess.run(
        ["git", "-C", "/var/minis/workspace/nanoMuse", "log", "-1", "--format=%B"],
        capture_output=True, text=True,
    ).stdout
    with open("/tmp/commit_payload.json", "w") as f:
        json.dump({"message": msg, "tree": new_tree["sha"], "parents": [base_sha]}, f)
    commit = gh(f"repos/{REPO}/git/commits", input_file="/tmp/commit_payload.json")
    print("commit", commit["sha"][:8])

    with open("/tmp/ref_payload.json", "w") as f:
        json.dump({"sha": commit["sha"], "force": False}, f)
    gh(f"repos/{REPO}/git/refs/heads/{BRANCH}", "-X", "PATCH", input_file="/tmp/ref_payload.json")
    print("done", commit["sha"][:8])

if __name__ == "__main__":
    main()