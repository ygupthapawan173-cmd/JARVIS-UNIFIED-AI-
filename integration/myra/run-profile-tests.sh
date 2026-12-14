#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cat > "$work/Main.kt" <<'EOF'
import com.jarvis.assistant.myra.profile.profileChecks
fun main() { val n=profileChecks(); check(n==14); println("MYRA Phase 2: $n/14 PASS") }
EOF
kotlinc "$root/Part 17/app/src/main/java/com/jarvis/assistant/myra/profile/MyraProfile.kt" "$root/Part 17/app/src/test/java/com/jarvis/assistant/myra/profile/ProfileChecks.kt" "$work/Main.kt" -include-runtime -d "$work/profile-tests.jar"
java -jar "$work/profile-tests.jar"
