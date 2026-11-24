#!/usr/bin/env bash
# encode.sh <frames_dir> <out_base> [label]
set -euo pipefail
in=$1; out=$2; label=${3:-}
vf="scale=1232:-2:flags=lanczos"
if [ -n "$label" ]; then vf="$vf,drawtext=text='$label':x=24:y=h-44:fontsize=22:fontcolor=white@0.85:box=1:boxcolor=black@0.45:boxborderw=8"; fi
ffmpeg -loglevel error -y -framerate 24 -i "$in/frame_%04d.png" -vf "$vf" -c:v libx264 -pix_fmt yuv420p -crf 18 -movflags +faststart "$out.mp4"
ffmpeg -loglevel error -y -i "$out.mp4" -vf "fps=15,scale=720:-1:flags=lanczos,split[s0][s1];[s0]palettegen=max_colors=192[p];[s1][p]paletteuse=dither=bayer:bayer_scale=4" "$out.gif"
ls -la "$out.mp4" "$out.gif"
