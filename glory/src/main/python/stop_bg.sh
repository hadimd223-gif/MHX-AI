#!/data/data/com.termux/files/usr/bin/bash
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$DIR" || exit 1
if [ -f glory.pid ] && kill -0 "$(cat glory.pid)" 2>/dev/null; then
  kill "$(cat glory.pid)" && echo "Stopped PID $(cat glory.pid)"
else
  echo "Not running."
fi
rm -f glory.pid
termux-wake-unlock 2>/dev/null
