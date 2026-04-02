#!/usr/bin/env python3
"""MCP bridge server for the local IntelliJ MCP HTTP plugin.

This server exposes Cursor-friendly MCP tools and forwards calls to:
  http://127.0.0.1:9998
"""

from __future__ import annotations

import json
import os
import re
import subprocess
from typing import Any, List, Optional, Set, Tuple, Union
from urllib import error as urlerror
from urllib import parse as urlparse
from urllib import request as urlrequest

from mcp.server.fastmcp import FastMCP


SERVER_NAME = "intellij"
BASE_URL = os.getenv("INTELLIJ_MCP_BASE_URL", "http://127.0.0.1:9998").rstrip("/")
HTTP_TIMEOUT_SECONDS = float(os.getenv("INTELLIJ_MCP_TIMEOUT_SECONDS", "120"))

mcp = FastMCP(SERVER_NAME)


def _require_project_path(project_path: str) -> str:
    if project_path is None:
        raise ValueError("projectPath is required.")
    normalized = project_path.strip()
    if not normalized:
        raise ValueError("projectPath is required.")
    return normalized


def _normalize_fqcns(fqcns: List[str]) -> List[str]:
    values: List[str] = []
    for raw in fqcns:
        if raw is None:
            continue
        for token in raw.replace("\n", ",").split(","):
            normalized = token.strip()
            if normalized:
                values.append(normalized)
    # Keep order, drop duplicates.
    deduped: List[str] = []
    seen: Set[str] = set()
    for value in values:
        if value not in seen:
            deduped.append(value)
            seen.add(value)
    return deduped


def _normalize_packages(packages: List[str]) -> List[str]:
    values: List[str] = []
    for raw in packages:
        if raw is None:
            continue
        for token in raw.replace("\n", ",").split(","):
            normalized = token.strip()
            if not normalized:
                continue
            if normalized.endswith(".*"):
                normalized = normalized[:-2]
            if normalized.endswith("."):
                normalized = normalized[:-1]
            if normalized:
                values.append(normalized)
    deduped: List[str] = []
    seen: Set[str] = set()
    for value in values:
        if value not in seen:
            deduped.append(value)
            seen.add(value)
    return deduped


def _normalize_run_test_targets(targets: List[str]) -> List[str]:
    values: List[str] = []
    for raw in targets:
        if raw is None:
            continue
        normalized = str(raw).strip()
        if normalized:
            values.append(normalized)
    deduped: List[str] = []
    seen: Set[str] = set()
    for value in values:
        if value not in seen:
            deduped.append(value)
            seen.add(value)
    if not deduped:
        raise ValueError("targets must contain at least one test target.")
    return deduped


def _normalize_files(files: List[str]) -> List[str]:
    values: List[str] = []
    for raw in files:
        if raw is None:
            continue
        normalized = str(raw).strip()
        if normalized:
            values.append(normalized)
    deduped: List[str] = []
    seen: Set[str] = set()
    for value in values:
        if value not in seen:
            deduped.append(value)
            seen.add(value)
    if not deduped:
        raise ValueError("files must contain at least one file path.")
    return deduped


def _normalize_gradle_tasks(tasks: Union[str, List[str], None]) -> List[str]:
    if tasks is None:
        return []
    if isinstance(tasks, str):
        raw_values = [tasks]
    else:
        raw_values = tasks

    values: List[str] = []
    for raw in raw_values:
        if raw is None:
            continue
        for token in str(raw).replace("\n", ",").split(","):
            normalized = token.strip()
            if normalized:
                values.append(normalized)
    deduped: List[str] = []
    seen: Set[str] = set()
    for value in values:
        if value not in seen:
            deduped.append(value)
            seen.add(value)
    return deduped


def _build_url(path: str, params: Optional[List[Tuple[str, Any]]] = None) -> str:
    query = ""
    if params:
        normalized_params = [(k, str(v)) for (k, v) in params if v is not None]
        query = urlparse.urlencode(normalized_params, doseq=True)
    return f"{BASE_URL}{path}" + (f"?{query}" if query else "")


def _parse_json_body(raw: str) -> Any:
    raw = raw.strip()
    if not raw:
        return {}
    try:
        return json.loads(raw)
    except json.JSONDecodeError:
        return {"raw": raw}


def _extract_error_message(payload: Any) -> str:
    if isinstance(payload, dict):
        message = payload.get("error") or payload.get("message")
        if isinstance(message, str) and message.strip():
            return message.strip()
    return "Request failed."


