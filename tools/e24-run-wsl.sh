#!/usr/bin/env bash
# E24: 3-node etcd cluster in WSL2 + iptables network partition (node still alive, network dropped).
# Run as root inside WSL: bash tools/e24-run-wsl.sh
set -u
ETCD=/opt/e24/etcd-v3.5.17-linux-amd64/etcd
WORK=/tmp/e24-run
REPO=/mnt/c/Users/v_liyixili/Desktop/2026/KafkaJAVA
rm -rf "$WORK"
mkdir -p "$WORK"
PIDS=""
cleanup() {
  for p in $PIDS; do kill "$p" 2>/dev/null || true; done
  for port in 22379 22381 22383 32379 32381 32383; do
    iptables -D INPUT -p tcp --dport "$port" -j DROP 2>/dev/null || true
    iptables -D INPUT -p tcp --sport "$port" -j DROP 2>/dev/null || true
  done
}
trap cleanup EXIT

INITIAL="node1=http://127.0.0.1:32379,node2=http://127.0.0.1:32381,node3=http://127.0.0.1:32383"
for i in 1 2 3; do
  CP=$((22379 + (i - 1) * 2))
  PP=$((32379 + (i - 1) * 2))
  mkdir -p "$WORK/node$i"
  "$ETCD" --name "node$i" --data-dir "$WORK/node$i/data" \
    --listen-client-urls "http://127.0.0.1:$CP" --advertise-client-urls "http://127.0.0.1:$CP" \
    --listen-peer-urls "http://127.0.0.1:$PP" --initial-advertise-peer-urls "http://127.0.0.1:$PP" \
    --initial-cluster "$INITIAL" --initial-cluster-token e24 --initial-cluster-state new \
    >"$WORK/node$i/etcd.log" 2>&1 &
  PIDS="$PIDS $!"
done

ready=0
for n in $(seq 1 40); do
  ready=0
  for p in 22379 22381 22383; do
    (echo > /dev/tcp/127.0.0.1/$p) 2>/dev/null && ready=$((ready + 1))
  done
  [ "$ready" -eq 3 ] && break
  sleep 0.5
done
if [ "$ready" -ne 3 ]; then echo "E24 FAIL: etcd cluster not ready"; exit 1; fi

OUT="$WORK/classes"
mkdir -p "$OUT"
SRC=$(find "$REPO/10-projects/project-04-performance-lab/e24-etcd-network-partition/src/main/java" -name '*.java')
javac -encoding UTF-8 --release 21 -proc:none -d "$OUT" $SRC || { echo "E24 FAIL: compile"; exit 1; }
java -Dstdout.encoding=UTF-8 -De24.endpoints=http://127.0.0.1:22379,http://127.0.0.1:22381,http://127.0.0.1:22383 -cp "$OUT" lab.scheduler.EtcdNetworkPartitionDrill
CODE=$?
echo "E24 exit=$CODE"
exit $CODE
