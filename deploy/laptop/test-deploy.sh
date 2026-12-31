#!/usr/bin/env bash
# install.sh와 deploy.sh를 가짜 앱으로 끝까지 실행해, 배포하는 동안 요청이 끊기지 않는지 확인합니다.
# 사용(리눅스, root): bash deploy/laptop/test-deploy.sh [hangup] [interrupt] [install] [switch] [broken] [nginx] [killed]
# 아무것도 적지 않으면 모두 차례로 실행합니다. 서로 다른 컨테이너에서 하나씩 동시에 돌려도 됩니다.
# Mac의 Docker는 --network host가 리눅스와 달라서 docker:dind 컨테이너(--privileged) 안에서 실행합니다.
# 필요한 것: docker, bash, curl, iproute2, python3
set -uo pipefail
cd "$(dirname "$(readlink -f "$0")")"
die() { echo "$*" >&2; exit 1; }
[ $# -gt 0 ] || set -- hangup interrupt install switch broken nginx killed
for part in "$@"; do
  case $part in hangup | interrupt | install | switch | broken | nginx | killed) ;; *) die "모르는 이름입니다: $part" ;; esac
done

# 컨테이너 이름과 포트를 실제 서버와 똑같이 쓰므로, 기웃이 있는 컴퓨터에서는 실행하지 않습니다.
[ "$(id -u)" -eq 0 ] || die "root로 실행해 주세요."
[ ! -e /opt/giut ] || die "/opt/giut이 있는 컴퓨터에서는 실행하지 않습니다."
existing=$(docker ps -a --format '{{.Names}}') || die "Docker에 연결할 수 없습니다."
! grep -q '^giut-' <<< "$existing" || die "giut- 컨테이너가 이미 있습니다."
[ -z "$(ss -ltnH '( sport = :8080 or sport = :8081 or sport = :8082 or sport = :9000 )')" ] ||
  die "8080, 8081, 8082, 9000 중 이미 쓰는 포트가 있습니다."

work=$(mktemp -d)
base=$work/giut
log=$work/run.log
repo=ghcr.invalid/giut-test/app # .invalid는 어디에도 연결되지 않는 주소입니다.
health=http://127.0.0.1:8080/actuator/health/readiness
status_api=
cleanup() {
  [ -z "$status_api" ] || kill "$status_api" 2>/dev/null
  docker rm -f giut-laptop giut-laptop-8081 giut-laptop-8082 giut-nginx >/dev/null 2>&1
  docker image ls "$repo" --format '{{.Repository}}:{{.Tag}}' | xargs -r docker image rm >/dev/null 2>&1
  docker image rm giut-fake-app >/dev/null 2>&1
  rm -rf "$work"
}
trap cleanup EXIT

### 가짜 docker login·pull, systemctl, 상태 API

mkdir -p "$base/nginx" "$base/secrets" "$work/bin" "$work/www" "$work/image"
docker image inspect nginx:stable-alpine >/dev/null 2>&1 || docker pull --quiet nginx:stable-alpine || die "Nginx 이미지가 없습니다."
cat > "$work/bin/docker" <<EOF
#!/bin/sh
case "\$1" in
  login) cat >/dev/null; exit 0 ;;
  pull) exit 0 ;;
esac
exec $(command -v docker) "\$@"
EOF
printf '#!/bin/sh\nexit 0\n' > "$work/bin/systemctl"
chmod +x "$work/bin/docker" "$work/bin/systemctl"
export PATH="$work/bin:$PATH" GIUT_BASE="$base" GIUT_HEALTH_TRIES=3
echo '{"state": "idle"}' > "$work/www/status"
python3 -m http.server 9000 --bind 127.0.0.1 --directory "$work/www" >/dev/null 2>&1 &
status_api=$!

### 가짜 앱. app.env의 FAKE_MODE로 고장 난 버전을 흉내 냅니다.

cat > "$work/image/app.py" <<'EOF'
import http.server, os, signal, sys, threading, time

MODE = os.environ.get("FAKE_MODE", "ok")
started_at = time.monotonic()
if MODE == "crash":
    sys.exit("바로 죽는 버전")
health_checks = 0


class Handler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        global health_checks
        status = 200
        if self.path == "/slow":
            time.sleep(10)
        elif self.path == "/actuator/health/readiness":
            health_checks += 1
            if MODE == "unhealthy" or (MODE == "sick-after-first-check" and health_checks > 1):
                status = 503
            if MODE == "slow-start" and time.monotonic() - started_at < 5:
                status = 503
        else:
            status = 404
        self.send_response(status)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def log_message(self, *args):
        pass