def _http_call(
    path: str,
    params: Optional[List[Tuple[str, Any]]] = None,
    method: str = "GET",
) -> Any:
    url = _build_url(path, params)
    request = urlrequest.Request(url, method=method)
    request.add_header("Accept", "application/json")

    try:
        with urlrequest.urlopen(request, timeout=HTTP_TIMEOUT_SECONDS) as response:
            raw = response.read().decode("utf-8", errors="replace")
            return _parse_json_body(raw)
    except urlerror.HTTPError as exc:
        raw = exc.read().decode("utf-8", errors="replace")
        payload = _parse_json_body(raw)
        message = _extract_error_message(payload)
        raise RuntimeError(f"HTTP {exc.code}: {message}") from exc
    except urlerror.URLError as exc:
        raise RuntimeError(
            f"Unable to connect to IntelliJ MCP server at {BASE_URL}. "
            "Ensure IntelliJ is open and the plugin server is running."
        ) from exc


def _require_task_id(task_id: str) -> str:
    normalized = task_id.strip()
    if not normalized:
        raise ValueError("taskId is required.")
    return normalized


def _require_revision(revision: str) -> str:
    normalized = revision.strip()
    if not normalized:
        raise ValueError("revision is required.")
    return normalized


def _to_relative_project_path(project_path: str, file_path: str) -> str:
    normalized_project_path = os.path.abspath(project_path)
    normalized_file_path = os.path.abspath(file_path)
    try:
        relative_path = os.path.relpath(normalized_file_path, normalized_project_path)
    except ValueError:
        return file_path.replace("\\", "/")
    return relative_path.replace("\\", "/")


def _normalize_coverage_file_path(project_path: str, file_path: str) -> str:
    normalized = file_path.strip().replace("\\", "/")
    if os.path.isabs(normalized):
        return _to_relative_project_path(project_path, normalized)
    return normalized


def _git_modified_lines(project_path: str, revision: str, file_path: str) -> List[int]:
    relative_file_path = _normalize_coverage_file_path(project_path, file_path)
    completed = subprocess.run(
        ["git", "-C", project_path, "diff", "--unified=0", revision, "--", relative_file_path],
        check=True,
        capture_output=True,
        text=True,
    )
    modified_lines: Set[int] = set()
    for line in completed.stdout.splitlines():
        if not line.startswith("@@"):
            continue
        match = re.search(r"\+(\d+)(?:,(\d+))?", line)
        if match is None:
            continue
        start = int(match.group(1))
        count = int(match.group(2) or "1")
        if count <= 0:
            continue
        for line_number in range(start, start + count):
            modified_lines.add(line_number)
    return sorted(modified_lines)


def _expand_ranges(ranges: List[List[int]]) -> Set[int]:
    values: Set[int] = set()
    for raw_range in ranges:
        if not isinstance(raw_range, list) or len(raw_range) != 2:
            continue
        start = int(raw_range[0])
        end = int(raw_range[1])
        if end < start:
            start, end = end, start
        for value in range(start, end + 1):
            values.add(value)
    return values


def _collapse_lines(lines: List[int]) -> str:
    if not lines:
        return ""
    parts: List[str] = []
    start = lines[0]
    end = lines[0]
    for value in lines[1:]:
        if value == end + 1:
            end = value
            continue
        parts.append(str(start) if start == end else f"{start}-{end}")
        start = value
        end = value
    parts.append(str(start) if start == end else f"{start}-{end}")
    return ", ".join(parts)


@mcp.tool(
    description=(
        "Queue an IntelliJ project build asynchronously. "
        "Returns a task snapshot; poll with intellij_get_task."
    )
)
def intellij_build(projectPath: str) -> Any:
    params: List[Tuple[str, Any]] = [("projectPath", _require_project_path(projectPath))]
    return _http_call("/api/v1/commands/build", params=params, method="GET")


@mcp.tool(
    description=(
        "Queue an IntelliJ project rebuild asynchronously. "
        "Rebuild applies configured dependency fix-up before invoking IntelliJ rebuild. "
        "Returns a task snapshot; poll with intellij_get_task."
    )
)
def intellij_rebuild(projectPath: str) -> Any:
    params: List[Tuple[str, Any]] = [("projectPath", _require_project_path(projectPath))]
    return _http_call("/api/v1/commands/rebuild", params=params, method="GET")


