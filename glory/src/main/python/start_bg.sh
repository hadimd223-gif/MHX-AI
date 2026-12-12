#!/data/data/com.termux/files/usr/bin/bash
# MHX GLORY - run in the BACKGROUND (keeps running after you close Termux / lock the screen)
# Usage:  bash start_bg.sh          -> ~75 live matches (default)
#         bash start_bg.sh 80       -> ~80 live matches
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$DIR" || exit 1
TARGET="${1:-75}"

if [ -f glory.pid ] && kill -0 "$(cat glory.pid)" 2>/dev/null; then
  echo "Already running (PID $(cat glory.pid)). Use: bash stop_bg.sh"
  exit 0
fi

termux-wake-lock 2>/dev/null          # stop Android from sleeping the CPU
export TERM=xterm PYTHONUNBUFFERED=1 GLORY_MATCHES="$TARGET"
nohup python -u main.py --autoload --matches "$TARGET" > glory.log 2>&1 &
echo $! > glory.pid
echo "Started in background | PID $(cat glory.pid) | target ~$TARGET matches"
echo "Watch log :  tail -f glory.log"
echo "Status    :  bash status_bg.sh"
echo "Stop      :  bash stop_bg.sh"
