"""Build the GitHub Actions matrix from the Gradle platform manifest."""
import json
import os
import re
from pathlib import Path


def release_plan(platform_targets):
    targets = [target for group in platform_targets.values() for target in group]
    project_names = ["core", "velocity", *targets]
    if any(not re.fullmatch(r"[a-z][a-z0-9.-]*", name) for name in project_names):
        raise ValueError("Invalid project name in the platform target manifest")
    if len(project_names) != len(set(project_names)):
        raise ValueError("Duplicate project in the platform target manifest")

    return {
        "include": [
            {"name": "velocity", "projects": ":core :velocity"},
            *({"name": target, "projects": f":{target}"} for target in targets),
        ]
    }


if __name__ == "__main__":
    manifest = Path("gradle/platform-targets.json").read_text(encoding="utf-8")
    matrix = release_plan(json.loads(manifest))
    with Path(os.environ["GITHUB_OUTPUT"]).open("a", encoding="utf-8") as output:
        print(f"matrix={json.dumps(matrix, separators=(',', ':'))}", file=output)
