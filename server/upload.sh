#!/bin/sh
set -e
make
adb push out/duplicity-server /data/local/tmp/duplicity/duplicity-server
adb push src/start /data/local/tmp/duplicity/start
