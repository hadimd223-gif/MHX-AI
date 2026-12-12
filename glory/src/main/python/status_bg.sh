#!/data/data/com.termux/files/usr/bin/bash
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$DIR" || exit 1
if [ -f glory.pid ] && kill -0 "$(cat glory.pid)" 2>/dev/null; then echo "RUNNING (PID $(cat glory.pid))"; else echo "NOT running"; fi
echo "--- last MATCH TARGET line ---"; grep -a "MATCH TARGET" glory.log | tail -1
echo "--- matches finished so far ---"; grep -ac "Match Closed\|\] Complete" glory.log
echo "--- last 8 log lines ---"; tail -n 8 glory.log