@mcp.tool(
    description=(
        "Queue configured Gradle tasks asynchronously using IntelliJ-managed Gradle runner. "
        "If task is omitted, tasks are read from intellij-mcp.properties. "
        "Returns a task snapshot; poll with intellij_get_task."
    )
)
def intellij_gradle_tasks(projectPath: str, task: Union[str, List[str], None] = None) -> Any:
    params: List[Tuple[str, Any]] = [("projectPath", _require_project_path(projectPath))]
    normalized_tasks = _normalize_gradle_tasks(task)
    if normalized_tasks:
        params.append(("task", ",".join(normalized_tasks)))
    return _http_call("/api/v1/commands/tasks/run", params=params, method="GET")


@mcp.tool(
    description=(
        "Queue one or more JUnit targets asynchronously. "
        "Each target may be: "
        "1) class: com.example.MyTest "
        "2) single method: com.example.MyTest#testMethod "
        "3) grouped methods in one class: com.example.MyTest,testA,testB. "
        "Multiple targets may span multiple classes."
    )
)
def intellij_run_test(targets: List[str], projectPath: str) -> Any:
    normalized_targets = _normalize_run_test_targets(targets)
    params: List[Tuple[str, Any]] = [("target", target) for target in normalized_targets]
    params.append(("projectPath", _require_project_path(projectPath)))
    return _http_call("/api/v1/commands/tests/run", params=params, method="GET")


@mcp.tool(
    description=(
        "Queue one or more JUnit targets with coverage asynchronously. "
        "Each target may be a class, class#method, or class,method1,method2. "
        "packages accepts package prefixes to scope reported coverage."
    )
)
def intellij_run_test_coverage(
    targets: List[str],
    packages: List[str],
    projectPath: str,
) -> Any:
    normalized_targets = _normalize_run_test_targets(targets)
    normalized_packages = _normalize_packages(packages)
    if not normalized_packages:
        raise ValueError("packages must contain at least one package prefix.")

    params: List[Tuple[str, Any]] = [("target", target) for target in normalized_targets]
    params.append(("packages", ",".join(normalized_packages)))
    params.append(("projectPath", _require_project_path(projectPath)))
    return _http_call("/api/v1/commands/tests/coverage", params=params, method="GET")


@mcp.tool(
    description=(
        "Run IntelliJ Reformat Code on a file or a specific 1-based line range. "
        "Returns success/failure metadata after formatting."
    )
)
def intellij_reformat_code(
    filePath: str,
    projectPath: str,
    startLine: Optional[int] = None,
    endLine: Optional[int] = None,
) -> Any:
    normalized_file_path = filePath.strip()
    if not normalized_file_path:
        raise ValueError("filePath is required.")

    params: List[Tuple[str, Any]] = [
        ("filePath", normalized_file_path),
        ("projectPath", _require_project_path(projectPath)),
    ]
    if startLine is not None:
        params.append(("startLine", startLine))
    if endLine is not None:
        params.append(("endLine", endLine))
    return _http_call("/api/v1/commands/reformat", params=params, method="POST")


@mcp.tool(
    description=(
        "Get task status by taskId. Supports optional long-polling via waitMs/pollMs."
    )
)
def intellij_get_task(taskId: str, waitMs: int = 0, pollMs: int = 200) -> Any:
    normalized_task_id = taskId.strip()
    if not normalized_task_id:
        raise ValueError("taskId is required.")

    params: List[Tuple[str, Any]] = []
    if waitMs > 0:
        params.append(("waitMs", waitMs))
    if pollMs > 0:
        params.append(("pollMs", pollMs))

    encoded_task_id = urlparse.quote(normalized_task_id, safe="")
    return _http_call(f"/api/v1/tasks/{encoded_task_id}", params=params, method="GET")


@mcp.tool(
    description=(
        "Get generated coverage report JSON for a completed RUN_TEST_COVERAGE task."
    )
)
def intellij_get_task_coverage(taskId: str) -> Any:
    normalized_task_id = taskId.strip()
    if not normalized_task_id:
        raise ValueError("taskId is required.")

    encoded_task_id = urlparse.quote(normalized_task_id, safe="")
    return _http_call(f"/api/v1/tasks/{encoded_task_id}/coverage", method="GET")


@mcp.tool(
    description="Cancel a queued task by taskId. Only QUEUED tasks are cancellable."
)
def intellij_cancel_task(taskId: str) -> Any:
    normalized_task_id = taskId.strip()
    if not normalized_task_id:
        raise ValueError("taskId is required.")

    encoded_task_id = urlparse.quote(normalized_task_id, safe="")
    return _http_call(f"/api/v1/tasks/{encoded_task_id}:cancel", method="POST")