class Server(http.server.ThreadingHTTPServer):
    daemon_threads = False
    request_queue_size = 128


server = Server((os.environ["SERVER_ADDRESS"], int(os.environ["SERVER_PORT"])), Handler)
signal.signal(signal.SIGTERM, lambda *_: threading.Thread(target=server.shutdown).start())
server.serve_forever()
server.server_close()  # 새 요청은 받지 않고, 처리하던 요청이 끝날 때까지 기다립니다.
EOF
printf 'FROM python:3.13-alpine\nCOPY app.py /app.py\nCMD ["python", "/app.py"]\n' > "$work/image/Dockerfile"
docker build -q -t giut-fake-app "$work/image" >/dev/null || die "가짜 앱 이미지를 만들지 못했습니다."

### 배포하는 동안 8080으로 계속 요청을 보냅니다. 한 줄에 "종류 끝난시각 상태코드 응답한앱포트"를 남깁니다.

cat > "$work/load.py" <<'EOF'
import http.client, signal, sys, threading, time

stop = threading.Event()
signal.signal(signal.SIGTERM, lambda *_: stop.set())


def request(kind, path, timeout):
    status, port = "오류", "-"
    try:
        connection = http.client.HTTPConnection("127.0.0.1", 8080, timeout=timeout)
        connection.request("GET", path)
        response = connection.getresponse()
        response.read()
        status, port = response.status, response.getheader("X-Giut-App", "-").rpartition(":")[2]
        connection.close()
    except (OSError, http.client.HTTPException):
        pass
    print(kind, time.time(), status, port, flush=True)


def loop():
    while not stop.is_set():
        request("check", "/actuator/health/readiness", 5)
        time.sleep(0.02)


threads = [threading.Thread(target=loop) for _ in range(5)]
if "slow" in sys.argv:
    threads.append(threading.Thread(target=request, args=("slow", "/slow", 60)))
for thread in threads:
    thread.start()
while not stop.is_set():
    time.sleep(0.1)
for thread in threads:
    thread.join()
EOF

### 확인 도구

