"""Uploads a release jar to a CurseForge Bukkit plugin project (dev.bukkit.org).

Environment:
  CURSEFORGE_TOKEN       API token from https://authors.curseforge.com/#/settings/api-tokens
  CURSEFORGE_PROJECT_ID  numeric project id (shown on the project's overview page)
  JAR                    path to the jar to upload
  VERSION                plugin version, e.g. 1.2.0 or 1.2.0-beta.1
  MC_VERSIONS            comma separated Minecraft versions, e.g. 1.20.6,1.21,26.1
  CHANGELOG_FILE         optional markdown changelog
"""
import json
import os
import sys
import urllib.error
import urllib.request
import uuid

API = "https://dev.bukkit.org/api"


def request(method, path, token, body=None, content_type=None):
    req = urllib.request.Request(API + path, data=body, method=method)
    req.add_header("X-Api-Token", token)
    req.add_header("User-Agent", "ChunkDust-release-workflow")
    if content_type:
        req.add_header("Content-Type", content_type)
    try:
        with urllib.request.urlopen(req, timeout=120) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        sys.exit(f"CurseForge {method} {path} failed: {e.code} {e.read().decode('utf-8', 'replace')}")


def release_type(version):
    suffix = version.partition("-")[2].lower()
    if not suffix:
        return "release"
    return "alpha" if "alpha" in suffix else "beta"


def main():
    token = os.environ["CURSEFORGE_TOKEN"]
    project = os.environ["CURSEFORGE_PROJECT_ID"]
    jar = os.environ["JAR"]
    version = os.environ["VERSION"]
    wanted = [v.strip() for v in os.environ["MC_VERSIONS"].split(",") if v.strip()]

    changelog = f"ChunkDust {version}"
    path = os.environ.get("CHANGELOG_FILE")
    if path and os.path.isfile(path):
        with open(path, encoding="utf-8") as f:
            changelog = f.read().strip() or changelog

    # Bukkit lists Minecraft versions by name; map ours to its ids and skip any it doesn't know yet.
    known = {}
    for v in request("GET", "/game/versions", token):
        known.setdefault(v["name"], v["id"])
    ids = [known[v] for v in wanted if v in known]
    missing = [v for v in wanted if v not in known]
    if missing:
        print(f"CurseForge doesn't list these versions, skipping them: {', '.join(missing)}")
    if not ids:
        sys.exit("None of the Minecraft versions are known to CurseForge, not uploading")

    metadata = {
        "changelog": changelog,
        "changelogType": "markdown",
        "displayName": f"ChunkDust {version}",
        "gameVersions": ids,
        "releaseType": release_type(version),
    }

    boundary = uuid.uuid4().hex
    with open(jar, "rb") as f:
        jar_bytes = f.read()
    parts = [
        f"--{boundary}\r\nContent-Disposition: form-data; name=\"metadata\"\r\n"
        f"Content-Type: application/json\r\n\r\n{json.dumps(metadata)}\r\n".encode("utf-8"),
        f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"{os.path.basename(jar)}\"\r\n"
        f"Content-Type: application/java-archive\r\n\r\n".encode("utf-8"),
        jar_bytes,
        f"\r\n--{boundary}--\r\n".encode("utf-8"),
    ]
    result = request("POST", f"/projects/{project}/upload-file", token, b"".join(parts),
                     f"multipart/form-data; boundary={boundary}")
    print(f"Uploaded to CurseForge, file id {result.get('id')}")


if __name__ == "__main__":
    main()
