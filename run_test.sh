#!/bin/bash
# Headless worldgen test: fresh world, force-generate a box of chunks, save, stop.
# Usage: run_test.sh minX minZ maxX maxZ   (block coordinates)
cd "$(dirname "$0")"
rm -rf world logs crash-reports
rm -f in.fifo; mkfifo in.fifo
J=/usr/lib/jvm/java-25-openjdk-amd64/bin/java
( $J -Xmx5G -Xms5G -Dstreamsreflowing.structurewait=0 -Dstreamsreflowing.noprefetch=true -cp "$(paste -sd: cp_libs.txt)" -Dfabric.gameJarPath=/mnt/user-data/uploads/meta/versions/26.2-0.20.1/26.2-0.20.1.jar \
   net.fabricmc.loader.impl.launch.knot.KnotServer nogui < in.fifo > run.log 2>&1 ) &
exec 3>in.fifo
start=$(date +%s)
until grep -q -E "Done \(|Stopping server" run.log; do sleep 3; done
grep -q "Stopping server" run.log && { echo "SERVER FAILED TO START"; exit 1; }
echo "started after $(( $(date +%s)-start ))s"
x1=$(( ($1>>4)<<4 )); z1=$(( ($2>>4)<<4 ))
for ((x=x1; x<=$3; x+=240)); do for ((z=z1; z<=$4; z+=240)); do
  x2=$((x+239<$3?x+239:$3)); z2=$((z+239<$4?z+239:$4))
  echo "forceload add $x $z $x2 $z2" >&3
done; done
while true; do
  sleep 30; echo "save-all flush" >&3; sleep 10
  read done need < <(python3 count_full.py world/dimensions/minecraft/overworld/region $1 $2 $3 $4)
  echo "  $(( $(date +%s)-start ))s full chunks $done / $need"
  [ "$done" -ge "$need" ] && break
  grep -q "Stopping server" run.log && break
  [ $(( $(date +%s)-start )) -gt ${MAXSEC:-2400} ] && { echo "TIMEOUT"; break; }
done
echo "stop" >&3; exec 3>&-
wait
echo "finished after $(( $(date +%s)-start ))s"