passed=0 failed=0
check() { # 설명 명령...
  local what=$1
  shift
  if "$@"; then
    passed=$((passed + 1)) && echo "  통과: $what"
  else
    failed=$((failed + 1)) && echo "  실패: $what" && sed 's/^/    | /' "$log" | tail -n 30
  fi
}
same() { [ "$1" = "$2" ] || { echo "    기대: $2 / 실제: $1"; return 1; }; }
containers() { docker ps -a --format '{{.Names}}' | grep '^giut-' | sort | paste -sd ' ' -; }
started() { docker inspect --format '{{.Id}} {{.State.Running}} {{.State.StartedAt}}' "$1" 2>&1; }
upstream() { grep -o '808[12]' "$base/nginx/upstream.conf"; }
answering() { curl -fsS --max-time 5 -D - -o /dev/null "$health" | tr -d '\r' | sed -n 's/^x-giut-app: 127\.0\.0\.1://Ip'; }
mode() { echo "FAKE_MODE=$1" > "$base/app.env"; }
responds() { [ "$(curl -s --max-time 5 -o /dev/null -w '%{http_code}' "http://127.0.0.1:$1/actuator/health/readiness")" = "$2" ]; } # 포트 상태코드(연결 거절은 000)
restart_policy() { docker inspect --format '{{.Config.Image}} {{.HostConfig.RestartPolicy.Name}}' "$1" 2>/dev/null; }
wait_until() { # 초 명령...
  local end=$((SECONDS + $1))
  shift
  until "$@"; do
    [ "$SECONDS" -lt "$end" ] || return 1
    sleep 0.1
  done
}

# 뒤에서 실행하되 프로세스 그룹을 따로 만들어, Ctrl+C나 SSH 끊김처럼 그룹 전체에 신호를 보낼 수 있게 합니다.
# set -m이 없으면 bash가 뒤에서 실행한 프로그램은 SIGINT를 무시합니다.
start_group() { # 명령...
  set -m
  "$@" > "$log" 2>&1 &
  group=$!
  set +m
}
signal_group() { # 신호
  kill -s "$1" -- "-$group"
  wait "$group" 2>/dev/null
  code=$?
  echo "  SIG$1을 보냄, 종료 코드 $code"
}

start_load() { # [slow]
  python3 "$work/load.py" "${1:-}" > "$work/load.log" &
  load=$!
}
stop_load() {
  kill "$load"
  wait "$load"
  requests=$(grep -c '^check' "$work/load.log")
  errors=$(awk '$1 == "check" && $3 != 200' "$work/load.log" | wc -l | tr -d ' ')
  responders=$(awk '$1 == "check" { print $4 }' "$work/load.log" | sort -u | paste -sd ' ' -)
}

deploy() { # 버전 가짜앱상태 [slow]
  mode "$2"
  docker tag giut-fake-app "$repo:$1"
  start_load "${3:-}"
  sleep 1
  "$base/deploy.sh" "$repo:$1" tester <<< fake-token > "$log" 2>&1
  code=$?
  sleep 1
  stop_load
  echo "  종료 코드 $code, 요청 ${requests}건 중 실패 ${errors}건, 응답한 앱: $responders"
}

# 느린 요청이 새 앱으로 바뀐 뒤에, 이전 앱의 정상 응답으로 끝났는지 봅니다.
slow_finished_on_old_app() { # 이전포트 새포트
  awk -v old="$1" -v new="$2" '
    $1 == "slow" { status = $3; port = $4; end = $2 }
    $1 == "check" && $4 == new && (!switched || $2 < switched) { switched = $2 }
    END {
      printf "    느린 요청: 상태 %s, 응답한 앱 %s, 새 앱으로 바뀌고 %.1f초 뒤 끝남\n", status, port, end - switched
      exit !(status == 200 && port == old && switched && end > switched)
    }' "$work/load.log"
}

run_install() {
  bash ./install.sh > "$log" 2>&1
  code=$?
  echo "  종료 코드 $code"
}

check_undone() { # 실패 이유로 나와야 하는 문구
  check "의도한 이유로 실패한다 ($1)" grep -qF "$1" "$log"
  check "종료 코드가 1이다" same "$code" 1
  check_only_old_app
}

check_only_old_app() {
  check "giut-laptop만 남는다" same "$(containers)" giut-laptop
  check "giut-laptop이 다시 8080에서 응답한다" curl -fs --retry 10 --retry-delay 1 --retry-connrefused -o /dev/null "$health"
  check "기존 deploy.sh가 그대로다" cmp "$base/deploy.sh" "$work/deploy.sh.old"
}

check_installed() {
  check "종료 코드가 0이다" same "$code" 0
  check "giut-laptop은 없어지고 Nginx와 8081의 앱만 남는다" same "$(containers)" "giut-laptop-8081 giut-nginx"
  check "8080을 Nginx가 받아 8081로 넘긴다" same "$(answering)" 8081
  check "deploy.sh가 새 버전으로 바뀐다" cmp "$base/deploy.sh" deploy.sh
}

check_old_app_kept() { # 이전포트 배포전상태
  check "종료 코드가 1이다" same "$code" 1
  check "이전 앱이 꺼지거나 다시 켜진 적이 없다" same "$(started "giut-laptop-$1")" "$2"
  check "새 앱은 지워졌다" same "$(containers)" "giut-laptop-$1 giut-nginx"
  check "upstream.conf가 이전 포트다" same "$(upstream)" "$1"
  check "8080에서 이전 앱이 응답한다" same "$(answering)" "$1"
}

### 8080을 직접 쓰는 예전 앱에서 시작합니다.

printf '#!/bin/sh\necho "예전 deploy.sh"\n' > "$work/deploy.sh.old"
start_old_app() {
  docker rm -f giut-laptop giut-laptop-8081 giut-laptop-8082 giut-nginx >/dev/null 2>&1
  rm -rf "$base/nginx" "$base/app.sh"
  mkdir "$base/nginx"
  install -m 755 "$work/deploy.sh.old" "$base/deploy.sh"
  mode ok
  docker tag giut-fake-app "$repo:v1"
  docker run -d --name giut-laptop --restart unless-stopped --network host --env-file "$base/app.env" \
    -e SERVER_ADDRESS=127.0.0.1 -e SERVER_PORT=8080 "$repo:v1" >/dev/null
  curl -fs --retry 10 --retry-delay 1 --retry-connrefused -o /dev/null "$health" || die "가짜 앱이 켜지지 않았습니다."
}

### 3단계: install.sh

test_install() {
  echo "[기준 7] 설치: 새 앱의 상태 확인이 503"
  mode unhealthy
  run_install
  check_undone "새 앱이 정상 응답하지 않습니다."
  mode ok

  echo "[기준 7] 설치: Nginx 설정이 잘못됨"
  echo 'broken;' > "$base/nginx/test-broken.conf"
  run_install
  check_undone "Nginx 설정이 잘못됐습니다."
  rm "$base/nginx/test-broken.conf"

  # 9000은 상태 API가 쓰고 있어, 설정 검사는 통과하지만 host 네트워크에서는 Nginx가 켜지지 않습니다.
  echo "[기준 7] 설치: 예전 앱을 끈 뒤 Nginx가 켜지지 않음"
  echo 'server { listen 127.0.0.1:9000; }' > "$base/nginx/test-port.conf"
  run_install
  check_undone "Nginx로 응답하지 않습니다."
  rm "$base/nginx/test-port.conf"

  echo "[기준 6] 설치: 정상"
  run_install
  check_installed
}

# 신호로 끊긴 뒤의 상태를 보고, 이어서 다시 설치합니다.
check_undone_by_signal() {
  local before
  check "실패로 끝난다" [ "$code" -ne 0 ]
  check "되돌리는 과정을 거쳤다" grep -qF "원래대로 되돌립니다." "$log"
  check_only_old_app
  before=$(started giut-laptop)
  sleep 15
  check "15초 뒤에도 8080에서 응답한다" responds 8080 200
  check "그동안 giut-laptop이 꺼지거나 다시 켜지지 않았다" same "$(started giut-laptop)" "$before"

  echo "[기준 8] 설치: 끊긴 뒤 다시 실행"
  mode ok
  run_install
  check_installed
}

test_hangup() {
  echo "[기준 8] 설치: 새 앱의 상태 확인을 기다리는 중에 SSH가 끊김"
  mode unhealthy
  GIUT_HEALTH_TRIES=100 start_group bash ./install.sh
  check "새 앱이 503이라 기다리는 중이다" wait_until 30 responds 8081 503
  signal_group HUP
  check_undone_by_signal
}

# 새 요청은 거절하지만 처리하던 요청이 남아 아직 떠 있는 상태
stopping_old_app() { responds 8080 000 && [ "$(docker inspect --format '{{.State.Running}}' giut-laptop)" = true ]; }

test_interrupt() {
  local slow
  echo "[기준 8] 설치: giut-laptop이 10초 걸리는 요청을 처리하느라 천천히 꺼지는 중에 Ctrl+C"
  start_group bash ./install.sh
  wait_until 30 docker inspect giut-laptop-8081 >/dev/null 2>&1
  curl -s --max-time 60 -o /dev/null http://127.0.0.1:8080/slow &
  slow=$!
  check "giut-laptop이 꺼지는 중이다" wait_until 30 stopping_old_app
  check "느린 요청을 아직 처리하고 있다" kill -0 "$slow"
  signal_group INT
  wait "$slow"
  check_undone_by_signal
}

### 2단계: deploy.sh

check_deployed() { # 이전포트 새포트
  check "종료 코드가 0이다" same "$code" 0
  check "실패한 요청이 없다" same "$errors" 0
  check "배포하는 동안 두 앱이 이어서 응답했다" same "$responders" "8081 8082"
  check "앱이 $2 하나만 남는다" same "$(containers)" "giut-laptop-$2 giut-nginx"
  check "$1에서 $2로 바뀐다" same "$(upstream) $(answering)" "$2 $2"
}

test_switch() {
  echo "[기준 1·3·4·6] 배포: 정상 버전, 이전 앱이 10초 걸리는 요청을 처리하는 중"
  deploy v2 ok slow
  check_deployed 8081 8082
  check "이전 앱이 처리하던 느린 요청이 정상으로 끝난다" slow_finished_on_old_app 8081 8082

  echo "[기준 1·4] 배포: 이어서 한 번 더"
  deploy v3 ok
  check_deployed 8082 8081
}

test_broken() {
  local before
  before=$(started giut-laptop-8081)
  echo "[기준 2] 배포: 바로 죽는 버전"
  deploy v4 crash
  check_old_app_kept 8081 "$before"
  check "실패한 요청이 없다" same "$errors" 0

  echo "[기준 2] 배포: 켜지지만 상태 확인이 503인 버전"
  deploy v5 unhealthy
  check_old_app_kept 8081 "$before"
  check "실패한 요청이 없다" same "$errors" 0
}

test_nginx() {
  local before
  before=$(started giut-laptop-8081)
  # nginx -s reload는 성공으로 끝나지만, 이미 쓰는 9000을 열지 못해 Nginx가 이전 설정을 계속 씁니다.
  echo "[기준 5] 배포: Nginx가 새 설정을 적용하지 못함"
  echo 'server { listen 127.0.0.1:9000; }' > "$base/nginx/test-port.conf"
  deploy v6 ok
  check_old_app_kept 8081 "$before"
  check "되돌리는 과정을 거쳤다" grep -qF "이전 앱으로 되돌립니다" "$log"
  rm "$base/nginx/test-port.conf"

  # 새 앱으로 넘어갔다가 돌아오는 경우라, 그동안의 503은 실패 건수에 나오지만 기준에는 없습니다.
  echo "[기준 5] 배포: Nginx를 거치면 새 앱이 503"
  deploy v7 sick-after-first-check
  check_old_app_kept 8081 "$before"
  check "되돌리는 과정을 거쳤다" grep -qF "이전 앱으로 되돌립니다" "$log"
}

watch_restart_policy() { # 이미지. 상태 확인이 503인 동안의 재시작 정책을 남깁니다.
  local policy
  while sleep 0.2; do
    policy=$(restart_policy giut-laptop-8082)
    case $policy in "$1 "*) ! responds 8082 503 || echo "$policy" ;; esac
  done
}

test_killed() {
  local before watcher
  before=$(started giut-laptop-8081)
  echo "[기준 9·10] 배포: 새 앱의 상태 확인을 기다리는 중에 deploy.sh가 강제로 끝남"
  mode unhealthy
  docker tag giut-fake-app "$repo:v8"
  start_load
  GIUT_HEALTH_TRIES=100 start_group "$base/deploy.sh" "$repo:v8" tester <<< fake-token
  check "새 앱이 503이라 기다리는 중이다" wait_until 30 responds 8082 503
  check "기다리는 동안 새 앱의 재시작 정책이 no다" same "$(restart_policy giut-laptop-8082)" "$repo:v8 no"
  signal_group KILL
  sleep 5
  stop_load
  echo "  요청 ${requests}건 중 실패 ${errors}건, 응답한 앱: $responders"
  check "강제로 끝났다" same "$code" 137
  check "실패한 요청이 없다" same "$errors" 0
  check "이전 앱이 꺼지거나 다시 켜진 적이 없다" same "$(started giut-laptop-8081)" "$before"
  check "8080에서 이전 앱이 계속 응답한다" same "$responders $(upstream) $(answering)" "8081 8081 8081"

  echo "[기준 9·10] 배포: 이어서 정상 버전, 켜지고 5초 동안은 상태 확인이 503"
  watch_restart_policy "$repo:v9" > "$work/policy.log" &
  watcher=$!
  GIUT_HEALTH_TRIES=20 deploy v9 slow-start
  kill "$watcher"
  wait "$watcher" 2>/dev/null
  check_deployed 8081 8082
  echo "  기다리는 동안 재시작 정책을 $(wc -l < "$work/policy.log" | tr -d ' ')번 봄"
  check "기다리는 동안 새 앱의 재시작 정책이 계속 no다" same "$(sort -u "$work/policy.log")" "$repo:v9 no"
  check "배포가 성공하면 unless-stopped로 바뀐다" same "$(restart_policy giut-laptop-8082)" "$repo:v9 unless-stopped"
}

# 설치를 확인하는 부분은 예전 앱에서, 배포를 확인하는 부분은 설치가 끝나 8081의 앱이 응답하는 상태에서 시작합니다.
prepare() { # 부분
  case $1 in
    hangup | interrupt | install) start_old_app ;;
    *)
      [ "$(containers)" != "giut-laptop-8081 giut-nginx" ] || return 0
      start_old_app
      run_install
      [ "$code" -eq 0 ] || { cat "$log"; die "설치하지 못해 배포를 확인할 수 없습니다."; }
      ;;
  esac
}

for part in "$@"; do
  prepare "$part"
  "test_$part"
done

echo
echo "[$*] 통과 $passed, 실패 $failed, 건너뜀 0"
[ "$failed" -eq 0 ]
