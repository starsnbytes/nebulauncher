#!/bin/sh
set -eu
cd "$(dirname "$0")/.."

asan=$(gcc -print-file-name=libasan.so)
[ -f "$asan" ] || { echo "no libasan for gcc" >&2; exit 1; }

bin=$(mktemp -d)
trap 'rm -rf "$bin"' EXIT
cat > "$bin/cc" <<'EOF'
#!/bin/sh
exec gcc -g -fno-omit-frame-pointer -fsanitize=address,undefined,float-cast-overflow -fno-sanitize-recover=all "$@"
EOF
chmod +x "$bin/cc"

tests=$(grep -rl 'HostNative\.load' app/src/test --include='*.kt' | sed 's|.*/kotlin/||; s|\.kt$||; s|/|.|g' | sed 's/^/--tests /')

PATH="$bin:$PATH" LD_PRELOAD="$asan" ASAN_OPTIONS=detect_leaks=0:handle_segv=0:allow_user_segv_handler=1 \
    UBSAN_OPTIONS=print_stacktrace=1 \
    ./gradlew --no-daemon :app:testDebugUnitTest --rerun $tests
