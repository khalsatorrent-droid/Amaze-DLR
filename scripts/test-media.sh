#!/usr/bin/env bash
# Makes small test videos for the app check: an HLS stream with two qualities, and a DASH
# stream with separate picture and sound.
set -euo pipefail
out="$1"
mkdir -p "$out/hls" "$out/dash"
make() { ffmpeg -loglevel error -y -f lavfi -i "testsrc2=size=$1:rate=25" -f lavfi -i "sine=frequency=440" -t 9 \
  -c:v libx264 -preset ultrafast -pix_fmt yuv420p -g 50 -c:a aac -b:a 64k "${@:2}"; }
for size in 640x360 320x180; do
  make "$size" -f hls -hls_time 2 -hls_playlist_type vod -hls_segment_filename "$out/hls/${size#*x}_%d.ts" "$out/hls/${size#*x}.m3u8"
done
printf '#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=300000,RESOLUTION=320x180\n180.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=640x360\n360.m3u8\n' > "$out/hls/list"
make 480x270 -f dash -seg_duration 2 -use_template 1 -use_timeline 1 -adaptation_sets "id=0,streams=v id=1,streams=a" "$out/dash/manifest.mpd"
