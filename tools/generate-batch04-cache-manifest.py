#!/usr/bin/env python3
"""Freeze the cached Android/API and test dependency closure for Batch 04."""

from collections import defaultdict, deque
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET

CACHE = Path("/workspace/.ywidget-tools/gradle-home/caches/modules-2/files-2.1")
OUTPUT = Path("tools/batch04-cached-artifacts.txt")
DIFFERENCES = Path("tools/batch05-artifact-version-differences.txt")
ROOTS = [
    ("androidx.activity", "activity-compose", "1.9.3"),
    ("androidx.compose.material3", "material3", "1.3.1"),
    ("androidx.compose.ui", "ui", "1.7.5"),
    ("androidx.compose.ui", "ui-tooling-preview", "1.7.5"),
    ("androidx.core", "core-ktx", "1.15.0"),
    ("androidx.datastore", "datastore-preferences", "1.1.1"),
    ("androidx.glance", "glance-appwidget", "1.1.1"),
    ("androidx.lifecycle", "lifecycle-runtime-compose", "2.8.7"),
    ("androidx.work", "work-runtime-ktx", "2.10.0"),
    ("com.google.android.gms", "play-services-location", "21.3.0"),
    ("org.jetbrains.kotlinx", "kotlinx-coroutines-play-services", "1.9.0"),
    ("org.jetbrains.kotlinx", "kotlinx-serialization-json", "1.7.3"),
    ("androidx.compose.ui", "ui-tooling", "1.7.5"),
    ("junit", "junit", "4.13.2"),
    ("net.sf.kxml", "kxml2", "2.3.0"),
]
NS = {"m": "http://maven.apache.org/POM/4.0.0"}


def version_key(value):
    return tuple((0, int(part)) if part.isdigit() else (1, part.lower())
                 for part in re.findall(r"\d+|[A-Za-z]+", value))


def add_dependency(versions, queue, group, artifact, version):
    if not group or not artifact or not version or "${" in version:
        return
    if version.startswith("[") or version.startswith("("):
        match = re.search(r"\d+(?:[.]\d+)*(?:[-.][A-Za-z0-9]+)*", version)
        if not match:
            return
        version = match.group(0)
    coordinate = (group, artifact)
    versions[coordinate].add(version)
    queue.append(coordinate)


def cached_metadata(group, artifact, version, suffix):
    directory = CACHE / group / artifact / version
    return next(iter(sorted(directory.rglob(f"*.{suffix}"))), None)


def cached_version_with_metadata(group, artifact, version):
    if cached_metadata(group, artifact, version, "module") or cached_metadata(group, artifact, version, "pom"):
        return version
    directory = CACHE / group / artifact
    versions = [path.name for path in directory.iterdir() if path.is_dir()] if directory.is_dir() else []
    candidates = [value for value in versions
                  if cached_metadata(group, artifact, value, "module") or cached_metadata(group, artifact, value, "pom")]
    return max(candidates, key=version_key) if candidates else version


def module_dependencies(group, artifact, version, versions, queue):
    version = cached_version_with_metadata(group, artifact, version)
    metadata = cached_metadata(group, artifact, version, "module")
    if metadata:
        model = json.loads(metadata.read_text())
        variants = []
        for variant in model.get("variants", []):
            attrs = variant.get("attributes", {})
            usage = attrs.get("org.gradle.usage", "")
            name = variant.get("name", "")
            if usage not in ("java-api", "java-runtime"):
                continue
            if any(token in name.lower() for token in ("source", "javadoc", "documentation")):
                continue
            platform = attrs.get("org.jetbrains.kotlin.platform.type")
            if platform not in (None, "androidJvm"):
                continue
            variants.append(variant)
        for variant in variants:
            target = variant.get("available-at")
            if target:
                add_dependency(versions, queue, target.get("group"), target.get("module"), target.get("version"))
                continue
            for dependency in variant.get("dependencies", []):
                version_info = dependency.get("version", {})
                requested = version_info.get("requires") or version_info.get("strictly") or version_info.get("prefers")
                add_dependency(versions, queue, dependency.get("group"), dependency.get("module"), requested)
        if variants:
            return

    pom = cached_metadata(group, artifact, version, "pom")
    if not pom:
        return
    root = ET.parse(pom).getroot()
    for dependency in root.findall("m:dependencies/m:dependency", NS):
        scope = dependency.findtext("m:scope", default="compile", namespaces=NS)
        optional = dependency.findtext("m:optional", default="false", namespaces=NS)
        if scope not in ("compile", "runtime") or optional == "true":
            continue
        add_dependency(
            versions,
            queue,
            dependency.findtext("m:groupId", namespaces=NS),
            dependency.findtext("m:artifactId", namespaces=NS),
            dependency.findtext("m:version", namespaces=NS),
        )


def main():
    versions = defaultdict(set)
    queue = deque()
    for root in ROOTS:
        add_dependency(versions, queue, *root)

    processed = set()
    while queue:
        coordinate = queue.popleft()
        group, artifact = coordinate
        selected = max(versions[coordinate], key=version_key)
        marker = (group, artifact, selected)
        if marker in processed:
            continue
        processed.add(marker)
        module_dependencies(group, artifact, selected, versions, queue)

    artifacts = []
    missing = []
    differences = []
    for (group, artifact), candidates in versions.items():
        if group.startswith(("org.jetbrains.kotlin", "org.jetbrains.kotlinx")):
            continue
        selected = max(candidates, key=version_key)
        requested = selected
        directory = CACHE / group / artifact / selected
        binaries = list(directory.rglob("*.jar")) + list(directory.rglob("*.aar"))
        if not binaries:
            cached_versions = [path.name for path in (CACHE / group / artifact).iterdir()
                               if path.is_dir()] if (CACHE / group / artifact).is_dir() else []
            versions_with_binaries = []
            for value in cached_versions:
                candidate = CACHE / group / artifact / value
                if list(candidate.rglob("*.jar")) or list(candidate.rglob("*.aar")):
                    versions_with_binaries.append(value)
            if versions_with_binaries:
                selected = max(versions_with_binaries, key=version_key)
                directory = CACHE / group / artifact / selected
                binaries = list(directory.rglob("*.jar")) + list(directory.rglob("*.aar"))
        if binaries:
            artifacts.append(f"{group}/{artifact}/{selected}")
            if selected != requested:
                differences.append(f"{group}/{artifact} requested={requested} used={selected}")
        else:
            missing.append(f"{group}:{artifact}:{selected}")

    OUTPUT.write_text(
        "# Gradle module/POM dependency closure frozen from the Batch 04 Cloud cache.\n"
        + "\n".join(sorted(artifacts))
        + "\n"
    )
    DIFFERENCES.write_text(
        "# Requested cached artifact versions not present as binaries in the Batch 04 Cloud cache.\n"
        + ("\n".join(sorted(differences)) + "\n" if differences else "# No version substitutions required.\n")
        + ("# Missing binary coordinates: " + ", ".join(sorted(missing)) + "\n" if missing else "")
    )
    print(
        f"Wrote {len(artifacts)} cached binary coordinates to {OUTPUT}; "
        f"{len(differences)} version substitutions and {len(missing)} missing coordinates recorded in {DIFFERENCES}."
    )


if __name__ == "__main__":
    main()
