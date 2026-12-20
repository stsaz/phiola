#!/bin/bash
# phiola builder: download dependency repositories into the current dir

set -xeu

if [[ $# != 1 ]]; then
  echo "Usage: deps.sh <target>"
  exit 1
fi
TARGET="$1"

git clone https://github.com/stsaz/netmill
git -C netmill checkout 6b25c9c80e75f0b89bff590db3329c35b85584b5

git clone https://github.com/stsaz/avpack
git -C avpack checkout 15a36299a2c8334741478234de82878253ba6c05

git clone https://github.com/stsaz/ffaudio
git -C ffaudio checkout 6a951156e68e33d3925076e680ac56478a648c74

git clone https://github.com/stsaz/ffpack
git -C ffpack checkout 7d0cf67d1d8ac6cbba3b38632ce7e6da40d60c9c

git clone https://github.com/stsaz/ffsys
git -C ffsys checkout bd05a711ead2a20652b369b553165cb43078aa89

git clone https://github.com/stsaz/ffbase
git -C ffbase checkout 2e3e0ca6b4f7cbf18328849d58ad2c144cddbce0

if [[ "$TARGET" == linux* || "$TARGET" == windows* ]]; then
  git clone https://github.com/stsaz/ffgui
  git -C ffgui checkout eddc6ad4e7c6580fad73a1857d3b0d2b669b9ca8
fi

if [[ "$TARGET" == windows* ]]; then
  git clone https://github.com/stsaz/winapi-dark-theme
  git -C winapi-dark-theme checkout c0003bb96468d265be0172bd5625a296d984ee6a
fi