@mcp.tool(
    description=(
        "Check whether a given projectPath is currently operable in a running IntelliJ instance."
    )
)
def intellij_is_running(projectPath: str) -> Any:
    params: List[Tuple[str, Any]] = [("projectPath", _require_project_path(projectPath))]
    return _http_call("/api/v1/projects/is-running", params=params, method="GET")


@mcp.tool(
    description=(
        "Resolve FQCNs to relative source paths inside the IntelliJ project."
    )
)
def intellij_lookup_classpaths(fqcns: List[str], projectPath: str) -> Any:
    normalized_fqcns = _normalize_fqcns(fqcns)
    if not normalized_fqcns:
        raise ValueError("fqcns must contain at least one fully-qualified class name.")

    params: List[Tuple[str, Any]] = [("fqcn", fqcn) for fqcn in normalized_fqcns]
    params.append(("projectPath", _require_project_path(projectPath)))
    return _http_call("/api/v1/queries/classpaths", params=params, method="GET")


@mcp.tool(
    description="Find implementation/subclass locations for a fully-qualified class name."
)
def intellij_find_implementations(fqcn: str, projectPath: str) -> Any:
    normalized_fqcn = fqcn.strip()
    if not normalized_fqcn:
        raise ValueError("fqcn is required.")

    params: List[Tuple[str, Any]] = [
        ("fqcn", normalized_fqcn),
        ("projectPath", _require_project_path(projectPath)),
    ]
    return _http_call("/api/v1/queries/implementations", params=params, method="GET")


@mcp.tool(
    description=(
        "Find lint diagnostics for one or more fully-qualified class names. "
        "By default returns errors only; set includeWarnings=true to include warnings."
    )
)
def intellij_find_lints(
    fqcns: List[str],
    projectPath: str,
    includeWarnings: bool = False,
) -> Any:
    normalized_fqcns = _normalize_fqcns(fqcns)
    if not normalized_fqcns:
        raise ValueError("fqcns must contain at least one fully-qualified class name.")

    params: List[Tuple[str, Any]] = [("fqcn", fqcn) for fqcn in normalized_fqcns]
    params.append(("includeWarnings", str(includeWarnings).lower()))
    params.append(("projectPath", _require_project_path(projectPath)))
    return _http_call("/api/v1/queries/lints", params=params, method="GET")


@mcp.tool(
    description=(
        "Find usages for class, method, or method-signature targets. "
        "Accepted target formats: "
        "1) class: com.example.MyType "
        "2) method-name: com.example.MyType#doWork "
        "3) method-signature: com.example.MyType#doWork(java.lang.String,int) "
        "4) constructor-signature: com.example.MyType(java.lang.String,java.lang.Object[]). "
        "Supports pagination with limit/offset."
    )
)
def intellij_find_usages(
    target: str,
    projectPath: str,
    limit: int = 200,
    offset: int = 0,
) -> Any:
    normalized_target = target.strip()
    if not normalized_target:
        raise ValueError("target is required.")

    params: List[Tuple[str, Any]] = [
        ("target", normalized_target),
        ("limit", max(1, limit)),
        ("offset", max(0, offset)),
        ("projectPath", _require_project_path(projectPath)),
    ]
    return _http_call("/api/v1/queries/usages", params=params, method="GET")


@mcp.tool(
    description=(
        "Return IntelliJ source or decompiled text for a class inside a specific jar file. "
        "Pass an absolute jarPath and fully-qualified class name."
    )
)
def intellij_decompile_jar_class(
    jarPath: str,
    fqcn: str,
    projectPath: str,
) -> Any:
    normalized_jar_path = jarPath.strip()
    if not normalized_jar_path:
        raise ValueError("jarPath is required.")

    normalized_fqcn = fqcn.strip()
    if not normalized_fqcn:
        raise ValueError("fqcn is required.")

    params: List[Tuple[str, Any]] = [
        ("jarPath", normalized_jar_path),
        ("fqcn", normalized_fqcn),
        ("projectPath", _require_project_path(projectPath)),
    ]
    return _http_call("/api/v1/queries/decompile", params=params, method="GET")


