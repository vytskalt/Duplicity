CC = aarch64-unknown-linux-android-clang -std=c23 -Wall -Werror -Wextra -Wconversion -DANDROID -ffunction-sections -fdata-sections

.DEFAULT_GOAL := all
all: out/duplicity-server

deps/frida-core-devkit-android-arm64.tar.xz:
	mkdir -p deps
	./download_file.sh deps/frida-core-devkit-android-arm64.tar.xz https://github.com/frida/frida/releases/download/17.32.3/frida-core-devkit-17.32.3-android-arm64.tar.xz 5859e941c3530822b8df69906e812bad34be7cafe2652350f7ce399532db4bb6

deps/frida-server:
	mkdir -p deps
	./download_file.sh deps/frida-server https://github.com/frida/frida/releases/download/17.32.3/frida-server-17.32.3-android-arm64.xz fb362c48723f378352b6610b0f3df7ba8ae8350a162535b5941fe23e6bc1c8f5

deps/frida-core-example.c deps/frida-core.gir deps/frida-core.h deps/libfrida-core.a &: deps/frida-core-devkit-android-arm64.tar.xz
	cd deps && tar xf frida-core-devkit-android-arm64.tar.xz

out/.npm_install: package.json
	npm ci
	mkdir -p out
	touch out/.npm_install

out/agent.js: out/.npm_install src/agent/main.ts src/agent/validation.ts src/agent/launch.ts
	mkdir -p out
	npm run build

out/log.o: src/log.c src/log.h
	mkdir -p out
	$(CC) -c src/log.c -o out/log.o -DLOG_USE_COLOR

out/http.o: src/http.c src/http.h src/log.h
	mkdir -p out
	$(CC) -c src/http.c -o out/http.o

out/generator.o: src/generator.c src/generator.h out/agent.js deps/frida-core.h src/log.h
	$(CC) -c src/generator.c -o out/generator.o

out/duplicity-server: src/server.c src/http.h src/log.h src/generator.h out/http.o out/log.o out/generator.o deps/frida-core.h deps/libfrida-core.a
	$(CC) out/http.o out/log.o out/generator.o src/server.c -o out/duplicity-server -llog -lm -ldl -latomic -pthread -Wl,--export-dynamic -Ldeps -lfrida-core

out/duplicity-server.tar.gz: out/duplicity-server src/start
	mkdir -p out/duplicity
	cp out/duplicity-server out/duplicity
	cp src/start out/duplicity
	cd out && tar -cf - --sort=name --format=gnu --mtime=@0 \
        --owner=0 --group=0 --numeric-owner \
        --mode='u+rwX,go+rX,go-w' duplicity | gzip -n -9 > duplicity-server.tar.gz
	rm -rf out/duplicity

.PHONY: clean
clean:
	rm -rf deps
	rm -rf out
