#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
kotlinc "$root/Part 17/app/src/main/java/com/jarvis/assistant/myra/coordination/AssistantModeCoordinator.kt" "$root/integration/myra/tests/ModeCoordinatorTest.kt" -include-runtime -d "$work/mode-tests.jar"
java -jar "$work/mode-tests.jar"
