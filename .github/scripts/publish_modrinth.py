"""Validate CI jars and submit the release with Modrinth's Minotaur plugin."""
import argparse
import hashlib
import json
import os
import re
import subprocess
from pathlib import Path
from urllib.parse import quote
from urllib.request import Request, urlopen

from release_matrix import release_plan


def modrinth(path, token):
    request = Request(f"https://api.modrinth.com/v2/{path}", headers={
        "Authorization": token, "User-Agent": "thaddeuskkr/Moonbase (GitHub release workflow)",
    })
    with urlopen(request, timeout=30) as response:
        return json.load(response)


def verify_existing(publications, existing):
    existing_by_number = {}
    for version in existing:
        existing_by_number.setdefault(version["version_number"], []).append(version)
    pending = []
    for publication in publications:
        number = publication["number"]
        matches = existing_by_number.get(number, [])
        if not matches:
            pending.append(publication)
            continue
        jar = Path(publication["path"])
        sha512 = hashlib.sha512(jar.read_bytes()).hexdigest()
        if len(matches) != 1 or not any(
            set(version["loaders"]) == set(publication["loaders"])
            and set(version["game_versions"]) == set(publication["gameVersions"])
            and version["version_type"] == publication["type"]
            and any(file["primary"] and file["filename"] == jar.name and file["hashes"]["sha512"] == sha512
                    for file in version["files"])
            for version in matches
        ):
            raise SystemExit(f"Modrinth already has a different publication for {number}. Bump projectVersion.")
        print(f"Already published with matching metadata and jar: {number}", flush=True)
    return pending


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("artifact_dir", type=Path)
    parser.add_argument("changelog", type=Path)
    parser.add_argument("--publish", action="store_true")
    args = parser.parse_args()

    properties = Path("gradle.properties").read_text().splitlines()
    versions = [line.removeprefix("projectVersion=").strip() for line in properties if line.startswith("projectVersion=")]
    if len(versions) != 1 or not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+(?:-[a-zA-Z0-9]+(?:[.-][a-zA-Z0-9]+)*)?", versions[0]):
        raise SystemExit("Set a single release version in gradle.properties under projectVersion.")
    version = versions[0]
    release_type = "alpha" if "-alpha" in version else "beta" if "-" in version else "release"

    targets = json.loads(Path("gradle/modrinth/targets.json").read_text())
    plan = release_plan(json.loads(Path("gradle/platform-targets.json").read_text()))
    if targets.keys() != {entry["name"] for entry in plan["include"]}:
        raise SystemExit("Modrinth publication targets must match the CI build matrix.")
    expected = {f"{target['jar']}-{version}.jar" for target in targets.values()}
    actual = {path.name for path in args.artifact_dir.glob("*.jar") if path.is_file()}
    if len(expected) != len(targets) or actual != expected:
        raise SystemExit(f"Unexpected release jars. Missing: {sorted(expected - actual)}. Extra: {sorted(actual - expected)}.")
    if not args.changelog.read_text().strip():
        raise SystemExit("The release changelog is empty.")

    project = "moonbase"
    if args.publish:
        token = os.environ.get("MODRINTH_TOKEN", "").strip()
        project = os.environ.get("MODRINTH_PROJECT_ID", "").strip()
        if not token.startswith("mrp_") or not project:
            raise SystemExit("Configure a Modrinth PAT and project ID in the GitHub modrinth environment.")
        project = modrinth(f"project/{quote(project, safe='')}", token)["id"]

    publications = [dict(target, project=project, type=release_type, preview=not args.publish,
                         name=f"Moonbase {version} · {target['label']}",
                         number=f"{version}-{target['jar'].removeprefix('Moonbase-').lower()}",
                         path=str((args.artifact_dir / f"{target['jar']}-{version}.jar").resolve()),
                         changelog=str(args.changelog.resolve())) for target in targets.values()]
    if args.publish:
        existing = modrinth(f"project/{quote(project, safe='')}/version?include_changelog=false", token)
        publications = verify_existing(publications, existing)

    environment = dict(os.environ)
    if not args.publish:
        environment.pop("MODRINTH_TOKEN", None)
    for publication in publications:
        environment["MOONBASE_MODRINTH_METADATA"] = json.dumps(publication)
        subprocess.run(["./gradlew", "-p", "gradle/modrinth", "modrinth", "--no-configuration-cache"],
                       env=environment, check=True)


if __name__ == "__main__":
    main()