@mcp.tool(
    description=(
        "Compute diff-aware coverage for specific files from a completed RUN_TEST_COVERAGE task. "
        "Uses git diff against revision to find modified lines, then intersects them with the stored coverage report."
    )
)
def intellij_diff_test_coverage(
    taskId: str,
    revision: str,
    files: List[str],
    projectPath: str,
) -> Any:
    normalized_task_id = _require_task_id(taskId)
    normalized_revision = _require_revision(revision)
    normalized_project_path = _require_project_path(projectPath)
    normalized_files = _normalize_files(files)

    task_payload = _http_call(
        f"/api/v1/tasks/{urlparse.quote(normalized_task_id, safe='')}",
        method="GET",
    )
    if not isinstance(task_payload, dict):
        raise RuntimeError("Task lookup returned an unexpected payload.")
    if task_payload.get("taskType") != "RUN_TEST_COVERAGE":
        raise ValueError(f"taskId {normalized_task_id} is not a RUN_TEST_COVERAGE task.")
    if task_payload.get("state") != "SUCCEEDED":
        raise ValueError(f"taskId {normalized_task_id} must be SUCCEEDED before coverage can be analyzed.")

    coverage_payload = _http_call(
        f"/api/v1/tasks/{urlparse.quote(normalized_task_id, safe='')}/coverage",
        method="GET",
    )
    if not isinstance(coverage_payload, dict):
        raise RuntimeError("Coverage report returned an unexpected payload.")

    coverage_files = coverage_payload.get("files")
    if not isinstance(coverage_files, list):
        raise RuntimeError("Coverage report is missing files[].")

    coverage_by_path = {
        str(entry.get("relativePath")).replace("\\", "/"): entry
        for entry in coverage_files
        if isinstance(entry, dict) and entry.get("relativePath")
    }

    file_results: List[dict[str, Any]] = []
    total_modified_lines = 0
    total_uncovered_lines = 0
    total_executable_lines = 0
    total_covered_lines = 0

    for raw_file in normalized_files:
        relative_path = _normalize_coverage_file_path(normalized_project_path, raw_file)
        modified_lines = _git_modified_lines(normalized_project_path, normalized_revision, raw_file)
        coverage_entry = coverage_by_path.get(relative_path)

        uncovered_modified_lines: List[int] = []
        executable_lines = 0
        covered_lines = 0
        coverage_pct = 0.0
        if coverage_entry is not None:
            missed_line_ranges = coverage_entry.get("missedLineRanges") or []
            missed_lines = _expand_ranges(missed_line_ranges)
            uncovered_modified_lines = [line for line in modified_lines if line in missed_lines]
            executable_lines = int(coverage_entry.get("executableLines") or 0)
            covered_lines = int(coverage_entry.get("coveredLines") or 0)
            coverage_pct = float(coverage_entry.get("coveragePct") or 0.0)

        total_modified_lines += len(modified_lines)
        total_uncovered_lines += len(uncovered_modified_lines)
        total_executable_lines += executable_lines
        total_covered_lines += covered_lines

        file_results.append({
            "file": relative_path,
            "modifiedLines": modified_lines,
            "modifiedLinesCount": len(modified_lines),
            "uncoveredLines": uncovered_modified_lines,
            "uncoveredLinesCount": len(uncovered_modified_lines),
            "uncoveredLinesDisplay": _collapse_lines(uncovered_modified_lines),
            "executableLines": executable_lines,
            "coveredLines": covered_lines,
            "missedLinesCount": int(coverage_entry.get("missedLinesCount") or 0) if coverage_entry else 0,
            "fileCoveragePct": coverage_pct,
            "coverageFound": coverage_entry is not None,
        })

    total_coverage_pct = 0.0
    if total_executable_lines > 0:
        total_coverage_pct = (total_covered_lines * 100.0) / total_executable_lines

    summary_lines: List[str] = [
        f"Total Coverage: {total_coverage_pct:.1f}%",
        "",
        f"Lines Modified: {total_modified_lines}",
        "",
        f"Uncovered Lines: {total_uncovered_lines}",
    ]
    for file_result in file_results:
        summary_lines.extend([
            "",
            f"File: {file_result['file']}",
            "",
            "",
            "Uncovered Lines: "
            + (file_result["uncoveredLinesDisplay"] if file_result["uncoveredLinesDisplay"] else "None"),
            "",
            f"File Coverage: {file_result['fileCoveragePct']:.1f}%",
        ])

    return {
        "taskId": normalized_task_id,
        "revision": normalized_revision,
        "projectPath": normalized_project_path,
        "totalCoveragePct": round(total_coverage_pct, 2),
        "linesModified": total_modified_lines,
        "uncoveredLines": total_uncovered_lines,
        "files": file_results,
        "summaryText": "\n".join(summary_lines),
    }


if __name__ == "__main__":
    mcp.run()
