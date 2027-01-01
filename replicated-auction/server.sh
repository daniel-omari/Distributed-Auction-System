#!/usr/bin/env bash
set -euo pipefail

# Run relative paths from this script's directory
cd "$(dirname "${BASH_SOURCE[0]}")"

PID_DIR=".pids"
REG_PORT=1099
FE_MAIN="frontend.FrontEndServer"
REP_MAIN="replica.ReplicaMain"

mkdir -p "$PID_DIR"

write_pid() {  # write_pid <name> <pid>
  echo "$2" > "${PID_DIR}/$1.pid"
}

# Cleanup function to kill processes on Ctrl+C or Exit
cleanup() {
    echo ""
    echo "Shutting down..."
    # Kill processes listed in .pids
    if [ -d "$PID_DIR" ]; then
      for f in "$PID_DIR"/*.pid; do
        [ -f "$f" ] || continue
        pid=$(cat "$f")
        kill "$pid" 2>/dev/null || true
        rm -f "$f"
      done
    fi
    echo "Done."
}
trap cleanup EXIT INT TERM

echo "Stopping old processes..."
pkill -f "rmiregistry.* $REG_PORT" || true   # only the one on our port
pkill -f 'replica\.ReplicaMain' || true
pkill -f 'frontend\.FrontEndServer' || true
# Clean up any leftover pid files
if [ -d "$PID_DIR" ]; then
  rm -f "$PID_DIR"/*.pid
fi
sleep 1

echo "Building project..."
mvn -q clean package

export MAVEN_OPTS="-Djava.net.preferIPv4Stack=true -Djava.rmi.server.hostname=127.0.0.1"

echo "Starting rmiregistry..."
rmiregistry \
  -J-Djava.class.path=target/classes \
  -J-Djava.rmi.server.hostname=127.0.0.1 \
  -J-Djava.net.preferIPv4Stack=true \
  "$REG_PORT" &
write_pid "rmiregistry" $!
sleep 2

echo "Starting FrontEnd..."
( mvn -q exec:java -Dexec.mainClass="${FE_MAIN}" ) &
write_pid "frontend" $!
sleep 3

echo "Starting Replicas..."
for i in 1 2 3; do
    echo "  - Starting Replica $i..."
    ( mvn -q exec:java -Dexec.mainClass="${REP_MAIN}" -Dexec.args="$i" ) &
    write_pid "replica$i" $!
    sleep 1
done

echo "System ready within ~5 seconds."
echo "PID files in ${PID_DIR}."
echo "Press Ctrl+C to stop."
wait
